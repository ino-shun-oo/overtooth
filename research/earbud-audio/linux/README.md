# Overtooth Duplex Phase 4 — Raspberry Pi 4

1. Pi向けに、A2DPステレオを有線出力へ送り、別のALSAデバイスから実マイクを取り込む構成を実装した。マイクのDSP、Opus、OTD通信は共通Cコードを使う。
2. 最新のAndroidホストと同じSDP UUID、HELLO、START、PING/PONG、10 / 20 / 40 msを使う。最優先はSBCでのPhysical Duplex。
3. Ownerが一度AndroidからPiへの音楽再生を確認した。その後は再生できず、専用セッションが経路の検出待ちになった。
4. `media_diag.py` で無音時の状態を記録する。P4.2のSBC経路と有線出力の左右分離を実機で確認してからP4.3へ進む。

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
| P4.4 Physical Duplex | `python3 linux/pi_ctl.py restart duplex --trace` | SBCで両方を開始する。Androidから音楽を流し、PiのC270に声を入れる。A2DPの左右と、同じAndroidが復号した声を確認する。まずマイク音声の即時再生を切り、確認は録音後に行う。 |
| P4.5 AAC-LC | `python3 linux/pi_ctl.py aac-build` が必要なら実行し、`python3 linux/pi_ctl.py restart duplex --codec aac --trace` | AndroidのBluetoothコーデック選択が可能ならAACを選び、再接続する。Piのログが `codec=aac` の試行だけをAACとして記録する。SBCはA2DPのフォールバックとして残す。 |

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

### AndroidホストをWindowsから操作する場合

既存のホスト研究環境で、最新版のアプリがインストール済みのAndroidを接続し、試験者が次を実行する。初回は録音優先にして音の回り込みを分ける。下記は **Windows PowerShell**。

```powershell
# ホスト研究フォルダ research/duplex-arch で実行
py -3.13 android/run_phone.py "name=Pi codec=1 seconds=30 play=false"
```

`codec=1` は10 ms、`codec=0` は20 ms、`codec=2` は比較用の40 ms。`name` はAndroidに表示されるペアリング名の一部で、ホストは部分一致で選ぶ。Piの候補が複数ある場合は一意に識別できる文字列を指定する。P4.3で声の復号を耳で確認する場合は、音楽を一時停止したままAndroidとC270を離し、Androidの音量を下げて `play=true gain=0.1` で話した内容を聴く。Androidアプリは内蔵スピーカーを優先する。音が回り込んだら再生を止める。回り込みとシーケンス欠番は別に記録する。結果を共有する際は `logs mic` の `OTD_` 行、Androidの集計、声を聴き取れたかを報告する。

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
- AACの追加プラグインはDebian arm64のPipeWire 1.4.2-1用に、バージョンとハッシュを照合してユーザー領域にビルドする。APTの配布元やシステムのプラグインパスは編集しない。バージョンが違うときは診断を先に共有する。

## 実装の境界

PipeWireとWirePlumberはA2DPの受信、出力のクロック調整、有線ヘッドホンの経路を担当する。試験用セッションのBlueZロールは `a2dp_sink` のみ。C270はALSAから独立して読み取り、既存の固定小数点DSPで16 kHzへ落とし、libopusと既存CのRFCOMMプロトコルで送る。マイク入力とステレオ出力のクロックを結合しない。C270は `plughw:CARD=WEBCAM,DEV=0` で開く。出力は `Headphones` というALSAカード名から選ぶ。

BlueALSAはSBC時の候補だが、DebianパッケージではAACが追加ビルドを要し、既存のD-Busサービス運用と競合しうる。生のBlueZ MediaEndpointと独自デコーダーも比較した。今回の実証では、WirePlumberのクロックと再生を使い、OTDの上り、計測、機種移植を共通化する。 [BlueZ Profile API](https://github.com/bluez/bluez/blob/master/doc/org.bluez.Profile.rst) · [WirePlumberのBluetooth設定](https://pipewire.pages.freedesktop.org/wireplumber/daemon/configuration/bluetooth.html) · [Debian 13 arm64のコーデック一覧](https://packages.debian.org/trixie/arm64/libspa-0.2-bluetooth/filelist) · [BlueALSAのDebianパッケージ](https://packages.debian.org/trixie/arm64/bluez-alsa-utils)
