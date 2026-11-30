# Phase 4 — Raspberry Pi 4 Physical Duplex

1. Raspberry Pi 4向けのLinux HAL、BlueZ RFCOMMサーバー、独立したA2DP再生サービスと試験スクリプトを実装した。
2. 共通のマイクDSPとOTD草案1を再利用した。最新ホストを用いた10 / 20 / 40 msの合成音声試験と、SBC・AAC-LCの仮想A2DP試験に合格した。
3. OwnerがPi上でP4.1を完了し、P4.2で一度音楽を再生できた。後続試行はルーティング待ちで無音。PipeWireのノード種別とOvertoothの検出条件の不一致をソースで確認した。
4. `media_diag.py` で無音時のBlueZとグラフを採取し、修正後にSBC経路と有線出力の左右分離を検証する。P4.3はP4.2合格後に開始する。[Pi実行手順](README.md)

## ホスト仕様とPhase 1〜3の継承

The latest host `PROTOCOL.md` agrees with [the shared wire contract](../duplex/INTERFACE.md). The Python protocol still has HELLO wire version 0, PING/PONG and the existing SDP UUID. The Android app has updated reconnection and output timing code. The verified snapshots are `9b40400bb7323c8e149f819f14a2c00afcbb25bf787040c3c53ed1ed083e1c63` for PROTOCOL.md and `a178d4eb5ad468c1a95bac2db6fa4b877e3ae98b9497cd30093b8c22d7e31289` for Android Main.java. No wire changes were needed.

The new microphone-only call uses the same DC filtering and FIR as the established embedded router. The original audio router now calls the same helper. Linux uses its ALSA playback clock through the private PipeWire graph and the independent C270 capture clock through ALSA. Opus framing, sequence holes, capture timestamps, PING/PONG, expiry and audio discard on STOP or reconnect come from the shared C library. Specific I/O remains in the Linux backend. [Phase 1 and 2 results](../RESULTS.md) · [Phase 3 results](../duplex/PHASE3.md)

## Windows-side verification

- Zig 0.15.2 cross-compiled and linked the Linux C endpoint for AArch64 GNU/Linux against Debian 13 arm64 ALSA, GLib/GIO and Opus objects. The ELF declared the expected Linux libraries. The Pi later built and installed its own native binary during P4.1.
- The Windows suite passed the UBSan checks, the independent host's three frame modes and LocalLink SDP/RFCOMM with separate SBC and AAC AVDTP sessions. These sources were generated digitally and involved no microphone or radio.
- Fifteen Python unit tests use simulated graph snapshots, log records, HCI descriptions and Android timing records. They cover the A2DP source configuration, wrong node class, changing nodes on reconnect, exact peer and ALSA selection, redacted BlueZ transport reports, private socket selection and log collection. The Pi builds a native binary using its installed headers and library versions.
- Stock Debian 13 arm64 omits AAC from the Bluetooth SPA package. The optional private AAC build pins the Debian archives and selects the matching baseline plugin ABI. Actual plugin loading, AAC-LC negotiation and audible playback are P4.5 outcomes. [Debian Bluetooth package file list](https://packages.debian.org/trixie/arm64/libspa-0.2-bluetooth/filelist) · [PipeWire 1.4.2 codec build](https://github.com/PipeWire/pipewire/blob/1.4.2/spa/plugins/bluez5/meson.build)

## P4.1 実機の事前診断

Ownerの実機報告でP4.1を通過。Debian 13のArm64でカーネルは `6.18.60+rpt-rpi-v8`。BlueZは起動中、ユーザー用systemdは利用可能、ALSAの `Headphones` と `WEBCAM` を検出し、アップリンク実行ファイルの導入を確認した。WirePlumber、PulseAudio、BlueALSAの先行プロセスはいずれも検出されなかったため、P4.2は通常のペアリング手順から開始できる。

AACの標準プラグインは未搭載。PiのPipeWireは `1.4.2-1+rpt5`。現行の追加ビルドはDebianの `1.4.2-1` 専用のため、この環境向けの作業はP4.5で配布元の版を合わせてから行う。

## P4.2 実機試聴とログ診断

- OwnerがAndroidからPiのスピーカーへ音楽を送信でき、聴感上の異常も報告されなかった。BlueZのAudio Sink、SBCエンドポイントとMediaTransport、専用のPipeWire・WirePlumber・ルーティングプロセスの稼働を確認した。左右を分けた試聴と稼働中のSBCグラフの記録を残す。
- 通常のSSHの `wpctl status` は接続に失敗した。コードを確認すると、専用PipeWireのソケットは子プロセスだけに設定されている。`inspect` はそのソケットを指定して、再生を止めずにコーデックとアクティブなリンク数を返す。RTKitの警告はリアルタイム優先度に関する。 [PipeWireのソケット選択](https://docs.pipewire.org/page_man_pipewire_1.html) · [リアルタイムモジュール](https://docs.pipewire.org/page_module_rt.html)
- 旧 `logs` は `journalctl --user` の空の標準出力と取得時の診断を区別できなかった。この経路には永続ジャーナルが必要となる。Piの既存ログが管理者から取得できるかは実機で切り分ける。更新したCLIはユーザーから読めるジャーナルも検索し、取得できない場合は診断を表示する。新規サービスの標準出力と標準エラーはユーザー領域に追記する。稼働中のメディアユニットの出力先はそのまま使う。 [Debianのjournalctl](https://manpages.debian.org/trixie/systemd/journalctl.1.en.html) · [systemdの標準出力設定](https://manpages.debian.org/trixie/systemd/systemd.exec.5.en.html#StandardOutput=)

### 後続試行の無音と修正

- Ownerが再生不能を報告した。メディアサービスは実行中、専用PipeWireへ接続可能、`OTD_MEDIA_WAIT` のみ、`inspect` は `codec=unknown` かつ両側のリンク0。旧 `inspect` は送信元と出力の両方が選べて初めてコーデックを表示するため、この結果だけではSBC Transportの有無を判定できない。
- Raspberry PiのPipeWire `1.4.2-1+rpt5` の配布ソースを調べた。受信A2DPは既定の `Stream/Output/Audio`、`bluez5.media-source-role=input` なら `Audio/Source`。WirePlumber 0.5.8は生成前にノード規則を適用できる。初期構成にはこの指定がなく、`route.py` は `Audio/Source` を要求する。既定のクラスで経路候補が見つからず、明示的な入力クラスで候補に入ることを自動試験で再現した。実機の無音時にもこの差が出るかを `media_diag.py` で確認する。 [PipeWire配布ソース](https://archive.raspberrypi.com/debian/pool/main/p/pipewire/pipewire_1.4.2.orig.tar.bz2) · [Raspberry Piの差分](https://archive.raspberrypi.com/debian/pool/main/p/pipewire/pipewire_1.4.2-1+rpt5.debian.tar.xz) · [WirePlumberのノード規則](https://github.com/PipeWire/wireplumber/blob/0.5.8/src/scripts/monitors/bluez.lua)
- BlueZ `5.82-1.1+rpt2` の配布差分にはBroadcomのAVDTP優先度設定がある。Transportの `idle`、`pending`、`active` を変更する差分は確認されなかった。診断では登録済みのAndroidとの一致、Transportとコーデック、実行中の音声サービス、BluetoothとALSAのデバイス・プロファイル、全ノード・ポート・リンクを取得する。 [BlueZ配布差分](https://archive.raspberrypi.com/debian/pool/main/b/bluez/bluez_5.82-1.1+rpt2.debian.tar.xz) · [BlueZのTransport仕様](https://github.com/bluez/bluez/blob/5.82/doc/org.bluez.MediaTransport.rst)
- 受信A2DPに限ってノード種別を固定した。WirePlumberのプロファイル・ルート状態を専用ランタイムへ分離し、再接続後に同名ノードが再生成された場合はシリアルの差でループバックを結び直す。経路探索は登録済み端末、有線カード、A2DPのFactoryとプロファイルを照合する。修正後の実機再生は確認待ち。

## 2026-11-30 終了時点の測定記録

| 条件 | 測定・観測 | 証拠 |
| --- | --- | --- |
| P4.1 Pi事前確認 | CPU温度 42.8 ℃、スロットリング `0x0`。Arm64ネイティブビルド成功、HeadphonesとWEBCAMを検出。 | Owner報告。負荷試験前の値。 |
| P4.2 初回 | AndroidからPiの有線スピーカーに音楽が流れ、聴感上の異常は報告されなかった。 | Owner試聴。左右を個別に聞いた結果は記録待ち。 |
| P4.2 後続試行 | メディアユニット稼働、専用グラフ到達可、経路待ちのまま無音。 `inspect` はコーデック不明、Bluetooth側0リンク、有線側0リンク。 | Owner診断。無音時のBlueZ Transportの測定は保留。 |
| 修正のローカル検証 | 模擬グラフ・ログ・計測のPythonテスト15件に合格。 | Windows上の自動テスト。Piの診断・修正適用は未実施。 |

P4.2の左右分離、P4.3以降のパケット・遅延・欠落率・実負荷の実測データは未取得。Piからの生ログ、識別子、音声データはこの記録に含めない。

## 実機の合格条件

| 運用マイルストーン | 次に保存する証拠 |
| --- | --- |
| P4.1 環境 | arm64ネイティブビルド、両ALSAカード、Bluetoothとユーザーサービスの状態 |
| P4.2 A2DP単独 | AndroidがSBCを送信し、Piの有線出力で左右が別々に聞こえたことと経路ログまたは再生中のグラフ |
| P4.3 RFCOMM単独 | 最新ホストとのPING/PONG、10 msのOpus、実マイクで話した内容の復号 |
| P4.4 Physical Duplex | P4.2とP4.3を同じAndroidとの同時利用で確認。同期リンクは同じ試行のHCI集計で判断 |
| P4.5 AAC-LC | `codec=aac` の交渉を確認した状態でP4.4を再現 |
| P4.6〜8 | Pi投入、Android受信、出音の段階別データと欠落。60秒から段階的に、最後は実時間3時間 |

The Pi process uses an authenticated and authorized BlueZ RFCOMM profile and the user-selected bonded peer. On Linux 6.12, the RFCOMM BT_SECURITY query reports the requested level and returns zero for the key size. The service checks the returned level. The over-air setup and absence of SCO/eSCO remain part of the real trial. [Linux 6.12 RFCOMM socket implementation](https://github.com/torvalds/linux/blob/v6.12/net/bluetooth/rfcomm/sock.c) · [BlueZ profile registration](https://github.com/bluez/bluez/blob/5.82/doc/org.bluez.ProfileManager.rst)
