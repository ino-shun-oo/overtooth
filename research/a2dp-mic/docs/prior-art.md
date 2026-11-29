# 先行事例と出典

2026-11-29 時点の調査。要約ツール越しに読んだページが多いので、引用する前に原文を開き直すこと。
**見つからなかったものは「存在しない」ではなく「見つけられなかった」。**

## 仕様

- Multi-Profile Specification 1.0：音楽と通話の併用を禁じてはいないが、通話の着信時に送信側が一時停止すること（4.1.1.2）、通話中の再生開始をしないこと（4.1.9.2）を規定している。きっかけは通話の状態で、通話を伴わない回線についての規定は見当たらなかった
  https://www.bluetooth.com/specifications/specs/html/?src=mps_v1-0_1767118823/MPS_v1.0/out/en/index-en.html
- Multi-Profile の SDP 記録（0x113B）の各ビットは、通話の開始・終了などの切り替え場面を表す。音楽と通話音声を同時に鳴らすことを表すビットはない
  https://www.wireshark.org/docs/dfref/b/btsdp.html
  https://raw.githubusercontent.com/bluez/bluez/master/lib/bluetooth/sdp.h
- 未入手：SIG の白書「Simultaneous Use of HFP, A2DP and AVRCP」、コア仕様の該当箇所

## Android（AOSP `android16-release`）

行番号つきの読解結果は [observations.md](observations.md) の 3 節。該当ファイル：

- `packages/modules/Bluetooth/android/app/src/com/android/bluetooth/hfp/HeadsetStateMachine.java`、`HeadsetService.java`
- `frameworks/base/services/core/java/com/android/server/audio/BtHelper.java`、`AudioDeviceBroker.java`
- `frameworks/av/services/audiopolicy/managerdefault/AudioPolicyManager.cpp`
- `packages/modules/Bluetooth/system/bta/av/bta_av_main.cc`、`bta_av_aact.cc`、`system/btif/src/btif_a2dp_source.cc`

未確認：HyperOS 独自の変更、実機でのフラグの値、端末に入っている Bluetooth モジュールの版。

## Windows

- Windows 11 は、アプリがマイクを開くと通話用の経路を選び、ほかの再生音もそこへ流す
  https://learn.microsoft.com/en-us/windows-hardware/drivers/bluetooth/bluetooth-classic-audio
- 知られている回避策は Hands-Free Telephony の無効化だけで、これはマイクそのものを使えなくする
- Alternative A2DP Driver の FAQ は、通話用の経路が有効な間に送られた音楽をイヤホンは無視する、と述べている。測定データは示されていない
  https://www.bluetoothgoodies.com/a2dp/faq/

## Linux

- BlueZ は両方のプロファイルを同時に接続できる。どちらを流すかは上位の音声デーモンが決める。開発者は2011年の時点で「ほとんどのヘッドセットは両方を流せないだろう」と述べているが、試した記録ではない
  https://pulseaudio-discuss.freedesktop.narkive.com/tURHbBa2/setting-bluetooth-headset-connection-to-both-a2dp-and-hsp-at-the-same-time
- PipeWire / WirePlumber は、録音が始まると通話用のプロファイルへ切り替える方針（`bluetooth.autoswitch-to-headset-profile`）
  https://pipewire.pages.freedesktop.org/wireplumber/daemon/configuration/settings.html
- BlueALSA は音楽用と通話用の PCM を別々に見せる。両方を意図的に同時に開いた報告は見つからなかった
  https://github.com/arkq/bluez-alsa/wiki/PulseAudio-integration

## 双方向の音楽コーデック

FastStream、aptX-LL の戻りチャンネル、PipeWire の Opus 双方向は、どれもイヤホン側に専用の実装が要る。SBC と AAC だけのイヤホンでは使えない。

- https://www.spinics.net/lists/pulse-audio/msg30936.html
- https://github.com/PipeWire/pipewire/blob/master/spa/plugins/bluez5/README-OPUS-A2DP.md

## Bumble

- Windows では、コントローラを WinUSB に置き換えて使う
  https://google.github.io/bumble/platforms/windows.html
- Realtek 用のファームウェア読み込みがある
  https://google.github.io/bumble/drivers/realtek.html
- USB 経由の通話回線の転送に対応している。CVSD での確認が中心で、Windows での実績は見つからなかった
  https://github.com/google/bumble/pull/896

## 実機での報告

- 成功例：見つからなかった（同じホストから、2台構成とも）
- 否定的な記述：Philips の一部機種（2台構成でも不可とメーカーが回答）、CSR 系モジュール BC127（通話回線が開くと切り替わる）
  https://www.usa.philips.com/c-f/XC000011144/can-i-use-the-microphone-with-one-device-and-receive-audio-from-another-one-simultaneously
  https://forum.sierrawireless.com/t/bc127-multistream/13360
- 通話回線を開いたときにイヤホンが何を送ってくるかを、通信記録で示した資料は見つからなかった

## 読めなかった資料

PipeWire / WirePlumber の GitLab の議論（機械的なアクセスを拒否）、Stack Overflow、archive.org、AVSForum。
