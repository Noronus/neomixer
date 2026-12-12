import json
from types import SimpleNamespace
from unittest import mock

import pytest

from neomixer.controller import remote_controller
from neomixer.controller.remote_controller import Client, RemoteController, answer_to
from neomixer.model.config_model import ConfigModel
from neomixer.model.device_model import DeviceModel
from neomixer.model.remote_model import RemotePhone
from neomixer.repository.device_repository import DeviceRepository
from neomixer.scripts import pw_phone

SECRET = 'ab' * 32


class _FakePersistence:
    def __init__(self, config):
        self.config = config

    def get_config(self):
        return self.config


class _FakeSocket:
    '''Takes whatever is sent, as a phone that reads everything at once.'''

    def __init__(self):
        self.sent = b''
        self.closed = False

    def send(self, data):
        self.sent += data
        return len(data)

    def close(self):
        self.closed = True

    def messages(self):
        lines, self.sent = self.sent.splitlines(), b''
        return [json.loads(line) for line in lines]


class _FakeMixer:
    def __init__(self):
        self.calls = []

    def __getattr__(self, name):
        return lambda *args: self.calls.append((name, *args))


def _device(name, device_type='sink', device_class='virtual', **kwargs):
    return DeviceModel(name=name, device_type=device_type, device_class=device_class, channels=2,
                       channel_list=['FL', 'FR'], selected_channels=[True, True], **kwargs)


def _entry(key, label, state='active', volume=80, mute=False, device='', movable=True):
    return SimpleNamespace(key=key, label=label, state=state, volume=volume, mute=mute, device=device, movable=movable)


@pytest.fixture
def config():
    return ConfigModel(
        devices={
            'vi': {'1': _device('Main'), '3': _device('Chat')},
            'hi': {'1': _device('mic', 'source', 'hardware')},
            'a': {'2': _device('speakers', device_class='hardware'), '10': _device(pw_phone.SINK_NAME, device_class='hardware')},
            'b': {'1': _device('Stream', 'source')},
        },
        remote_phones={'known': RemotePhone(name='Known', secret=SECRET)},
    )


@pytest.fixture
def remote(config):
    registry = SimpleNamespace(entries={
        'sink_input': {'firefox': _entry('firefox', 'Firefox'), 'mpv': _entry('mpv', 'mpv', state='offline')},
        'source_output': {'obs': _entry('obs', 'OBS')},
    })
    controller = RemoteController(DeviceRepository(_FakePersistence(config)), registry, _FakeMixer())
    with mock.patch.object(remote_controller.GLib, 'timeout_add', return_value=1), \
            mock.patch.object(remote_controller.GLib, 'source_remove'), \
            mock.patch.object(remote_controller.pw_phone, 'stop'):
        yield controller


def _connect(remote, address='10.0.0.7'):
    client = Client(_FakeSocket(), address)
    remote.clients.append(client)
    return client


def _say(remote, client, **message):
    remote.handle_line(client, json.dumps(message).encode())
    return client.sock.messages() if client.sock is not None else []


def _welcomed(remote, phone_id='known'):
    client = _connect(remote)
    nonce = _say(remote, client, t='hello', id=phone_id, name='Pixel')[0]['nonce']
    _say(remote, client, t='auth', mac=answer_to(SECRET, nonce))
    assert client.authed
    return client


# Getting in

def test_a_known_phone_gets_in_with_the_right_answer(remote):
    client = _connect(remote)
    challenge = _say(remote, client, t='hello', id='known', name='Pixel')
    assert [message['t'] for message in challenge] == ['challenge']

    answers = _say(remote, client, t='auth', mac=answer_to(SECRET, challenge[0]['nonce']))
    assert [message['t'] for message in answers] == ['welcome', 'state']
    assert client.authed
    assert remote.connected_ids() == {'known'}


def test_a_known_phone_with_the_wrong_answer_is_dropped(remote):
    client = _connect(remote)
    sock = client.sock
    _say(remote, client, t='hello', id='known', name='Pixel')
    remote.handle_line(client, json.dumps({'t': 'auth', 'mac': answer_to('cd' * 32, client.nonce)}).encode())

    assert [message['t'] for message in sock.messages()] == ['denied']
    assert sock.closed and client not in remote.clients


def test_an_answer_cannot_be_tried_twice(remote):
    '''A second auth has no challenge to answer: the nonce is used up.'''
    client = _connect(remote)
    nonce = _say(remote, client, t='hello', id='known', name='Pixel')[0]['nonce']
    client.nonce = None
    assert _say(remote, client, t='auth', mac=answer_to(SECRET, nonce)) == []
    assert not client.authed


def test_nothing_is_done_for_a_phone_that_is_not_in(remote):
    client = _connect(remote)
    _say(remote, client, t='hello', id='known', name='Pixel')
    assert _say(remote, client, t='volume', type='vi', id='1', value=10) == []
    assert remote.mixer.calls == []


def test_a_new_phone_is_asked_about_and_remembered_when_allowed(remote, config):
    asked = []
    remote.connect('pair_request', lambda name, address, answer: asked.append((name, address, answer)))
    client = _connect(remote)

    assert [message['t'] for message in _say(remote, client, t='hello', id='new', name='Tablet')] == ['pair']
    assert _say(remote, client, t='pair', secret=SECRET) == []
    assert asked[0][:2] == ('Tablet', '10.0.0.7')
    assert not client.authed

    asked[0][2](True)
    assert [message['t'] for message in client.sock.messages()] == ['welcome', 'state']
    assert config.remote_phones['new'].secret == SECRET


def test_a_new_phone_that_is_denied_is_dropped_and_not_remembered(remote, config):
    asked = []
    remote.connect('pair_request', lambda name, address, answer: asked.append(answer))
    client = _connect(remote)
    sock = client.sock
    _say(remote, client, t='hello', id='new', name='Tablet')
    _say(remote, client, t='pair', secret=SECRET)

    asked[0](False)
    assert [message['t'] for message in sock.messages()] == ['denied']
    assert 'new' not in config.remote_phones and client not in remote.clients


def test_a_phone_that_left_while_being_asked_about_is_not_remembered(remote, config):
    asked = []
    remote.connect('pair_request', lambda name, address, answer: asked.append(answer))
    client = _connect(remote)
    _say(remote, client, t='hello', id='new', name='Tablet')
    _say(remote, client, t='pair', secret=SECRET)
    remote._drop(client)

    asked[0](True)
    assert 'new' not in config.remote_phones


def test_a_secret_too_short_to_be_one_is_refused(remote):
    asked = []
    remote.connect('pair_request', lambda *args: asked.append(args))
    client = _connect(remote)
    sock = client.sock
    _say(remote, client, t='hello', id='new', name='Tablet')
    remote.handle_line(client, json.dumps({'t': 'pair', 'secret': 'abcd'}).encode())

    assert asked == [] and [message['t'] for message in sock.messages()] == ['denied']


def test_a_known_phone_cannot_pair_again_to_replace_its_secret(remote, config):
    client = _connect(remote)
    _say(remote, client, t='hello', id='known', name='Pixel')
    remote.handle_line(client, json.dumps({'t': 'pair', 'secret': 'cd' * 32}).encode())
    assert config.remote_phones['known'].secret == SECRET and not client.authed


def test_a_forgotten_phone_is_dropped_and_has_to_ask_again(remote, config):
    client = _welcomed(remote)
    sock = client.sock
    remote.forget('known')

    assert 'known' not in config.remote_phones and sock.closed
    again = _connect(remote)
    assert [message['t'] for message in _say(remote, again, t='hello', id='known', name='Pixel')] == ['pair']


def test_the_phone_strips_leave_with_the_last_phone_that_was_allowed(remote, config):
    config.remote_phones['other'] = RemotePhone(name='Other', secret=SECRET)
    config.devices['hi']['4'] = _device(pw_phone.SOURCE_NAME, 'source', 'hardware')
    removed = []
    remote.connect('device_remove', lambda *device: removed.append(device))

    remote.forget('known')
    assert not removed

    remote.forget('other')
    assert removed == [('a', '10'), ('hi', '4')]


def test_garbage_is_ignored(remote):
    client = _welcomed(remote)
    for line in (b'', b'not json', b'[1, 2]', b'{"no": "kind"}', b'{"t": "volume"}', b'{"t": "volume", "type": "vi", "id": "1", "value": "loud"}'):
        remote.handle_line(client, line)
    assert remote.mixer.calls == [] and client in remote.clients


# The state

def test_the_state_has_every_strip_with_its_routes_and_tags(remote, config):
    config.devices['vi']['1'].connections['a']['10'].state = True
    config.devices['vi']['1'].connections['b']['1'].state = True
    config.devices['vi']['3'].mute = True
    config.devices['a']['2'].present = False

    strips = {(strip['type'], strip['id']): strip for strip in remote.snapshot()['strips']}
    assert list(strips) == [('hi', '1'), ('vi', '1'), ('vi', '3'), ('a', '2'), ('a', '10'), ('b', '1')]
    assert strips[('vi', '1')]['routes'] == ['a10', 'b1']
    assert strips[('vi', '3')]['mute'] is True and strips[('vi', '3')]['routes'] == []
    # numbered by position, as on the mixer's strips: the ids have gaps
    assert [strips[key]['tag'] for key in (('a', '2'), ('a', '10'), ('b', '1'))] == ['A1', 'A2', 'B1']
    assert strips[('a', '2')]['present'] is False
    assert strips[('a', '10')].get('phone') is True and 'phone' not in strips[('a', '2')]


def test_the_state_has_the_programs(remote):
    apps = remote.snapshot()['apps']
    assert [(app['app_type'], app['key'], app['state']) for app in apps] == [
        ('sink_input', 'firefox', 'active'), ('sink_input', 'mpv', 'offline'), ('source_output', 'obs', 'active'),
    ]


def test_the_state_is_only_sent_when_it_changed(remote, config):
    client = _welcomed(remote)
    client.sock.messages()

    remote._send_states()
    assert client.sock.messages() == []

    config.devices['vi']['1'].volume = [55, 55]
    remote._send_states()
    sent = client.sock.messages()
    assert len(sent) == 1 and sent[0]['strips'][1]['volume'] == 55


# What a phone asks for

def test_commands_reach_the_mixer(remote):
    client = _welcomed(remote)
    _say(remote, client, t='volume', type='vi', id='1', value=70)
    _say(remote, client, t='mute', type='a', id='2', value=True)
    _say(remote, client, t='route', in_type='vi', in_id='1', out_type='b', out_id='1', value=True)
    _say(remote, client, t='app_volume', app_type='sink_input', key='firefox', value=30)
    _say(remote, client, t='app_mute', app_type='sink_input', key='firefox', value=True)

    assert remote.mixer.calls == [
        ('apply_volume', 'vi', '1', 70),
        ('apply_mute', 'a', '2', True),
        ('apply_route', 'vi', '1', 'b', '1', True),
        ('apply_app_volume', 'sink_input', 'firefox', 30),
        ('apply_app_mute', 'sink_input', 'firefox', True),
    ]


def test_everything_else_the_mixer_window_does_reaches_it_too(remote):
    client = _welcomed(remote)
    _say(remote, client, t='primary', type='a', id='2')
    _say(remote, client, t='hold', type='vi', id='1', value=True)
    _say(remote, client, t='route_volume', in_type='vi', in_id='1', out_type='a', out_id='2', value=400)
    _say(remote, client, t='loopback', in_type='hi', in_id='1', out_type='b', out_id='1', value=True)
    _say(remote, client, t='app_device', app_type='sink_input', key='firefox', device='Main')
    _say(remote, client, t='app_forget', app_type='sink_input', key='mpv')
    _say(remote, client, t='fx', type='vi', id='1', bypass=True, ignored=1)
    _say(remote, client, t='preset', type='hi', id='1', kind='effects', name='Voice')

    assert remote.mixer.calls == [
        ('apply_primary', 'a', '2'),
        ('apply_hold_primary', 'vi', '1', True),
        ('apply_route_volume', 'vi', '1', 'a', '2', 153),
        ('apply_use_loopback', 'hi', '1', 'b', '1', True),
        ('apply_app_device', 'sink_input', 'firefox', 'Main'),
        ('apply_app_forget', 'sink_input', 'mpv'),
        ('apply_effects', 'vi', '1', {'bypass': True}),
        ('apply_preset', 'hi', '1', 'effects', 'Voice'),
    ]


def test_a_command_for_a_strip_that_is_gone_is_not_passed_on(remote):
    client = _welcomed(remote)
    _say(remote, client, t='primary', type='a', id='99')
    _say(remote, client, t='fx', type='nope', id='1', bypass=True)
    assert remote.mixer.calls == [] and client in remote.clients


def test_a_virtual_device_is_made_from_its_name_and_channel_map(remote):
    client = _welcomed(remote)
    answer = _say(remote, client, t='device_new', kind='b', nick='Stream 2', name='stream2', channel_map='Mono')
    assert answer == [{'t': 'result', 'ok': True, 'error': ''}]
    (_name, schema), = [call[:2] for call in remote.mixer.calls]
    assert schema['name'] == 'stream2' and schema['nick'] == 'Stream 2'
    assert schema['device_type'] == 'source' and schema['device_class'] == 'virtual'
    assert schema['channel_list'] == ['MONO'] and schema['channels'] == 1 and schema['volume'] == [100]


def test_a_device_without_a_usable_name_is_refused(remote):
    client = _welcomed(remote)
    assert _say(remote, client, t='device_new', kind='vi', nick='', name='x')[0]['error'] == 'invalid'
    assert _say(remote, client, t='device_new', kind='vi', nick='X', name='has space')[0]['error'] == 'invalid'
    assert _say(remote, client, t='device_new', kind='vi', nick='X', name='x', channel_map='Nope')[0]['error'] == 'invalid'
    assert remote.mixer.calls == []


def test_a_sound_card_strip_is_made_from_the_card(remote):
    card = DeviceModel(name='alsa_output.usb', description='USB DAC', device_type='sink', device_class='hardware',
                       channels=2, channel_list=['FL', 'FR'], selected_channels=[True, True], volume=[80, 80])
    remote._hardware = lambda kind: [card]
    client = _welcomed(remote)

    devices = _say(remote, client, t='list_hardware', kind='a')[0]['devices']
    assert devices == [{'name': 'alsa_output.usb', 'description': 'USB DAC', 'channels': ['FL', 'FR']}]

    _say(remote, client, t='device_new', kind='a', nick='DAC', device='alsa_output.usb')
    schema = remote.mixer.calls[0][1]
    assert schema['name'] == 'alsa_output.usb' and schema['device_class'] == 'hardware'
    assert schema['volume'] == [80, 80] and schema['selected_channels'] == [True, True]
    assert _say(remote, client, t='device_new', kind='a', nick='DAC', device='gone')[0]['error'] == 'invalid'


def test_editing_a_strip_keeps_what_the_phone_did_not_send(remote):
    client = _welcomed(remote)
    _say(remote, client, t='device_edit', type='a', id='2', nick='Boxes')
    _say(remote, client, t='device_edit', type='vi', id='1', nick='Music', name='music')
    hardware, virtual = remote.mixer.calls
    assert hardware[:3] == ('apply_device_change', 'a', '2')
    assert hardware[3]['name'] == 'speakers' and hardware[3]['nick'] == 'Boxes'
    assert virtual[3]['name'] == 'music' and virtual[3]['channel_list'] == ['FL', 'FR']


def test_the_phone_strips_cannot_be_edited_or_removed(remote):
    client = _welcomed(remote)
    assert _say(remote, client, t='device_remove', type='a', id='10')[0]['error'] == 'phone'
    assert _say(remote, client, t='device_edit', type='a', id='10', nick='x')[0]['error'] == 'phone'
    _say(remote, client, t='device_remove', type='b', id='1')
    assert remote.mixer.calls == [('apply_device_remove', 'b', '1')]


def test_the_state_has_what_the_other_controls_need(remote, config):
    config.devices['vi']['1'].connections['a']['2'].use_loopback = True
    config.devices['vi']['1'].connections['a']['2'].route_volume = 70
    config.devices['a']['2'].primary = True
    config.devices['b']['1'].effects.limiter.enabled = True
    state = remote.snapshot()
    strips = {(strip['type'], strip['id']): strip for strip in state['strips']}

    assert strips[('vi', '1')]['route_settings']['a2'] == {'volume': 70, 'loopback': True}
    assert strips[('a', '2')]['primary'] is True and strips[('a', '10')]['primary'] is False
    assert strips[('vi', '1')]['can_default'] is True and strips[('hi', '1')]['can_default'] is False
    assert strips[('b', '1')]['fx']['effects']['limiter']['enabled'] is True
    assert len(strips[('b', '1')]['fx']['eq']['bands']) == 8
    assert 'bypass' not in strips[('b', '1')]['fx']['effects']
    assert state['targets']['sink_input'][0] == ['', '']
    assert 'Main.monitor' in [name for _nick, name in state['targets']['source_output']]
    assert 'Flat' in state['eq_presets'] and 'Voice' in state['fx_presets'] and 'Stereo' in state['channel_maps']


def test_a_phone_waiting_for_an_answer_gets_one_also_when_it_fails(remote):
    client = _welcomed(remote)
    assert _say(remote, client, t='device_remove', type='vi', id='99')[0]['error'] == 'invalid'
    assert _say(remote, client, t='device_edit', type='vi', id='99', nick='x')[0]['error'] == 'invalid'
    assert _say(remote, client, t='device_new', kind='nope', nick='x')[0]['error'] == 'invalid'
    assert _say(remote, client, t='list_hardware', kind='nope')[0]['devices'] == []

    remote._hardware = mock.Mock(side_effect=OSError('busy'))
    assert _say(remote, client, t='list_hardware', kind='a')[0]['devices'] == []
    assert _say(remote, client, t='device_new', kind='a', nick='x', device='y')[0]['error'] == 'failed'
    assert client in remote.clients


def test_numbers_that_are_none_are_refused(remote):
    client = _welcomed(remote)
    remote.handle_line(client, b'{"t":"volume","type":"vi","id":"1","value":Infinity}')
    remote.handle_line(client, b'{"t":"fx","type":"vi","id":"1","eq":{"preamp":NaN}}')
    assert remote.mixer.calls == []


def test_a_volume_is_kept_within_what_a_fader_can_do(remote):
    client = _welcomed(remote)
    _say(remote, client, t='volume', type='vi', id='1', value=9000)
    _say(remote, client, t='volume', type='vi', id='1', value=-5)
    assert [call[3] for call in remote.mixer.calls] == [153, 0]


def test_a_route_between_the_wrong_kinds_of_devices_is_ignored(remote):
    client = _welcomed(remote)
    _say(remote, client, t='route', in_type='a', in_id='2', out_type='vi', out_id='1', value=True)
    assert remote.mixer.calls == []


def test_a_command_for_a_device_that_is_gone_does_not_drop_the_phone(remote):
    remote.mixer = SimpleNamespace(apply_volume=mock.Mock(side_effect=KeyError('9')))
    client = _welcomed(remote)
    _say(remote, client, t='volume', type='vi', id='9', value=70)
    assert client in remote.clients


def test_a_ping_is_answered(remote):
    client = _welcomed(remote)
    client.sock.messages()
    assert _say(remote, client, t='ping') == [{'t': 'pong'}]


# Audio

@pytest.fixture
def started(remote):
    '''Phone audio whose process starts and whose devices appear.'''
    process = mock.Mock()
    process.poll.return_value = None
    with mock.patch.object(remote_controller.pw_phone, 'start', return_value=process) as start, \
            mock.patch.object(remote_controller.pmctl, 'device_exists', return_value=True):
        yield start


def test_audio_plays_to_the_phone_that_asked(remote, started):
    client = _welcomed(remote)
    client.sock.messages()
    _say(remote, client, t='audio', on=True, port=40000)
    started.assert_called_once_with('10.0.0.7', 40000, remote.mic_port, 'Pixel')

    remote._check_audio_started(remote.audio_process, 3)
    answer = client.sock.messages()[-1]
    assert answer['t'] == 'audio' and answer['on'] is True and answer['mic_port'] == 47801


def test_the_phone_gets_its_strips_the_first_time_only(remote, config, started):
    del config.devices['a']['10']
    created = []
    remote.connect('device_new', created.append)
    client = _welcomed(remote)
    _say(remote, client, t='audio', on=True, port=40000)
    remote._check_audio_started(remote.audio_process, 3)

    assert [(schema['name'], schema['device_type'], schema['device_class'], schema['channels']) for schema in created] == [
        (pw_phone.SINK_NAME, 'sink', 'hardware', 2), (pw_phone.SOURCE_NAME, 'source', 'hardware', 1),
    ]
    # what the mixer makes of them has to be a valid device
    for schema in created:
        assert DeviceModel(**schema).get_type() in ('a', 'hi')

    config.devices['a']['1'] = DeviceModel(**created[0])
    config.devices['hi']['2'] = DeviceModel(**created[1])
    created.clear()
    _say(remote, client, t='audio', on=True, port=40000)
    remote._check_audio_started(remote.audio_process, 3)
    assert created == []


def test_audio_that_does_not_start_is_reported(remote):
    process = mock.Mock()
    process.poll.return_value = 1
    client = _welcomed(remote)
    client.sock.messages()
    with mock.patch.object(remote_controller.pw_phone, 'start', return_value=process), \
            mock.patch.object(remote_controller.pw_phone, 'last_error', return_value='no such module'):
        _say(remote, client, t='audio', on=True, port=40000)
        remote._check_audio_started(process, 3)

    answer = client.sock.messages()[-1]
    assert answer == {'t': 'audio', 'on': False, 'error': 'no such module'}
    assert remote.audio_client is None and remote.audio_process is None


def test_audio_stops_when_its_phone_goes(remote, started):
    client = _welcomed(remote)
    _say(remote, client, t='audio', on=True, port=40000)
    process = remote.audio_process

    remote._drop(client)
    remote_controller.pw_phone.stop.assert_called_with(process)
    assert remote.audio_client is None


def test_another_phone_takes_the_audio_over(remote, config, started):
    config.remote_phones['other'] = RemotePhone(name='Other', secret=SECRET)
    first = _welcomed(remote)
    second = _welcomed(remote, 'other')
    _say(remote, first, t='audio', on=True, port=40000)
    first.sock.messages()

    _say(remote, second, t='audio', on=True, port=40001)
    assert first.sock.messages() == [{'t': 'audio', 'on': False, 'error': 'taken'}]
    assert remote.audio_client is second


def test_a_phone_cannot_stop_the_audio_of_another(remote, config, started):
    config.remote_phones['other'] = RemotePhone(name='Other', secret=SECRET)
    first = _welcomed(remote)
    second = _welcomed(remote, 'other')
    _say(remote, first, t='audio', on=True, port=40000)

    _say(remote, second, t='audio', on=False)
    assert remote.audio_client is first


def test_a_port_that_is_none_is_not_played_to(remote, started):
    client = _welcomed(remote)
    _say(remote, client, t='audio', on=True, port=80)
    started.assert_not_called()
