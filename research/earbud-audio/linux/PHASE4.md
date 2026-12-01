# Phase 4 — Raspberry Pi 4 Physical Duplex

1. Raspberry Pi 4向けのLinux HAL、BlueZ RFCOMMサーバー、独立したA2DP再生サービスと試験スクリプトを実装した。
2. 共通のマイクDSPとOTD草案1を再利用した。最新ホストを用いた10 / 20 / 40 msの合成音声試験と、SBC・AAC-LCの仮想A2DP試験に合格した。
3. OwnerがP4.1を完了した。P4.2はSBC再生、Headphonesモニターと実スピーカーの左右分離を確認し、合格した。
4. P4.3とP4.4は合格。SBCステレオ再生とマイク上りが同時に動作し、同時試行のHCI計測でSCO/eSCOは観測されなかった。上り開始遅れの原因とAAC-LCは引き続き確認する。 [Pi実行手順](README.md)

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

AACの標準プラグインは未搭載。PiのPipeWireは `1.4.2-1+rpt5`。P4.5用の追加ビルドはPiの配布ソースとパッチを版・SHA-256で照合し、Overtooth専用領域のAACプラグインだけを生成する。Windowsでは配布元からの3ファイルの取得と照合、Pythonテスト22件を確認した。 [Raspberry Pi版のソース記述](https://archive.raspberrypi.com/debian/pool/main/p/pipewire/pipewire_1.4.2-1%2Brpt5.dsc) · [PipeWireのAAC種別定義](https://github.com/PipeWire/pipewire/blob/1.4.2/spa/plugins/bluez5/a2dp-codec-caps.h)

Pi上の初回ビルドは、SHA-256検査後のソース展開と5件のパッチ適用に成功。Meson 1.7.0はaarch64のネイティブビルドとしてBlueZ 5.82、SBC 2.1、FDK AAC 2.0.3を検出した。WirePlumberのMesonサブプロジェクト取得で構成が止まった。セッションマネージャーを空の配列に指定し、Mesonのサブプロジェクト取得を無効にした。修正版はPi上でビルドと共有ライブラリの読み込み確認に成功し、Overtoothのプラグイン領域に配置した。実行時はPiにインストール済みのWirePlumberを使う。 [PipeWireのビルド設定](https://github.com/PipeWire/pipewire/blob/1.4.2/meson_options.txt#L260-L263)

Piの専用PipeWireで `codec=aac`、BlueZのactiveなTransportで `MPEG-2 AAC-LC` を確認。受信は44.1 kHzのFL/FR、有線出力は48 kHzのFL/FR。1組のループバック経由で同じチャンネル同士のリンクが各段に2本ずつあり、有線出力には重複入力がなかった。`--graph-only` で取得したためPCMは採取していない。聴感と同時マイク上りは未確認。

## P4.2 実機試聴とログ診断

- OwnerがAndroidからPiのスピーカーへ音楽を送信でき、聴感上の異常も報告されなかった。BlueZのAudio Sink、SBCエンドポイントとMediaTransport、専用のPipeWire・WirePlumber・ルーティングプロセスの稼働を確認した。左右を分けた試聴と稼働中のSBCグラフの記録を残す。
- 通常のSSHの `wpctl status` は接続に失敗した。コードを確認すると、専用PipeWireのソケットは子プロセスだけに設定されている。`inspect` はそのソケットを指定して、再生を止めずにコーデックとアクティブなリンク数を返す。RTKitの警告はリアルタイム優先度に関する。 [PipeWireのソケット選択](https://docs.pipewire.org/page_man_pipewire_1.html) · [リアルタイムモジュール](https://docs.pipewire.org/page_module_rt.html)
- 旧 `logs` は `journalctl --user` の空の標準出力と取得時の診断を区別できなかった。この経路には永続ジャーナルが必要となる。Piの既存ログが管理者から取得できるかは実機で切り分ける。更新したCLIはユーザーから読めるジャーナルも検索し、取得できない場合は診断を表示する。新規サービスの標準出力と標準エラーはユーザー領域に追記する。稼働中のメディアユニットの出力先はそのまま使う。 [Debianのjournalctl](https://manpages.debian.org/trixie/systemd/journalctl.1.en.html) · [systemdの標準出力設定](https://manpages.debian.org/trixie/systemd/systemd.exec.5.en.html#StandardOutput=)

### 後続試行の無音と修正

- Ownerが再生不能を報告した。メディアサービスは実行中、専用PipeWireへ接続可能、`OTD_MEDIA_WAIT` のみ、`inspect` は `codec=unknown` かつ両側のリンク0。旧 `inspect` は送信元と出力の両方が選べて初めてコーデックを表示するため、この結果だけではSBC Transportの有無を判定できない。
- Raspberry PiのPipeWire `1.4.2-1+rpt5` の配布ソースを調べた。受信A2DPは既定の `Stream/Output/Audio`、`bluez5.media-source-role=input` なら `Audio/Source`。WirePlumber 0.5.8は生成前にノード規則を適用できる。初期構成にはこの指定がなく、`route.py` は `Audio/Source` を要求する。既定のクラスで経路候補が見つからず、明示的な入力クラスで候補に入ることを自動試験で再現した。実機の無音時にもこの差が出るかを `media_diag.py` で確認する。 [PipeWire配布ソース](https://archive.raspberrypi.com/debian/pool/main/p/pipewire/pipewire_1.4.2.orig.tar.bz2) · [Raspberry Piの差分](https://archive.raspberrypi.com/debian/pool/main/p/pipewire/pipewire_1.4.2-1+rpt5.debian.tar.xz) · [WirePlumberのノード規則](https://github.com/PipeWire/wireplumber/blob/0.5.8/src/scripts/monitors/bluez.lua)
- BlueZ `5.82-1.1+rpt2` の配布差分にはBroadcomのAVDTP優先度設定がある。Transportの `idle`、`pending`、`active` を変更する差分は確認されなかった。診断では登録済みのAndroidとの一致、Transportとコーデック、実行中の音声サービス、BluetoothとALSAのデバイス・プロファイル、全ノード・ポート・リンクを取得する。 [BlueZ配布差分](https://archive.raspberrypi.com/debian/pool/main/b/bluez/bluez_5.82-1.1+rpt2.debian.tar.xz) · [BlueZのTransport仕様](https://github.com/bluez/bluez/blob/5.82/doc/org.bluez.MediaTransport.rst)
- 受信A2DPに限ってノード種別を固定した。WirePlumberのプロファイル・ルート状態を専用ランタイムへ分離し、再接続後に同名ノードが再生成された場合はシリアルの差でループバックを結び直す。経路探索は登録済み端末、有線カード、A2DPのFactoryとプロファイルを照合する。

## 2026-11-30 終了時点の測定記録

| 条件 | 測定・観測 | 証拠 |
| --- | --- | --- |
| P4.1 Pi事前確認 | CPU温度 42.8 ℃、スロットリング `0x0`。Arm64ネイティブビルド成功、HeadphonesとWEBCAMを検出。 | Owner報告。負荷試験前の値。 |
| P4.2 初回 | AndroidからPiの有線スピーカーに音楽が流れ、聴感上の異常は報告されなかった。 | Owner試聴。左右を個別に聞いた結果は記録待ち。 |
| P4.2 後続試行 | メディアユニット稼働、専用グラフ到達可、経路待ちのまま無音。 `inspect` はコーデック不明、Bluetooth側0リンク、有線側0リンク。 | Owner診断。無音時のBlueZ Transportの測定は保留。 |
| 修正のローカル検証 | 模擬グラフ・ログ・計測のPythonテスト15件に合格。 | Windows上の自動テスト。Piの診断・修正適用は未実施。 |

この時点でP4.2の左右分離、P4.3以降のパケット・遅延・欠落率・実負荷は未測定。Piからの生ログ、識別子、音声データはこの記録に含めない。

## 2026-12-01 SBC再生復旧と左右分離

| 環境 | 測定・観測 |
| --- | --- |
| Raspberry Pi実機、修正版 | Ownerが `ActiveState=active`、`private_graph=reachable`、`codec=sbc`、両側各2リンク、`OTD_MEDIA_ROUTE codec=sbc` とBluetooth経由の出音を確認した。 |
| Android→Pi A2DP | 左チャンネル専用動画を再生した際に右スピーカーからも聞こえた。左右分離は未達。 |
| Pi ALSA直接出力 | Ownerが `speaker-test -D plughw:CARD=Headphones,DEV=0 -c 2 -t wav -l 1` で左右独立を確認した。 |
| Windows、合成信号 | 48 kHzの左右独立音源をFFmpegでSBC Stereoへ符号化・復号。最初の11秒の各40窓で反対側は計算下限の −160 dBFS、分離値は検出限界の148 dBだった。モノラル合成では0 dB、左右逆転では負の値になることもテストした。 |

### 専用WAVのPi実機測定

BlueZでSBC Joint Stereoが `active`。受信ノードは44.1 kHz、Headphonesは48 kHzで、両方とも2ch・FL/FR。受信ノードからループバックへの入力と、ループバックからHeadphonesへの出力はそれぞれFL→FL・FR→FR。Headphonesに入力するノードは1つで、同じポートへの重複入力はなかった。

| 観測点 | FL試験 | FR試験 |
| --- | --- | --- |
| Headphonesのモニター | 64窓、目的音 −5.0 dBFS、対側トーンは計算下限 | 82窓、目的音 −5.9 dBFS、対側トーンは計算下限 |
| SBC復号後の受信ノード | 採取用リンクが3回の確認ですべて未成立。PCMは0秒。 | 同左。 |

Headphonesの採取は17.96秒、FL/FRの採取用リンクは3回とも検証済み。対側の −160 dBFS 表示は解析器の下限。専用WAVを再生したとき、Headphonesに入るPCMで対側のテストトーンは検出されず、Ownerの試聴でも左区間は左スピーカーのみ、右区間は右スピーカーのみから聞こえた。試験WAVでSBC再生と左右分離の両方を確認したため、P4.2は合格。スピーカーの音響的な分離量と、元の動画の試行で右からも聞こえた原因は未確認。

受信側の再測定に向け、採取ストリームは各ノードの実フォーマットのレートを使い、対象名で接続する。採取できない場合にレコーダーの生成と入力リンクの状態を表示する。Windowsの自動テスト19件に合格した。採取失敗の原因と更新版による採取は実機で未確認。 [左右分離の試験手順](README.md#p42-左右が混ざる箇所を調べる)

## 実機の合格条件

| 運用マイルストーン | 次に保存する証拠 |
| --- | --- |
| P4.1 環境 | arm64ネイティブビルド、両ALSAカード、Bluetoothとユーザーサービスの状態 |
| P4.2 A2DP単独 | 合格。SBC再生、FL/FR経路、専用WAVで左右が別々の有線スピーカーから聞こえたことを実機で確認 |
| P4.3 RFCOMM単独 | 合格。C270の収音、PING/PONG、10 ms Opus受信、Android本体での声の聞き取りを実機で確認 |
| P4.4 Physical Duplex | 合格。同じAndroidでのSBCステレオ再生と実マイク上りを確認。同時試行のHCI計測でSCO/eSCOは0件 |
| P4.5 AAC-LC | Pi上でビルドし、activeなMPEG-2 AAC-LCと正しい左右リンクを確認。聴感では左右が分かれず、PCMの確認まで同時試験を保留 |
| P4.6〜8 | Pi投入、Android受信、出音の段階別データと欠落。60秒から段階的に、最後は実時間3時間 |

### P4.3 上りサービスの初回起動

Ownerの初回実行では `Running as unit: overtooth-p4-uplink.service` に続き、すぐの `logs mic` はログなしと表示した。systemdの `Type=exec` はPythonランチャーの実行から先を待たない。CのアップリンクがBlueZへの登録を完了すると `OTD_READY` を出力する。時間を置いたログとActiveStateを確認するまで、登録の成否は保留。Android接続と実マイクは未試験。更新版は新規起動分のレディー表示を待機し、登録エラー、プロセス終了、待ち時間超過を区別する。 [Debianのsystemdサービス仕様](https://manpages.debian.org/trixie/systemd/systemd.service.5.en.html#Type=)

### P4.3 Androidからの初回接続試行

30秒の実機試行。Windowsに保存された集計は `connect_ms=-1`、接続ループ36回、受信フレーム0、コーデック選択なし、PONG 0、実データ0バイト。Androidホストは `socket.connect()` の戻り後に接続時間を更新するため、この試行はRFCOMM接続の成立前に止まった。シーケンス欠けと遅延の表示0は集計対象のフレームがなかったため。A2DPのP4.2合格と独立して記録する。

追跡結果では、Piは `OTD_READY draft=1 wire_version=0` を出力して `active/running`。C実装が接続を受理した場合に出す `OTD_OPEN` は提示されたログに無かった。Androidは `read failed`・`ret: -1` を記録した。BlueZの当該試行のログにはOvertooth Duplexへの `org.bluez.Error.Rejected` と `Authentication attempt without agent` が繰り返し記録された。BlueZがアプリへの接続通知より前に、サービス承認エージェント不在を理由に拒否した。登録済みAndroidによる一時エージェント経由の承認、RFCOMM接続、実マイクの受信は引き続き実機確認待ち。 [BlueZのRFCOMM承認経路](https://github.com/bluez/bluez/blob/5.82/src/profile.c) · [BlueZの承認キュー](https://github.com/bluez/bluez/blob/5.82/src/adapter.c)

### P4.3 RFCOMM接続後の受信と再生

Androidの30秒実機試行を再実施。接続成立後、Androidホスト側の保存結果から以下の値を確認した。保存したのは集計のみ。

| 項目 | 観測値 |
| --- | --- |
| RFCOMM接続・受信 | 1セッション。接続6.46秒、最初の受信から最後の受信まで23.08秒。切断の記録0。 |
| Opus | 16 kHzモノラル、10 ms、24 kbit/s。受信2,306、シーケンス欠番0、順序逆転0。 |
| PING/PONG | PONG 24件。RTT最小6.4 ms、中央値48.0 ms、P95 91.2 ms。 |
| Android再生 | 再生2,287、締切超過16、PLC 16、アンダーラン0、出力待ち中央値39 ms。締切超過とRFCOMMの欠番は別の指標。 |
| 収音時刻からAndroid出力までの推定 | Android側89標本。中央値108.0 ms、P95 110.7 ms、P99・最大111.0 ms。目標100 msを上回った。 |

収音時刻はプロトコルの時計情報を用いたAndroid側推定。Pi内の収音からRFCOMM送出までの30 ms目標と、音響測定によるエンドツーエンドの確認は別途必要。

### P4.3 マイク収音とAndroid出音の切り分け

| 観測点 | 結果 |
| --- | --- |
| Raspberry Pi | `OTD_OPEN`、C270の `OTD_PCM`、`OTD_CAPTURE frame_ms=10` を確認。48 kHz、周期480フレーム、バッファ1,920フレーム。送出2,310フレーム、capture_gap・pcm_drop・tx_drop・expired・encode_err・xrun・blockedは各0。 |
| Windowsで復号したAndroid受信データ | 2,306フレームすべて30バイトで、既存のlibopusで23.06秒の16 kHz PCMへ復号。RMS −16.4 dBFS、1秒窓の中央値 −42.6 dBFS、最大 −8.4 dBFS。フルスケール付近のサンプル398個。PCM・WAVはGit外のローカル作業領域に保存。 |
| Androidの出力 | Ownerは無音と報告。試行のアプリゲイン0.1は振幅に −20 dBを適用する。記録された出力タイプはアプリの内蔵スピーカー指定。実際の出力先は未計測。 |

音声の強い区間でも再生されなかった理由は未特定。ゲイン・メディア音量・実際の出力先を確認し、次の試験で`pcm=true`を使ってAndroidの再生APIに渡す直前のPCMを採取する。C270と復号データにフルスケールへ達する区間があったため、次は通常の声量で試験する。 [Android AudioRouting](https://developer.android.com/reference/android/media/AudioRouting) · [次回の試験手順](../../../HANDOFF.md#androidで聞こえない場合の再試験)

OwnerのWindows試聴で、Androidから取得して復号したWAVに話し声が入っていることを確認した。後続の `gain=0.5 pcm=true` 試行は接続ループ31回、`connect_ms=-1`、コーデック未選択、受信0、PONG 0、再生前PCM未生成。今回の接続失敗の理由は未確認。ゲインを変更したときのAndroidの出音は判定保留。

### P4.3 Android再生直前のPCM測定

`gain=0.5 pcm=true` の再試行は接続1回、10 ms Opusを2,382フレーム受信、シーケンス欠番0、順序逆転0、PONG 24回。受信区間は23.79秒。Androidの再生締切超過6、PLC 6、アンダーラン0。前回の成功試行よりPINGの中央値は低かったが、試行をまたいだ遅延差の原因は切り分けていない。

Androidの再生APIへ渡す直前のPCMは48 kHz・23.77秒で、全体のRMSは −16.6 dBFS、1秒窓の中央値は −15.7 dBFS、ピークは −6.0 dBFS。Androidの報告時刻を使った遅延推定は92標本で、中央値76.7 ms、P95 100.1 ms、P99・最大100.4 ms。Ownerは実スピーカーから出音しなかったと報告した。音響遅延は未測定。

ホスト側Worktreeに、同じ48 kHzモノラルMedia AudioTrackで短いテスト音を鳴らすボタンを実装した。優先指定とは別に、実際の出力デバイス種別、メディア音量・ミュート、書き込みと再生ヘッドを記録する。WindowsでAPKを生成し、元のローカルAPKと署名証明書が同じことを確認した。 [Android AudioRouting](https://developer.android.com/reference/android/media/AudioRouting)

改訂版 `0.1.1-playout-diag` をAndroid実機で起動した。単独テストの実際の出力先は内蔵スピーカー（タイプ2）。AudioTrackは36,000フレーム（48 kHzで0.75秒）を書き込み、再生ヘッドも36,000フレーム進んだ。書き込みエラー0。そのときのメディア音量は0/150、ミュートフラグはfalseで無音だった。その後Ownerは音量表示が0から最大へ変わったと報告し、のちに短いテスト音がAndroid本体から聞こえたと確認した。

AOSP 16のメディア音量問い合わせは、そのストリーム用に選択されているデバイスの値を返す。出力を切り替えると、アプリのAudioTrackのルートと音量読み取りの対象が一致するかは実機での確認が必要。表示が変動した理由と、テスト音が出る直前に変わった条件は未確認。 [AOSPの音量取得実装](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-16.0.0_r1/services/core/java/com/android/server/audio/AudioService.java#L5292) · [P4.3の診断履歴](../../../HANDOFF.md#p43の測定と診断履歴)

### P4.3 合格試行

Ownerが、C270へ向かって話した声をAndroid本体で聞き取れたことを確認した。30秒試行の受信区間は24.51秒。RFCOMM接続は1セッションで、16 kHzモノラル・24 kbit/sの10 ms Opusを2,453フレーム受信し、シーケンス欠番と順序逆転は0、PONGは25回だった。Androidの出力先は内蔵スピーカー（タイプ2）、メディア音量84/150、書き込みエラー0。

収音からAndroid出力までの推定は95標本で、中央値77.5 ms、P95 88.7 ms、P99と最大89.5 ms。測定値はこの単独試行の推定。無線送出前の30 ms目標と長時間の安定性は未検証。

### P4.4 初回の実機試行

2026-12-01の30秒試行で、Androidは再生を無効にした状態でRFCOMM 1セッションを記録した。16 kHzモノラル、24 kbit/sの10 ms Opusを2,633フレーム受信し、シーケンス欠番と順序逆転は0、PONGは27回。受信側の到着遅れは中央値6 ms、P99 19 ms、最大27 ms。PING往復の中央値は23.5 ms、AndroidプロセスのCPU使用率は1コア換算で3.1%。Windowsで全フレームを26.33秒のWAVへ復号した。

Piの全アダプターを対象とする75秒のHCI集計はACLデータ6,974件。同期接続の要求・完了、Classic SCOコマンド、SCOデータは各0件だった。OwnerはPiの有線スピーカーから音楽が流れたが左右が分かれて聞こえなかったと報告した。音楽側のPCM測定と、マイクの復号WAV内の発話の聞き取りは保留。受信側の到着遅れは収音から無線送出までの遅延とは別の指標で、この試行ではAndroidの出力遅延を測定していない。

### P4.4 左右分離の再測定

SBC Joint StereoのTransportはactive。入力形式は44.1 kHz、Headphonesは48 kHz、ともにFL/FR。PipeWire上で観測した各リンクは同じチャンネル同士につながり、Headphonesへの重複入力は0。Headphonesモニターで18.01秒を採取し、660 Hzの候補37窓で左−47.3 dBFS、右−44.0 dBFS、分離量の中央値−5.0 dB。990 Hzの候補は1窓で、集計に必要な6窓に達しなかった。受信側の採取ストリームは接続が確認できず、PCMは0秒。計測時の再生音源とRFCOMMの動作状態が未確認のため、左右分離と混合箇所の判定は保留。

#### 専用WAVによる同時試験前の基準

Ownerは上り開始前に専用WAVを再生し、Piの有線スピーカーから左右別々に聞こえたと確認した。SBC Joint StereoのTransportはactiveで、FL→FL・FR→FR、Headphonesへの重複入力0。Headphonesモニターの17.96秒では、左660 Hzを68窓（目的側−10.2 dBFS、分離量の中央値149.8 dB）、右990 Hzを82窓（目的側−10.6 dBFS、分離量の中央値149.4 dB）で検出し、対側のレベルは両方とも計算下限の−160.0 dBFSだった。これらの分離量は診断の検出下限に基づく。受信側PCMは取得できなかった。上り動作中の同じ観測点と聴感は次の試行で確認する。

#### 60秒の同時試行

Androidは `play=false` で16 kHzモノラル・24 kbit/sの10 ms Opusを5,705フレーム受信した。RFCOMMは1セッション、接続に約2.46秒、シーケンス欠番と順序逆転は0、PONG 58回。受信側の到着遅れは中央値8 ms、P99 26 ms、最大56 ms。PING往復は最小6.0 ms、中央値16.7 ms。AndroidプロセスのCPU使用率は1コア換算で4.3%。

PiのSBC Joint StereoのTransportはactive。リンクは一貫してFL→FL・FR→FR、Headphonesへの重複入力0。Headphonesモニターの18.05秒で左46窓、右82窓を検出。目的側は両方とも−10.2 dBFS、対側は計算下限の−160.0 dBFSだった。受信直後のPCMは引き続き取得できなかった。

全フレームをWindowsで57.05秒のWAVへ復号した。復号PCMには660 Hzが36.7～40.7秒、990 Hzが41.7～42.6秒に観測され、テストWAVの左トーンから右トーンへの切り替えと一致した。Ownerは上り通信中にPiの左右のスピーカーが別々に聞こえ、復号WAV内の発話も聞き取れたと確認した。SCO/eSCO関連0件は初回試行の観測で、60秒試行のHCI集計は未受領。

#### HCI付き再試行

90秒のHCI集計でACLデータ6,119件。同期接続の要求・完了、Classic SCOコマンド、SCOデータは各0件。Androidの60秒試行では接続ループ回数が2回で、全1,375フレームは後半の1回から受信した。最初のフレームは試行開始後46.26秒。PONG 14回、受信区間のシーケンス欠番と順序逆転は0だった。13.75秒のWAVへ全フレームを復号した。Ownerは試行の最後までPiのスピーカーで左右のテスト音が独立して聞こえたことを確認した。この試行での左右分離の確認方法は聴感。最初の接続ループの終了理由は未確認。

#### 上り開始遅れの切り分け

Piのログでは、5,705フレームを受信した直前の試行に対応するセッションで5,708フレームを送出。次のセッションがHCI付き試行に対応し、`OTD_OPEN` と `OTD_CAPTURE` は各1回、セッション時間14.31秒、送出1,378フレームだった。収音欠落、PCM破棄、送信キュー破棄、期限切れ、符号化エラー、ALSA xrun、送信待ちはすべて0。間に別の受理済みセッションは記録されていない。`link_or_control` は読取り側の終了を示す共通の区分で、原因を特定する情報は含まない。両試行とも受理済みセッションの終了時にこの区分を記録した。

Android集計では最初の接続ループで試行開始27.83秒後にI/Oエラーを記録し、そこから18.43秒後に最初の音声を受信した。成功した `socket.connect()` の最初の所要時間は17.20秒。現時点のログにはサーバー受理後の収音や送出の異常がなく、アプリの受理ログより前の接続経路に調査対象を絞った。`logcat` の後日抽出では例外本文を取得できなかった。46.26秒は試行開始から初回受信までの時間で、音声パケット固有の遅延とは別の指標。

Piの `bluetooth.service` は12月1日21:17:10と21:17:45（JST）に、Overtooth Duplexの `ext_io_disconnected()` で `getpeername()` が `ENOTCONN` を返したと記録した。Android側の開始時刻と比較すると、それぞれ最初のI/Oエラー前後と60秒試行の終了前後に当たる。別機器の壁時計による比較で、厳密な時刻同期はない。BlueZ 5.82の該当箇所はソケット異常や切断の通知を受けてから接続先を照会する。初回接続をどちらが終了させたか、どの段階で待ったかは、この警告からは確定できない。 [BlueZの切断処理](https://github.com/bluez/bluez/blob/5.82/src/profile.c#L827-L856) · [接続先の照会](https://github.com/bluez/bluez/blob/5.82/btio/btio.c#L1025-L1035)

The Pi process uses an authenticated and authorized BlueZ RFCOMM profile and the user-selected bonded peer. On Linux 6.12, the RFCOMM BT_SECURITY query reports the requested level and returns zero for the key size. The service checks the returned level. [Linux 6.12 RFCOMM socket implementation](https://github.com/torvalds/linux/blob/v6.12/net/bluetooth/rfcomm/sock.c) · [BlueZ profile registration](https://github.com/bluez/bluez/blob/5.82/doc/org.bluez.ProfileManager.rst)

### P4.5 AAC-LCの左右分離

OwnerはAAC-LCで左右のスピーカーが別々に聞こえなかったと報告した。先行するグラフ観測ではSBCと同じFL/FRの対応で、出力側の重複リンクは0件だった。リンク名だけではPCMの左右分離は判定できない。AAC-LCの再生中にSBCで使用した専用WAVを使い、Headphonesモニターと受信側でPCMを採取できるか確認する。

Windows上では同じWAVをFFmpegで44.1 kHz・2チャンネルのAAC-LCに128/256 kbit/sで符号化し、復号と48 kHzへの変換を実行した。各条件で左右それぞれ123窓、反対側のテスト音は中央値で検出下限の−160 dBFSだった。Windows上のコーデック往復であり、AndroidのAAC送信やPiのFDK AAC復号はこの試験では扱っていない。

更新した診断はBlueZのAAC構成からチャンネル数を表示する。1または2の指定を識別し、不明または複数ビットの指定はnullとする。交渉したチャンネル数はPCM分離の測定と照合する。 [PipeWire 1.4.2のAAC構成](https://github.com/PipeWire/pipewire/blob/1.4.2/spa/plugins/bluez5/a2dp-codec-caps.h) · [PipeWireのデコーダー](https://github.com/PipeWire/pipewire/blob/1.4.2/spa/plugins/bluez5/a2dp-codec-aac.c#L554-L582)
