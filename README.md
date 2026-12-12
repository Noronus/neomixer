# NeoMixer

A virtual audio mixer for PipeWire with Voicemeeter's workflow: channel strips, A/B routing, a
parametric EQ on every input, and programs that stay where you put them.

![NeoMixer](docs/neomixer.png)

NeoMixer is a fork of [Pulsemeeter](https://github.com/theRealCarneiro/pulsemeeter) by Gabriel
Carneiro. It imports your Pulsemeeter config on first start.

## What it adds to Pulsemeeter

- **Programs are always listed.** Everything that connects to the sound server stays in the list,
  whether it plays, sits there silently or is not running at all. You can set a program up while it
  is off, or add one with **+** before it ever played anything.
- **Program routing is remembered.** A program's output, input, volume and mute are saved per
  program, and applied whenever its streams appear: on restart, after a reboot, or when the device
  it belongs on comes back.
- **Equalizer on every channel.** Eight parametric bands with a live curve, presets and a preamp, on
  inputs and outputs. Changes are inaudible to apply, and switching it off is instant, for comparing.
- **Effects on every channel.** Loudness normalization (EBU R 128) that keeps films at about the same
  volume, a compressor, a de-esser, a limiter and a noise gate, next to the EQ behind the **FX**
  button. Presets for movies, voice and music; each effect switches on and off instantly.
- **A spectrum and a clip LED per channel.** A click on a channel's meter shows its spectrum in a
  window of its own, which stays when the mixer is minimized. Under it, what the EQ and each effect
  do to the sound right now. The LED over the meter lights at 0 dB.
- **Text size that means something.** Set in points, it comes out the same physical size on every
  monitor, from the size each monitor reports, and follows the window when it moves to another.
- **The default device stays yours.** A lock on a virtual strip holds it as the default: when
  something else changes the default, as Steam does when the Frame connects, it switches back.
- **Reboots lose nothing.** Settings are saved as they change, also on SIGTERM. Virtual devices get
  their volume, mute and primary state back. It recovers by itself if the sound server restarts.
- **A layout that holds up.** Strips share the window width and programs flow into a grid of their
  own, however many there are the faders stay put and nothing scrolls sideways.
- **Starts at login**, from a switch in the settings, and keeps running in the tray when closed.
- **Your phone is a remote, a speaker and a microphone.** An Android app does what the mixer's window does
  from the couch: faders, mutes, routes, effects and EQ, the default device, where programs play, and adding
  strips. With its audio on, the phone is an output to route anything to, and its microphone an input.

![Effects](docs/neomixer-eq.png)

## Install

Download the package for your distro from the [latest release](https://github.com/Noronus/neomixer/releases/latest), then:

| | |
|---|---|
| Arch, CachyOS | `sudo pacman -U neomixer-*.pkg.tar.zst` |
| Fedora | `sudo dnf install ./neomixer-*.rpm` |
| Debian 13 | `sudo apt install ./neomixer_*_all.deb` |
| From this checkout | `pipx install .`, the first start adds the launcher to your menu |

It needs PipeWire with `pipewire-pulse`, and GTK 4, which the packages pull in. Quit Pulsemeeter
first: both would manage the same devices.

On GNOME there is no tray without the AppIndicator extension. NeoMixer still keeps running when
its window closes: start it again from the menu to get the window back.

## Using it

| | |
|---|---|
| Route an input to an output | Click **A1**, **B1**… on its strip. Right click for channel mapping and a per-route volume |
| Choose a program's output | The selector on its card. It is remembered |
| Open a channel's EQ and effects | **FX** on its strip. Right click switches all of them off or on without opening it |
| Keep a film at about the same volume | **FX**, then the **Movie** preset: normalization, compressor and limiter |
| Edit the EQ | Drag a handle for frequency and gain, scroll for Q, double click to zero the gain |
| See which frequencies are how loud, and what the effects do right now | Click the meter next to a channel's fader |
| Set a fader back to 0 dB | Double click it |
| Make a device the system default | **★** on its strip |
| Keep it the default, whatever other programs do | The lock on its strip |
| Mute or change the volume with keys, from any program | Settings menu, **Hotkeys…**. Your desktop asks once to confirm new keys |
| See a channel's volume while using its keys in another program | **On screen** next to its keys, in the same window |
| Quit for real | Settings menu, or the tray icon's menu, or `neomixer quit` |

Closing the window keeps NeoMixer running, since new streams only reach their remembered output
while it runs. Routes and effects also keep playing after you quit, until you log out.

Hotkeys go through the desktop's global shortcuts portal, the one way a program gets keys on Wayland:
KDE and GNOME have it. Holding a volume key keeps going up to 0 dB, past that takes a press each. A press
toward 0 dB snaps to it when it lands within 1 dB, or would go past it; that is a setting in the same window. On a
desktop without it, bind keys in its settings to `neomixer hotkey <hi|vi|a|b> <id> <mute|up|down>`.

With **On screen** switched on for a channel, its keys show its name, dB and volume the way the desktop shows the
system volume, while the mixer is not in front: KDE's own OSD, a full bar is 0 dB. Elsewhere it is a notification.

Files: `~/.config/neomixer/config.json` and `~/.local/state/neomixer/neomixer.log`.

## The phone app

Switch it on in the settings menu, **Phone…**, and install `neomixer-*.apk` from the
[latest release](https://github.com/Noronus/neomixer/releases/latest) on an Android phone (8 or newer) in the
same network. The app finds the mixer by itself. The first time, NeoMixer asks on the PC if that phone may
connect.

| | |
|---|---|
| Move a fader | Drag it, from anywhere on it: it moves by as much as your finger, and never jumps. Double tap for 0 dB |
| Route an input | The **A1**, **B1**… buttons under its fader. Hold one for that route's own volume |
| Effects and EQ | **FX** next to a strip's name: every effect, EQ band and preset of the mixer's effects window. Hold **FX** to switch them all off and on again |
| Default device, edit, remove | **⋮** on a strip. ★ next to the name marks the default |
| Where a program plays or records | **⋮** on a program. A program that is not running can be forgotten there |
| Add a strip | **+** next to a section's title |
| Hear the PC on the phone, and send its microphone | **Start audio**. **Listen** and **Microphone** under it switch each direction |
| Choose what the phone plays | Route inputs to the output **Phone**, or pick it as a program's output |
| Use the phone's microphone | **Phone Mic** is a hardware input: route it to a virtual output and pick that in the program |

The two strips appear the first time a phone starts its audio and keep their routes, volume and EQ: after that
the phone is like a headset that is plugged in while its audio is on. They leave when the last allowed phone is forgotten. Audio keeps running with the phone's
screen off, until you stop it in the app or from its notification.

It needs PipeWire's RTP modules, which come with PipeWire on Arch, Fedora and Debian. With a firewall on the
PC, allow TCP and UDP ports 47800 and 47801 from your network, with ufw:
`sudo ufw allow from 192.168.0.0/16 to any port 47800:47801 proto tcp` and the same with `proto udp`.
Nothing is encrypted, and a phone is only asked about once: use it on a network you trust.

Only what belongs to the PC stays on the PC: the settings menu, hotkeys, a route's channel mapping, and the
spectrum.

To build the app yourself: `android/build.sh`, with a JDK and the Android SDK's build-tools. No Gradle needed.

## How it works

Virtual devices are PipeWire null sinks, and routes are links between their ports, which is why
audio does not depend on the app running. The phone's audio is plain PCM in RTP over UDP, sent and received by
PipeWire's own RTP modules in a process of their own, which only runs while a phone has its audio on.

A channel's EQ is a `libpipewire-module-filter-chain` in a process of its own, spliced between the
device and its routes. Its nodes are passive, so an EQ never keeps a sound card awake. Parameters
change through `pw-cli set-param` without touching the audio; only a new filter type rebuilds the
chain. Programs can also play straight into a hardware output, or follow it as the default device.
That EQ is a WirePlumber smart filter, which takes every stream headed for the device.

The effects run in the same filter chain, built from PipeWire's builtin filters: a detector squares
each channel, takes the loudest, smooths it with a lowpass and turns that into a gain with `log`,
`linear`, `clamp` and `exp`, applied to all channels alike so the stereo image stays put.
Normalization measures with PipeWire's `ebur128` plugin (PipeWire 1.4 and newer) over 3 seconds.
Effects that are off stay in the chain with a gain of 0 dB, so switching one is instant. PipeWire reports
a filter's settings but not what flows through it, so while a spectrum window is open, a second
copy of the chain runs on the same input with the gains as its outputs, recorded with `pw-record`.

Programs are identified by what survives updates: the Flatpak id or process name, not the stream
name, which is `Factorio 2.1.24` today and `WEBRTC VoiceEngine` for half the internet. A stream's
target is set through the same `default` metadata store WirePlumber follows.

## Development

```sh
python -m venv --system-site-packages .venv
.venv/bin/pip install -e . pytest
.venv/bin/python -m pytest tests/unit

# The real app against a real, private sound server: real audio is measured through the EQ.
# Runs in its own PipeWire, WirePlumber, D-Bus and headless KWin, your audio is not touched.
.venv/bin/python tests/integration/lifecycle_test.py

# Hotkeys against real KDE, with real keys and its real dialog. Starts a portal, so only in a container
# (packaging/test.sh does this): .venv/bin/python tests/integration/kde_portal_test.py

# The packages, each built in a clean container of its distro, from what is committed
packaging/build.sh

# Installs them in clean containers, and runs all of the above against what got installed
packaging/test.sh
```

## License

MIT, see [LICENSE](LICENSE).
