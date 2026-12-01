# Overtooth Duplex Phase 4 — Raspberry Pi 4

1. Pi向けに、A2DPステレオを有線出力へ送り、別のALSAデバイスから実マイクを取り込む構成を実装した。マイクのDSP、Opus、OTD通信は共通Cコードを使う。
2. 最新のAndroidホストと同じSDP UUID、HELLO、START、PING/PONG、10 / 20 / 40 msを使う。最優先はSBCでのPhysical Duplex。
3. P4.2は合格。修正後のSBC再生と専用WAVの左右分離をHeadphonesモニターと実スピーカーで確認した。
4. P4.3とP4.4は合格。同じAndroidでのSBCステレオ再生とC270上りの同時動作を確認し、HCI計測でSCO/eSCOは観測されなかった。

## P4.1 — インストールとビルド

**Windows PowerShell**。リポジトリにはソースがあり、配布用tarはWindows側に生成する。以前にSSHが成功した接続先を `$pi` に設定する。

```powershell
$pi = 'overtooth@overtooth'
$repo = git rev-parse --show-toplevel
$bundle = Join-Path (Split-Path -Parent $repo) 'overtooth-phase4-build\overtooth-phase4.tar.gz'
scp $bundle "${pi}:~/overtooth-phase4.tar.gz"
```

**Raspberry PiのSSHシェル**。

```sh
tar -xzf ~/overtooth-phase4.tar.gz -C ~
cd ~/overtooth-phase4
python3 linux/pi_ctl.py setup
```

`setup` はAPTで指定の依存パッケージを用意し、Piでビルドして `~/.local/state/overtooth-p4/bin` に配置する。sudoの入力はPi上だけで行う。BlueZの再起動やペアリングはここでは行わない。次回は診断の `alsa_Headphones`、`alsa_WEBCAM`、`systemd_user`、`bluetooth`、`running_...`、`stock_aac_plugin`、`uplink_binary` の行を共有すればよい。再取得は `python3 linux/pi_ctl.py diagnose`。

## P4.2〜P4.5 — 実機試験の順序

下のコマンドは `~/overtooth-phase4` にいる **Raspberry PiのSSHシェル**で実行する。開始直後に `logs` で診断できる。基板の有線出力を低めの音量にしてからAndroidで再生する。

| 段階 | Piのコマンド | Androidと確認事項 |
| --- | --- | --- |
| P4.2 A2DP単独 | 初回のみ `python3 linux/pi_ctl.py pair` → `python3 linux/pi_ctl.py start a2dp`。再生中に `python3 linux/pi_ctl.py inspect` | Bluetooth設定で **Overtooth Pi 4** を選び、初回はペアリングを承認する。Piで選択したAndroidだけを試験対象にする。メディア出力をPiにして左右が別々に聞こえるか確認する。`inspect` の `codec=sbc` とBluetooth側・有線側のリンクを記録する。 |
| P4.3 RFCOMM単独 | `python3 linux/pi_ctl.py start mic` → `python3 linux/pi_ctl.py logs mic` | 音楽を一時停止してから、最新のOTD計測アプリで10 msのOpusを試す。`OTD_READY`、`OTD_OPEN`、`OTD_PCM`、`OTD_CAPTURE` の `frame_ms=10` とAndroid側の受信パケット数、PING/PONG、声の復号を確認する。 |
| P4.4 Physical Duplex | 必要なら `python3 linux/pi_ctl.py start duplex`。別のSSH画面で `python3 linux/pi_ctl.py radio --seconds 75` | 同じAndroidからPiへSBCでステレオ音楽を流し続け、その間にC270の声を録る。Androidのマイク音声再生を無効にし、Androidが受信したOpusを試行後に復号する。 |
| P4.5 AAC-LC | `python3 linux/pi_ctl.py aac-build` で準備し、`python3 linux/pi_ctl.py restart duplex --codec aac` で試験する。 | `stereo_probe.py` で `codec` が `aac`、activeなTransportの `aac_object_type` が `MPEG-2 AAC-LC` または `MPEG-4 AAC-LC` であることを確認する。 |

ペアリング中の `bluetoothctl` で必要なら `default-agent` を入力し、Androidと同じ照合番号を承認する。Androidの一覧にPiが出ない場合は、P4.1診断を確認する。未信頼デバイスのサービス承認をBlueZが求める環境では、別のPi端末で `bluetoothctl --agent DisplayYesNo` を起動し、`default-agent` を入力して試験中だけ承認できる状態にする。試験後は `quit` で終了する。サービス承認の設定とペアリング記録は利用者が管理する。

診断で既存のユーザー用WirePlumberが動作中なら、そのアカウントの音声を一時中断できるときに限って `python3 linux/pi_ctl.py pair --isolate-wireplumber` を使う。試験の `stop` や `restore` で再開する。他ユーザーのサービスやシステム設定には作用しない。

### 稼働中のA2DP経路とログの確認

OvertoothのPipeWireは `$XDG_RUNTIME_DIR/otd-p4-*/pipewire-0` に専用ソケットを作る。SSHからそのまま起動した `wpctl status` は通常セッションのソケットに接続する。音楽を流しながら `python3 linux/pi_ctl.py inspect` を実行すると、診断コマンドだけが専用ソケットに接続し、コーデックと前後のアクティブなリンク数を表示する。`codec=sbc` と各2リンクが通常のステレオ構成。左右の音が実際に分かれることは試聴で確認する。 [PipeWireのソケット選択](https://docs.pipewire.org/page_man_pipewire_1.html)

`logs a2dp` と `logs mic` は指定サービスのログを読む。更新後に起動するサービスは `~/.local/state/overtooth-p4/logs` に標準出力と標準エラーを記録する。更新前から稼働しているサービスについては読み取り可能なジャーナルを検索する。通常ユーザーでログが見つからないときは、必要に応じて次を **Raspberry PiのSSHシェル** で実行する。Pi上で管理権限を使い、当該ユーザーの経路ログだけを表示する。 [Debianのjournalctl](https://manpages.debian.org/trixie/systemd/journalctl.1.en.html)

```sh
sudo journalctl -b --no-pager -o cat -n 20 -g '^OTD_MEDIA_' \
  "_UID=$(id -u)" _SYSTEMD_USER_UNIT=overtooth-p4-media.service
```

`RTKit ServiceUnknown` はリアルタイム優先度を取得する経路の警告。再生が安定している間はそのまま試験し、途切れが観測された場合にスケジューリングの影響も計測する。 [PipeWireのリアルタイムモジュール](https://docs.pipewire.org/page_module_rt.html)

### `OTD_MEDIA_WAIT` のままで再生できない場合

Androidのメディア出力をPiにして音楽を再生したまま、**Raspberry PiのSSHシェル**で次を実行する。診断は読み取りのみで、Bluetoothアドレス、機器名、通信データを出力せずに、全ノード・ポート・リンク、デバイスのプロファイル、BlueZのTransportをJSONで表示する。

```sh
cd ~/overtooth-phase4
python3 linux/media_diag.py
```

| 観測 | 確認する箇所 |
| --- | --- |
| `enrolled_android.present`、`paired`、`connected` または `identity_matches_registration` が `false` | Piが登録情報で選んだAndroidと、Androidのメディア出力先を確認する。 |
| 登録済み端末のTransportがないか、再生中も `idle` | Androidでメディア出力がPiか、`bluez.adapters` に `a2dp-sink` があるか確認する。`pending` はストリーミング開始後・取得前で、`active` は取得済みを示す。 |
| SBCのTransportと `headphones_sink_nodes` があり、`enrolled_a2dp_stream_nodes` にIDが出る | 受信ノードは `Stream/Output/Audio` として生成されている。旧構成では明示的な再生経路から除外される。更新後の `explicit_a2dp_input_role` と `enrolled_a2dp_input_nodes` を確認する。 |
| `headphones_sink_nodes` が空 | `alsa_headphones_card` と `devices` の該当カードのプロファイル・出力経路を確認する。 |
| `processes.wireplumber.other_unit`、`pulseaudio.other_unit` または `bluealsa.other_unit` が1以上 | 別の音声セッションがBlueZやALSAを担当している可能性がある。既存セッションの用途を確認してから対処する。 |
| `route_match=true` でリンクが不足 | `logs a2dp` のループバックエラーと、`ports` のFL/FR、`links` の接続先と状態を確認する。 |

更新版はWirePlumberに受信A2DPノードを `Audio/Source` として生成するよう指定する。設定を反映する場合は専用A2DPサービスを一度だけ止めて `start a2dp` で起動する。Androidから音楽を流し、`inspect` のSBCと両側のリンク、左右を別々に聞き取れることを確認する。 [PipeWire 1.4.2の受信ノード](https://github.com/PipeWire/pipewire/blob/1.4.2/spa/plugins/bluez5/media-source.c) · [WirePlumber 0.5.8のノード規則](https://github.com/PipeWire/wireplumber/blob/0.5.8/src/scripts/monitors/bluez.lua) · [BlueZ 5.82のTransport](https://github.com/bluez/bluez/blob/5.82/doc/org.bluez.MediaTransport.rst)

### P4.2 左右が混ざる箇所を調べる

Windows上で、組み込みWorktreeのルートから試験WAVを生成できる。48 kHz・16 bitの31秒で、左660 Hzと右990 Hzが交互に3回鳴る。反対側のサンプルには0を書いている。

```powershell
py -3.13 research/earbud-audio/linux/stereo_probe.py --generate overtooth-p42-stereo.wav
```

診断の `stereo_probe.py` だけをPiの `~/overtooth-phase4/linux/` へ転送する。2026-11-30の修正版に含まれる `media_diag.py`、`pi_ctl.py`、`route.py` と、初期バンドルの `trial_audio.py` を使う。試験WAVをAndroidにコピーし、メディア出力をPiにして再生する。再生開始から数秒以内に **Raspberry PiのSSHシェル** で実行する。

```sh
cd ~/overtooth-phase4
python3 linux/stereo_probe.py --seconds 18
```

診断は専用グラフに一時的な採取ストリームを作る。受信ノードはSBCデコーダーとデバイスアダプターの出力、HeadphonesモニターはALSAへ渡す側のPipeWire内の観測点。各FL/FRリンクと、下流がモニターポートであることを確認してから分析する。採取PCMは終了時に破棄し、JSONの集計を出力する。接続図とTransportだけ調べる場合は `--graph-only` を使う。 [PipeWire 1.4.2のモニターポート](https://github.com/PipeWire/pipewire/blob/1.4.2/spa/plugins/audioconvert/audioconvert.c) · [PipeWireのループバック](https://docs.pipewire.org/page_module_loopback.html)

| 測定結果 | 次に調べる範囲 |
| --- | --- |
| 受信側の `FL` または `FR` がほぼ0 dB、または負の分離量 | 受信時点で混合または逆転がある。BlueZのSBCチャンネルモードと、Androidのモノラル音声・再生アプリの処理を確認する。 |
| 受信側は分離し、Headphonesモニターだけで分離量が減る | PipeWire内で変化している。FL/FR対応、ループバック、Headphonesの同じ入力ポートへの複数リンク、ミキサー・リサンプラー設定を照合する。 |
| 両方とも分離し、WAV試聴でも左右が独立する | P4.2の左右分離を確認。元のテスト動画との差を記録する。 |
| `tap_fl_fr_verified=false`、または左右の有効窓が各6個未満 | その観測点は判定保留。再生中の `--graph-only` と、採取時点でのリンク確認結果を保存する。 |

分離量は、目的側のトーンレベルから反対側の同周波数レベルを引いたdB値。 `separation_db_p10` と中央値を報告する。SBCの `joint-stereo` は2チャンネルモードで、実際の分離量はPCMから判断する。 [PipeWire 1.4.2のSBCモード](https://github.com/PipeWire/pipewire/blob/1.4.2/spa/plugins/bluez5/a2dp-codec-sbc.c) · [AndroidのBluetooth音声設定](https://developer.android.com/studio/debug/dev-options)

### AndroidホストをWindowsから操作する場合

既存のホスト研究環境で、最新版のアプリがインストール済みのAndroidを接続し、試験者が次を実行する。初回は録音優先にして音の回り込みを分ける。下記は **Windows PowerShell**。

```powershell
# ホスト研究フォルダ research/duplex-arch で実行
py -3.13 android/run_phone.py "name=Pi codec=1 seconds=30 play=false"
```

`codec=1` は10 ms、`codec=0` は20 ms、`codec=2` は比較用の40 ms。`name` はAndroidに表示されるペアリング名の一部で、ホストは部分一致で選ぶ。Piの候補が複数ある場合は一意に識別できる文字列を指定する。P4.3で声の復号を耳で確認する場合は、音楽を一時停止したままAndroidとC270を離し、Androidの音量を下げて `play=true gain=0.1` で話した内容を聴く。Androidアプリは内蔵スピーカーを優先する。音が回り込んだら再生を止める。回り込みとシーケンス欠番は別に記録する。結果を共有する際は `logs mic` の `OTD_` 行、Androidの集計、声を聴き取れたかを報告する。

### P4.4 — SBC音楽とC270の同時試験

P4.2、P4.3を通過したPiとAndroidを使う。両サービスが稼働中ならそのまま使用し、BlueZの一時承認エージェントをPiのSSH画面に開いておく。

1. 別の **PiのSSH画面**で `cd ~/overtooth-phase4`、次いで `python3 linux/pi_ctl.py radio --seconds 75` を実行する。Piのsudo入力が必要。試験開始より前に観測を始める。
2. **Android**でメディア出力先をPiに選び、ステレオの曲をPiの有線スピーカーから流す。再生を続けたまま、**Windows PowerShell**で下の試験を実行する。承認要求が出たらPiのエージェントで承認し、曲が流れている間にC270へ短い言葉を2～3回話す。

```powershell
$adb = 'C:\platform-tools\adb.exe'
$phone = & $adb -d get-serialno
if ($LASTEXITCODE -eq 0) {
    $env:ANDROID_SERIAL = $phone.Trim()
    py -3.13 android/run_phone.py "name=Pi codec=1 seconds=30 play=false"
}
```

3. Androidの受信集計、PiのHCI集計、曲の途切れや左右の変化を記録する。Windowsに保存したOpusを復号し、曲と重なった声が聞き取れることを確認する。HCI集計でACLが観測され、`sync_request`、`sync_complete`、`classic_sco_command`、`sco_data` がすべて0であることを確認する。試行後は承認エージェントを `quit` で終了する。

### P4.4 同時試験で左右が分かれない場合

1. 同じAndroidの再生アプリで、P4.2の `overtooth-p42-stereo.wav` を1曲リピートにし、出力先をPiにする。マイク上りを開始する前に、左区間と右区間がそれぞれ片側だけから鳴るか確認する。
2. **PiのSSH画面**で下のコマンドを実行する。測定後も同じWAVを再生し続ける。

```sh
cd ~/overtooth-phase4
python3 linux/stereo_probe.py --seconds 18
```

3. **Windows PowerShell**で前節のホストコマンドの `seconds=30` を `seconds=60` にして実行する。BlueZの承認が必要なら同じAndroidからの要求を承認する。**PiのSSH画面**で `python3 linux/pi_ctl.py logs mic` の最新の `OTD_OPEN`、`OTD_CAPTURE` を確認し、マイク上りが続いている間に同じ18秒の測定と聴感確認を行う。
4. 各区間の `codec`、`transport`、`topology`、`headphones_monitor`、取得できれば `decoded_source` と、左右のどちらから聞こえたかを比較する。`headphones_monitor` が分離している場合はPCM上の分離が保たれており、スピーカー出力側と聴感を切り分ける。受信側の採取が成立しなければ、その観測点は判定保留。

### P4.5 — AAC-LCでの同時試験

AACが標準プラグインにない環境では、Windowsの組み込みWorktreeから `linux/aac_build.py`、`linux/pi_ctl.py`、`linux/stereo_probe.py` をPiの `~/overtooth-phase4/linux/` に転送する。**PiのSSH**で作業する。

```sh
cd ~/overtooth-phase4
python3 linux/pi_ctl.py aac-build
```

依存パッケージの導入時にsudoが必要。ビルド中は稼働中のSBCサービスをそのまま使える。ビルドとライブラリ読み込み確認に成功したら、AACに切り替える。

```sh
python3 linux/pi_ctl.py restart duplex --codec aac
```

Androidで同じPiへメディアを再生する。必要なら端末のBluetooth音声コーデック設定でAACを選ぶ。専用WAVが鳴っている間に `python3 linux/stereo_probe.py --graph-only` で実際のコーデックとTransportのオブジェクト種別を記録する。AAC-LCと確認できたらP4.4と同じ上り、左右分離、SCO/eSCOの観測を行う。SBCに戻す場合は `python3 linux/pi_ctl.py restart duplex --codec sbc` を使う。

## P4.6〜P4.8 — 測定、最適化、長時間試験

**Raspberry Pi**で `restart duplex --trace` した後、次を実行する。同時にAndroidで既存アプリを実行する。音声・通信の実データやアドレスは公開用レポートに添付しない。

```sh
python3 linux/pi_ctl.py logs
python3 linux/pi_ctl.py measure --seconds 60
```

別のPiのSSHシェルから、**接続前から**HCIを観測する。Pi上のsudoが必要。出力はイベント件数だけ。ACLデータが観測された区間で、同期リンク作成のコマンドやイベント、SCOデータがすべて0か確認する。A2DPとOTDを実際に動かした区間と対応付ける。

```sh
cd ~/overtooth-phase4
python3 linux/pi_ctl.py radio --seconds 90
```

Piの集計はALSAキューと単調時計から推定した収音時刻から、LinuxのRFCOMMソケットが完全なパケットを受理するまでを測る。電波への送信時刻は別であり、厳密な無線送出時刻は同期したBR/EDR測定が必要。AndroidのJSONがある場合は、Windowsでも `linux/metrics.py <journal> --telemetry <telemetry.jsonl> --android <report.json>` で集計できる。Android受信から出音までの値は、PONG、Androidのフレーム時刻、受信時刻から一意に近いフレームに限って推定する。複数セッションではこの推定を省略する。実音響のエンドツーエンド値は同じレコーダー上の独立マーカーで確認する。Cカーネル投入とAndroidでの音声時計は差し引きせず別の観測として残す。

中央値、P95、P99、最大、パケット間隔、到着間隔誤差、Androidの出力待ち、バッファ傾向と欠落率を記録する。Cgroup CPUは1コアを100%とし、RAM、温度、`vcgencmd`が使用できる場合はスロットリングも記録する。A2DPの途切れは耳での左右確認か、既存の `trial_audio.py` と録音で確認する。経路再接続数は音の途切れ時間と別で扱う。

最初は30〜60秒、続いて10分、30分、3時間。音声が戻るまでの時間を測る切断・再接続試験は長時間安定性と別区間にする。通常時の音質を基準にして、30 ms超過とフレーム破棄数、100 ms目標とAndroidの欠落率を一緒に評価する。40 msモードは30 ms目標の判定対象から分ける。

## 運用

- `diagnose` は読み取りのみ。 `install` → `build` → `deploy` は個別にも実行できる。
- `start a2dp`、`start mic`、`start duplex` は試験用の一時的なユーザーサービスを起動する。 `stop` / `restart` はそのサービスに作用する。起動中の他の音声セッションが検出されたら、既存サービスを保持して診断結果を確認する。
- `restore` は試験サービスを止め、保存したBluetooth名を復元する。 `uninstall` はさらに試験用実行ファイルと登録先情報を除去する。ソース、測定記録、共用パッケージ、BlueZのペアリングは残す。試験で作ったペアリングの削除はAndroidとPiの設定から本人が行う。
- AACの追加プラグインはarm64のDebian `1.4.2-1` とRaspberry Pi `1.4.2-1+rpt5` に対応し、配布ソースのSHA-256を照合してユーザー領域にビルドする。Raspberry Pi版は対応する配布パッチを適用したソースを使う。FDK AACはDebianのパッケージをユーザー領域に展開する。配布バンドルにFDK AACのバイナリは含まれない。

## 実装の境界

PipeWireとWirePlumberはA2DPの受信、出力のクロック調整、有線ヘッドホンの経路を担当する。試験用セッションのBlueZロールは `a2dp_sink` のみ。C270はALSAから独立して読み取り、既存の固定小数点DSPで16 kHzへ落とし、libopusと既存CのRFCOMMプロトコルで送る。マイク入力とステレオ出力のクロックを結合しない。C270は `plughw:CARD=WEBCAM,DEV=0` で開く。出力は `Headphones` というALSAカード名から選ぶ。

BlueALSAはSBC時の候補だが、DebianパッケージではAACが追加ビルドを要し、既存のD-Busサービス運用と競合しうる。生のBlueZ MediaEndpointと独自デコーダーも比較した。今回の実証では、WirePlumberのクロックと再生を使い、OTDの上り、計測、機種移植を共通化する。 [BlueZ Profile API](https://github.com/bluez/bluez/blob/master/doc/org.bluez.Profile.rst) · [WirePlumberのBluetooth設定](https://pipewire.pages.freedesktop.org/wireplumber/daemon/configuration/bluetooth.html) · [Debian 13 arm64のコーデック一覧](https://packages.debian.org/trixie/arm64/libspa-0.2-bluetooth/filelist) · [BlueALSAのDebianパッケージ](https://packages.debian.org/trixie/arm64/bluez-alsa-utils)
