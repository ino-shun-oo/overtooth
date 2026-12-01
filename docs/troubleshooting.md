# Troubleshooting

Symptoms seen during the research so far, and how they were diagnosed. Each section links to the record with the full story.

## Raspberry Pi

**Connected, but the speakers stay silent; the service log shows only `OTD_MEDIA_WAIT`.**
`python3 linux/pi_ctl.py inspect` reported `codec=unknown` and zero links. In PipeWire 1.4.2 an incoming A2DP stream is created as `Stream/Output/Audio` unless `bluez5.media-source-role = "input"` is set, while the route script looked for `Audio/Source`. The current configuration sets the role and playback returned. Run `python3 linux/media_diag.py` to dump the graph, transports and competing audio services without addresses. ([record](../research/earbud-audio/linux/PHASE4.md#後続試行の無音と修正))

**`wpctl status` over SSH does not show the test graph.**
The test service runs a private PipeWire instance with its own socket under `$XDG_RUNTIME_DIR/otd-p4-*`. Use `pi_ctl.py inspect`, which connects to that socket.

**The phone cannot connect to the microphone service; BlueZ logs `Authentication attempt without agent`.**
BlueZ asks for service authorization and nobody answers. Run `bluetoothctl --agent DisplayYesNo`, enter `default-agent`, and approve the Overtooth Duplex request while testing. ([record](../research/earbud-audio/linux/PHASE4.md#p43-androidからの初回接続試行))

**Data arrives on the phone but nothing is heard from its speaker.**
In one case the media volume was 0. Decode the received Opus on a PC first to separate transport from playback, then check the actual output device and volume. ([record](../research/earbud-audio/linux/PHASE4.md#p43-マイク収音とandroid出音の切り分け))

**Left and right sound mixed.**
Test from the output backwards: `speaker-test` on the ALSA device, then a channel-isolated WAV with `linux/stereo_probe.py`. Use the test WAV rather than ordinary music when judging separation. AAC-LC currently mixes channels; use SBC. ([procedure](../research/earbud-audio/linux/README.md#p42-左右が混ざる箇所を調べる))

**AAC plugin build stops at the WirePlumber subproject.**
Configure PipeWire with `-Dsession-managers=[]` and `--wrap-mode=nodownload`. `pi_ctl.py aac-build` does this.

## Android and the SDK

**The SDK falls back to the phone microphone with a device that should support Overtooth.**
The phone may not have cached the earbud's service list yet. The SDK asks the device again and only treats it as unsupported after 3 seconds; it re-checks every 60 seconds. If the earbud asks for approval on each connection, the 8-second default wait may expire first.

**Fallback takes about 30 seconds.**
A Bluetooth connect to a missing device can block for about 20 seconds. SDK builds since the Phase 7 fix cancel it at the deadline (about 13 seconds end to end). ([record](../research/duplex-arch/results/2026-12-01-phase7.md))

**Echo call refuses to start.**
On the phone speaker, the returning voice would feed back into the microphone. Connect a headset first.

**`pm grant` or `input tap` is refused over ADB.**
Some phones block them. Grant permissions on the screen and drive the Showcase debug build with `am start` extras ([Showcase](showcase.md)).

## PC earbud role

**`HCI_Reset` times out after switching the controller to WinUSB.**
On the tested Realtek combo adapter, enabling its Wi-Fi function and replugging made HCI respond. See the [WinUSB record](../research/a2dp-mic/results/2026-11-29-stage0-winusb.md).

**Windows Bluetooth disappeared.**
The controller is on the WinUSB driver. Restore the vendor driver as described in the [experiment plan](../research/a2dp-mic/docs/experiments.md).
