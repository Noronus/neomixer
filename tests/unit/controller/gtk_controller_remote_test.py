'''What the phone app changes through GtkController's apply_ methods, without a window.'''
from types import SimpleNamespace

import pytest

from neomixer.controller.gtk_controller import GtkController
from neomixer.model.device_model import DeviceModel


@pytest.fixture
def mixer():
    device = DeviceModel(name='one', device_type='sink', device_class='virtual', primary=False,
                         channels=2, channel_list=['FL', 'FR'], selected_channels=[True, True])
    edited = []
    fake = SimpleNamespace(
        device_repository=SimpleNamespace(get_device=lambda device_type, device_id: device),
        _effects_edited=lambda device_type, device_id: edited.append((device_type, device_id)),
    )
    return fake, device, edited


def _effects(device, **changes):
    effects = device.effects.model_dump(exclude={'bypass'})
    for name, values in changes.items():
        effects[name] = dict(effects[name], **values)
    return effects


def test_effects_from_the_phone_keep_the_bypass(mixer):
    fake, device, edited = mixer
    device.effects.limiter.enabled = True
    device.effects.bypass = True

    GtkController.apply_effects(fake, 'vi', '1', {'effects': _effects(device, limiter={'ceiling': -3.0})})
    assert device.effects.bypass and device.effects.limiter.ceiling == -3.0
    assert edited == [('vi', '1')]


def test_switching_an_effect_on_ends_the_bypass(mixer):
    '''As in the effects window: otherwise switching it on would do nothing that can be heard.'''
    fake, device, _edited = mixer
    device.effects.bypass = True
    GtkController.apply_effects(fake, 'vi', '1', {'effects': _effects(device, gate={'enabled': True})})
    assert device.effects.gate.enabled and not device.effects.bypass


def test_the_eq_is_changed_in_place_with_its_values_clamped(mixer):
    fake, device, _edited = mixer
    eq, shown = device.eq.model_dump(), device.eq
    eq['bands'][2]['gain'] = 99
    eq['enabled'] = True
    GtkController.apply_effects(fake, 'vi', '1', {'eq': eq})
    assert device.eq is shown and device.eq.enabled and device.eq.bands[2].gain == 24


def test_an_eq_with_another_number_of_bands_is_refused(mixer):
    fake, device, edited = mixer
    eq = device.eq.model_dump()
    eq['bands'] = eq['bands'][:3]
    with pytest.raises(ValueError):
        GtkController.apply_effects(fake, 'vi', '1', {'eq': eq})
    assert len(device.eq.bands) == 8 and edited == []


def test_presets_by_name(mixer):
    fake, device, _edited = mixer
    device.effects.bypass = True
    GtkController.apply_preset(fake, 'vi', '1', 'effects', 'Voice')
    GtkController.apply_preset(fake, 'vi', '1', 'eq', 'Bass Boost')
    GtkController.apply_preset(fake, 'vi', '1', 'eq', 'Nope')
    assert device.effects.gate.enabled and not device.effects.bypass
    assert device.eq.preset == 'Bass Boost'


def test_nothing_changes_when_one_part_is_wrong(mixer):
    fake, device, edited = mixer
    eq = device.eq.model_dump()
    eq['enabled'] = True
    with pytest.raises(ValueError):
        GtkController.apply_effects(fake, 'vi', '1', {'eq': eq, 'effects': {'gate': {'threshold': 'loud'}}})
    assert not device.eq.enabled and edited == []
