# Overtooth 組み込み研究の引き継ぎ

更新日 2026-11-30 JST

作業ブランチ `research/earbud-audio`

1. Pi向けのLinuxバックエンド、P4.2診断ツール、A2DP経路の修正をローカルに保存した。
2. PipeWireが既定で生成するA2DP受信ストリームを旧 `route.py` が除外することを、配布ソースと模擬グラフで確認した。受信ノードを `Audio/Source` に指定する修正を用意した。
3. P4.1は完了。P4.2は一度出音した後に無音となった。今回の診断コマンドはPiで未実行、修正は未適用で、無音時の原因の実機確認と再生復旧は保留中。
4. 次回はP4.2の修正前診断から再開する。今回の引き継ぎ範囲はP4.2の再生確認まで。P4.3以降は保留する。

## P4.2の再開手順

最後の実機報告では専用メディアサービスが稼働し、専用PipeWireに接続できた。ログは `OTD_MEDIA_WAIT` で止まり、`inspect` は `codec=unknown`、両側のリンクは0だった。旧 `inspect` の `unknown` は送信元と出力の組を解決できなかった場合にも出る。BlueZのSBC Transportそのものは修正前診断で確認する。

### 1. 修正前の状態を採取する

Windows側の更新アーカイブは、組み込みWorktreeと同階層の `overtooth-phase4-build/overtooth-p42-routing-update.tar.gz`。SHA-256は `837ef0b2fa2e11bd8dff28adcbf108decc158045725225c02117ad1ce46016ef`。診断スクリプトと `fix/` 以下の置換用ファイルが入っている。

**Windows PowerShell**で組み込みWorktreeを開き、以前使用したSSH接続先に転送する。

```powershell
$pi = 'overtooth@overtooth'
$repo = git rev-parse --show-toplevel
$update = Join-Path (Split-Path -Parent $repo) 'overtooth-phase4-build\overtooth-p42-routing-update.tar.gz'
scp $update "${pi}:~/overtooth-p42-routing-update.tar.gz"
```

**Raspberry PiのSSHシェル**で、Androidのメディア出力先をPiにして音楽を再生した状態で実行する。`PYTHONPATH` はPiに導入済みの旧 `pi_ctl.py` と `route.py` を診断に使うための指定。診断のためのサービス再起動や再ペアリングは不要。

```sh
update="$HOME/overtooth-p42-update"
mkdir -p "$update" &&
tar -xzf "$HOME/overtooth-p42-routing-update.tar.gz" -C "$update" &&
cd "$HOME/overtooth-phase4" &&
PYTHONPATH="$PWD/linux" python3 "$update/media_diag.py"
```

### 2. 診断結果で適用を判断する

- 登録済みAndroidのSBC Transportが `pending` または `active` で、`pipewire.routing.enrolled_a2dp_stream_nodes` と `headphones_sink_nodes` の両方にIDがあれば、旧構成のクラス不一致が実機でも確認できる。
- 条件が異なる場合は修正適用を保留し、`bluez`、`pipewire.routing`、`services` を確認する。必要に応じて `pipewire.devices` のプロファイルと出力経路、`nodes`、`ports`、`links` を調べる。

クラス不一致を確認できた場合に限り、**Raspberry PiのSSHシェル**で修正を反映する。再起動するのはOvertoothのメディアサービスのみ。

```sh
cd "$HOME/overtooth-phase4" &&
update="$HOME/overtooth-p42-update" &&
install -m 0644 "$update/media_diag.py" linux/media_diag.py &&
install -m 0644 "$update/fix/route.py" linux/route.py.new &&
install -m 0644 "$update/fix/pi_ctl.py" linux/pi_ctl.py.new &&
systemctl --user stop overtooth-p4-media.service &&
mv linux/route.py.new linux/route.py &&
mv linux/pi_ctl.py.new linux/pi_ctl.py &&
python3 linux/pi_ctl.py start a2dp
```

再生中に `python3 linux/pi_ctl.py inspect` と `python3 linux/pi_ctl.py logs a2dp` を実行する。`codec=sbc`、`bt_output_links=2`、`headphones_input_links=2`、および左右別々の出音を実機で確認してP4.2を判定する。

### 保存済みの実装と検証

- `6227d27` で専用PipeWireの `inspect` とユーザー領域へのログ保存を追加した。`deb696a` で診断、受信A2DPのノード種別指定、WirePlumberの保存状態の分離、登録端末とALSAカードの照合、再生成されたノードの再接続を追加した。
- WindowsでLinuxバックエンド用のPythonテスト15件、Pythonの構文検査、配布アーカイブの内容確認に合格した。修正前の診断は `6227d27` のモジュールを読み込めることをWindows上で確認した。Piでの診断実行、修正後の再生、左右分離は未確認。 [P4.2の調査記録と技術資料](research/earbud-audio/linux/PHASE4.md#後続試行の無音と修正)
- 終了時のPiの観測値と未取得項目はPhase 4の測定記録に保存した。ホスト側のPC→Android実測とPiの結果は試験機材ごとに区別する。 [Piの測定記録](research/earbud-audio/linux/PHASE4.md) · [変更履歴](CHANGELOG.md)

## 以前の研究記録

- 仮想実験一式は研究ディレクトリで `python run_offline_checks.py --cc zig --sanitize --virtual-classic` を実行する。ホスト試験の詳細は [夜間研究記録](research/earbud-audio/RESULTS.md)。

- 実装と資料のコマンドは [研究ディレクトリ](research/earbud-audio/README.md) と [アーキテクチャ](research/earbud-audio/ARCHITECTURE.md) を参照。
- 作業先は組み込み専用Worktree `overtooth-earbud-rd`。公開用 Worktree と既存の研究領域を分ける。
- 夜間は実機を使わない。接続、ペアリング、スマートフォン操作、ADB、書き込み、ドライバーや PC 設定の変更を行わない。成果はこのローカルブランチに保存し、公開前の監査まで共有しない。
- Zig 0.15.2、Python 3.13、PlatformIO 6.2.0、ESP-IDF 5.5.0 と Espressif QEMU を前回使用。ホスト用・エミュレーター用のバイナリは Git の外でビルドする。
- 既存実験の CVSD ではマイク音声を取得できた。mSBC は回線データ取得まで。単一機材・ほぼ条件1回で、他機種への一般化はできていない。
- 未解決の Redmi 側の仮説は、ソフトウェアの経路選択、処理資源、左右イヤホン間の転送、無線スケジューリング。既存の結果からホスト排他制御だけでは説明できない。個別の仮説はソフトウェア PoC の成功だけでは判定できない。

- 44.1/48 kHz PCM の移植可能なレート変換と可変 ppm 入力を実装し、Windows の信号テストに合格。結果と再現方法は [夜間研究記録](research/earbud-audio/RESULTS.md)。次は仮想通信のキューと最初の HAL。

- 共通 HAL とタイムスタンプ付き仮想キューを実装。±950 ppm、順序入替、欠落、受信途絶からの復帰をテスト。結果は [Virtual PCM transport and HAL](research/earbud-audio/RESULTS.md#virtual-pcm-transport-and-hal)。

- 機種別プロファイルと明示的な TOML プラグインを実装。互換性テスト5件合格。詳細は [Profile plugins](research/earbud-audio/ARCHITECTURE.md#profile-plugins)。

- ESP32 統合ベンチはビルドと QEMU 起動に成功。QEMU タイマーの平均は 8 kHz で 1,511 µs、16 kHz で 1,533 µs／10 ms。実機 CPU・DMA・無線負荷は未測定。詳細は [ESP32 build and emulator assessment](research/earbud-audio/RESULTS.md#esp32-build-and-emulator-assessment)。

- Bumble LocalLink による仮想 Classic テストで、HFP 制御と eSCO 開閉、前・中・後の A2DP/SBC 復号を確認。仮想コントローラは SCO 音声ペイロードを配送しないため、マイクの音声処理テストは C 側で独立して実施。
- [次回試験手順](research/earbud-audio/NEXT_TRIAL.md) と計測 WAV の判定ツールを作成。合成テスト信号はこの Worktree の Git 無視対象領域に生成済み。
- SDK の 5.5 ヘッダーを確認し、[次の SoC バックエンドの境界](research/earbud-audio/SDK_INTEGRATION.md) を記録。BES2600WM SDK を IHC3 に適用できる根拠はない。

- マイクの PCM を送信周期に合わせて区切る処理を追加し、8/16 kHz のサンプル順序、再接続後に古い音が流れないこと、満杯時の挙動をホスト上で確認。Python 10 件、C 4 本、仮想 Bluetooth の通し試験は合格。更新した ESP32 の QEMU ベンチも成功。10 ms あたりの平均は 8 kHz で約 1.64 ms、16 kHz で約 1.49 ms。ベンチ全体の静的 RAM は 40,116 バイト。実機の CPU 負荷とマイク音声の無線配送は未測定。

## Overtooth Duplex 草案0

- イヤホン側の組み込み実装を開始。ホスト側の既存 Python/Android 実装と同じ RFCOMM の HELLO、START、AUDIO、STOP の形式を採用した。[インターフェース仕様](research/earbud-audio/duplex/INTERFACE.md)
- 固定サイズのマイク PCM と送信待ちキューを追加。無許可接続、欠落、混雑、番号の周回、STOP と切断を C の UBSan 付き試験で確認。固定小数点版 libopus 1.6.1 を使用。独立ホストによる 10/20 ms の復号と、Bumble の仮想 A2DP/RFCOMM 同時実行に合格した。
- 10/20 ms それぞれで1時間分の合成データを処理し、全36万ステレオブロックと、注入した欠落の内訳を確認。ホスト向けコーデック状態を 29,276 バイトから 15,268 バイト、通信状態を 2,648 バイトから 2,392 バイトに削減。プロトコルと固定小数点 Opus を Cortex-M33 向けにコンパイルした。
- ESP32 の QEMU で 10/20 ms と複雑度 0/2 の4組を測定。初期ベンチから静的 RAM の予約を 20,480 バイト削減し、最終イメージの静的 RAM は 87,900 バイト。エミュレーターの処理時間にはホスト負荷の影響があるため、実機の性能は未測定。次の開発基板実験に必要な [SDK の接続点](research/earbud-audio/SDK_INTEGRATION.md#overtooth-duplex-esp32-backend) と [対照試験](research/earbud-audio/NEXT_TRIAL.md#overtooth-duplex-を開発基板で評価する場合) を記録した。
