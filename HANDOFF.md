# Overtooth 組み込み研究の引き継ぎ

更新日 2026-12-01 JST

作業ブランチ `research/earbud-audio`

1. OwnerがA2DP経路修正を適用し、SBCで音楽が再生できることを実機で確認した。
2. ALSA直接出力は左右独立。Androidからの左専用動画では右からも聞こえた。左右独立の試験WAVと、BlueZ・PipeWireの検査と2箇所のPCM比較をまとめた診断を追加した。
3. 専用WAVで左区間は左スピーカーのみ、右区間は右スピーカーのみから聞こえたとOwnerが確認した。SBC再生とHeadphonesモニターの結果を合わせてP4.2は合格。
4. P4.3とP4.4は合格。SBCステレオ再生とRFCOMM上りの同時動作を実機で確認した。HCI付き試行でも左右分離が聞こえ、SCO/eSCO関連は0件だった。次は上り開始が遅れた原因を診断し、P4.5のAAC-LC試験を準備する。

## P4.4の合格試行と既知の問題

HCIを90秒観測した追加試行ではACLデータ6,119件、SCO/eSCO関連4カウンターは0。Androidは接続ループ2回のうち後半の1回で、試行開始約46.26秒後からOpus 1,375フレームを受信した。受信区間の欠番・順序逆転は0。Ownerは試行の最後まで左右のスピーカーが別々に聞こえたことを確認した。 [HCI付き再試行](research/earbud-audio/linux/PHASE4.md#hci付き再試行)

60秒再試行では、Androidが上り1セッションで10 ms Opusを5,705フレーム受信し、欠番・順序逆転0、PONG 58回。上り動作中のHeadphonesモニターを18.05秒採取し、左右とも対側のテスト音は検出下限だった。Ownerは通信中にPiで左右が別々に聞こえ、全フレームを復号した57.05秒のWAVでも発話を聞き取れたと確認した。この試行のHCI集計は未受領。 [60秒の同時試行](research/earbud-audio/linux/PHASE4.md#60秒の同時試行)

Piの75秒間のHCI観測はACLデータ6,974件、SCO/eSCO関連4カウンターはすべて0。Androidの同試行の記録はRFCOMM 1セッション、10 ms Opusを2,633フレーム受信、欠番・順序逆転ともに0、PONG 27回。全フレームをWindowsで26.33秒のWAVに復号した。OwnerはPiの有線スピーカーで音楽が流れたが左右が分かれて聞こえなかったと報告した。同じ音源での比較と、WAV内の声の聞き取りが残る。 [実機測定記録](research/earbud-audio/linux/PHASE4.md#p44-初回の実機試行)

## P4.4の実行手順

同じPi・Android間で、SBCステレオ音楽をPiの有線スピーカーへ出しながらC270から声を送る。A2DPとマイクサービスは稼働中の状態を使う。Piで一時承認エージェントを開き、別のSSH画面で試行前から `python3 linux/pi_ctl.py radio --seconds 75` を実行する。Androidは `play=false` で受信を保存する。曲の継続、録音した声、ACLがある試行でのSCO/eSCOの観測0を照合する。 [P4.4の実行手順](research/earbud-audio/linux/README.md#p44--sbc音楽とc270の同時試験)

`radio` は計測中に画面表示がなく、観測窓が終了してから集計JSONを出力する。

HCI付き試行でPiは1回だけ上りを受理し、約14.31秒で1,378フレームを送出した。収音欠落、PCMおよび送信キュー破棄、期限切れ、符号化エラー、xrun、送信待ちは0。Androidには開始27.83秒後のI/Oエラーと、その18.43秒後の初回音声受信が記録されている。BlueZは初回失敗付近と試行終了付近に、切断処理時の接続先照会で `ENOTCONN` を記録した。初回失敗の発端は未確認。再発時はAndroidの例外と接続・承認・最初の音声の時刻を試行中に記録する。P4.5ではPiの既存SBC経路を使える状態で、インストール済みのPipeWire `1.4.2-1+rpt5` に対応するAAC-LCプラグインを準備する。 [P4.4の接続経過](research/earbud-audio/linux/PHASE4.md#上り開始遅れの切り分け)

## P4.5の再開手順

`aac_build.py` はRaspberry PiのPipeWire `1.4.2-1+rpt5` の配布ソースに対応した。Windowsで公式アーカイブ3点のハッシュを照合し、LinuxバックエンドのPythonテスト22件が通過した。Pi上でAACプラグインのビルドと共有ライブラリの読み込み確認に成功。`stereo_probe.py --graph-only` でAAC、activeなMPEG-2 AAC-LC、重複のないFL→FL・FR→FRを実機で確認した。次はテストWAVの左右を聴感で確認し、同じAndroidでC270上りを動かして無線観測と受信録音を照合する。 [P4.5の手順](research/earbud-audio/linux/README.md#p45--aac-lcでの同時試験)

Piの初回ビルドはMesonが既定でWirePlumberを取得しようとしたため構成が止まった。`-Dsession-managers=[]` と `--wrap-mode=nodownload` を追加し、Ownerによる再実行で `Installed the private AAC plugin for the Phase 4 media service.` を確認した。

OwnerはAAC-LCで左右が別々に聞こえなかったと報告した。同時マイク試験は保留。SBCで左右分離を確認済みの専用WAVをAndroidからPiに流し、既存の `python3 linux/stereo_probe.py --seconds 18` でHeadphones側のPCMを確認する。受信側の観測点も採取できれば比較する。更新版はAAC Transportのチャンネル数も表示する。 [AAC-LCの左右分離の調査](research/earbud-audio/linux/PHASE4.md#p45-aac-lcの左右分離)

上り開始前に専用WAVを再生した基準試行では、Ownerが左右別々に聞こえたと確認した。Headphonesモニターは17.96秒で、左68窓・右82窓の両方で反対チャンネルは検出下限。60秒の同時試行と比較する際の基準として保存した。 [再測定の詳細](research/earbud-audio/linux/PHASE4.md#p44-左右分離の再測定)

## P4.3の測定と診断履歴

最終試行ではOwnerがC270の声をAndroidの本体スピーカーから聞き取った。RFCOMMは1セッション、10 ms Opusを2,453フレーム受信、シーケンス欠番0、PONG 25回。Androidの実ルートはスピーカー（タイプ2）、音量84/150、書き込みエラー0。収音時刻からAndroid出力までの推定は中央値77.5 ms、P95 88.7 ms、P99 89.5 ms。 [実機測定記録](research/earbud-audio/linux/PHASE4.md#p43-合格試行)

`gain=0.5 pcm=true` の接続成功試行で10 ms Opusを2,382フレーム受信し、シーケンス欠番0、PONG 24、Android側PLC 6回。Androidの再生直前PCMは48 kHz・23.77秒、RMS −16.6 dBFS、ピーク −6.0 dBFS。Android出力時刻からの遅延推定は中央値76.7 ms、P95 100.1 ms、P99 100.4 ms。Ownerはこの試行も無音と確認した。 [再生直前PCMの測定記録](research/earbud-audio/linux/PHASE4.md#p43-android再生直前のpcm測定)

Ownerの画面では初回の診断版のボタンが見えなかった。改訂した `overtooth-android-playout-diagnostics-v2.apk` は表示名 **OTD Host Diagnostics**、確認用バージョン `0.1.1-playout-diag`。Ownerが端末上のバージョンと音声テストの起動を確認した。ADBの対象が複数ある場合は、USB接続が1台なら `-d`、複数なら試験端末を `-s` で指定する。

初回の単独テストでは実際のルートが内蔵スピーカー（タイプ2）、その時点のメディア音量の表示は0/150で、AudioTrackは36,000フレームの書き込みと再生ヘッドの進行を記録した。その後Ownerは音量表示が0から最大へ移動し、無音が続いたと報告した。さらに、短いテスト音がAndroid本体から聞こえたと確認した。表示が変動した原因と出音までに変更した条件は未確認。

次はテスト音が聞こえた音量を使い、Android上でC270の声を聞けることを確認する。Piの承認エージェントを開いた状態で既存のペアリングを使う。ADBの接続先が複数あるWindows PowerShellでは、USBで接続した試験端末の識別子をそのセッションの `ANDROID_SERIAL` に指定してから `run_phone.py` を実行する。P4.4はマイクの出音確認後に進む。

再試行でAndroidはRFCOMM接続1回、10 ms・16 kHzモノラルOpusを2,306フレーム受信、シーケンス欠番0、PONG 24回を記録した。接続に約6.46秒を要し、実際の受信区間は約23.08秒だった。Android再生側の締切超過とPLCは各16回。Androidの出力時刻に基づく遅延推定は中央値108.0 ms、P95 110.7 ms、P99 111.0 ms。

PiではC270を48 kHzで開き、10 ms Opusを2,310フレーム送出した。取得欠落、PCM破棄、送出キュー破棄、期限切れ、符号化失敗、ALSA xrunは各0。Ownerは出音を確認できなかった。WindowsでAndroidの受信データ2,306フレームをすべて復号し、23.06秒、全体のRMS −16.4 dBFSを確認した。試聴用WAVはホストのGit外の計測フォルダに保存した。P4.3は上り通信成立・Androidの出音未達。 [P4.3の定量記録](research/earbud-audio/linux/PHASE4.md#p43-rfcomm接続後の受信と再生)

### Androidで聞こえない場合の再試験

1. OwnerはWindowsの復号WAVに話した声が入っていたことを確認した。Androidでは別のアプリの音を本体スピーカーから再生し、メディア音量を確認する。
2. `gain=0.5 pcm=true` の最初の試行は `connect_ms=-1`、受信0、PCM未生成。次はPi側のサービス承認エージェントを起動し、`Default agent request successful` を確認する。試験が終わるまで端末を維持し、登録済みAndroidのOvertooth Duplexへの要求を承認する。Androidの音量は低めから上げ、本体をC270から離す。
3. 聴感と、Android側で音声出力に渡す直前のPCMを照合する。以前の `output_route` はアプリが選んだ優先出力で、実際のルートは未計測。P4.4は保留。

**Windows PowerShell**のホスト研究フォルダで実行する。

```powershell
py -3.13 android/run_phone.py "name=Pi codec=1 seconds=30 play=true gain=0.5 pcm=true"
```

### 初回の拒否と再試行方法

初回の30秒試行は `connect_ms=-1`、接続ループ36回、コーデック未選択、受信0、PONG 0。Androidのコードは `socket.connect()` が完了したあとに接続時間を記録する。RFCOMM接続がAndroid側で成功しておらず、HELLO・STARTやC270の収音に進んだ証拠はない。

Pi側は `OTD_READY draft=1 wire_version=0`、`ActiveState=active`、`SubState=running`。提示されたログに `OTD_OPEN` はなかった。AndroidのOTDログは `read failed` と `ret: -1` を返した。BlueZの同試行のログに、Overtooth Duplexの `org.bluez.Error.Rejected` と `Authentication attempt without agent` が繰り返し記録され、承認エージェント不在による拒否を確認した。

**Raspberry PiのSSHシェル**でBlueZ側のログを再確認する場合は、次で識別子を伏せて表示する。

```sh
sudo journalctl -b -u bluetooth.service --no-pager -n 20 \
  -g 'Overtooth Duplex|Authentication attempt without agent|authorization failure' |
  sed -E 's/([[:xdigit:]]{2}:){5}[[:xdigit:]]{2}/[address]/g'
```

上りユニットが稼働したまま、別のPi端末で `bluetoothctl --agent DisplayYesNo` を開始し、`default-agent` を入力する。Windowsから同じ30秒試験を1回実行する。承認要求が出たら、登録済みAndroidからのOvertooth Duplex（UUID `0f7e0001-4f54-4455-504c-455800000000`）であることを確認して承認する。試験後は `quit` で終了する。 [BlueZのRFCOMM承認経路](https://github.com/bluez/bluez/blob/5.82/src/profile.c) · [BlueZのサービス承認](https://github.com/bluez/bluez/blob/5.82/doc/org.bluez.Agent.rst)

Androidの接続エラーを再取得する場合は、**Windows PowerShell**で次を実行する。

```powershell
py -3.13 android/adb.py logcat -d -s 'OTD:I' '*:S' |
  Select-String 'link lost or not there yet:' | Select-Object -Last 3
```

Androidの音楽を一時停止する。**Raspberry PiのSSHシェル**でマイクサービスを起動し、`OTD_READY` を確認する。

```sh
cd ~/overtooth-phase4
python3 linux/pi_ctl.py start mic
python3 linux/pi_ctl.py logs mic
```

最初の実機起動ではsystemdが起動要求に応答した直後にログを読み、ログなしと表示された。原因は確認中。現在のユニットを起動したまま、次で `OTD_READY` と稼働状態を確認する。更新版の制御スクリプトは、新規起動分の `OTD_READY` を最大12秒待つ。

```sh
python3 linux/pi_ctl.py logs mic
systemctl --user show overtooth-p4-uplink.service \
  -p LoadState -p ActiveState -p SubState -p Result -p MainPID -p ExecMainStatus
```

既存のAndroidホスト計測アプリを使い、**Windows PowerShell**のホスト研究フォルダ `research/duplex-arch` から実行する。Androidの音量を下げてC270から離し、30秒の試験中にC270へ短い言葉を話す。

```powershell
py -3.13 android/run_phone.py "name=Pi codec=1 seconds=30 play=true gain=0.1"
```

Piの `logs mic` で `OTD_OPEN`、`OTD_PCM`、`OTD_CAPTURE` の `frame_ms=10` を確認する。Androidの受信フレーム、PING/PONG、話した内容の復号を記録する。P4.3の実機確認後にP4.4を扱う。 [試験手順](research/earbud-audio/linux/README.md#androidホストをwindowsから操作する場合)

## P4.2 左右分離の再現手順

- 最後の実機報告は `ActiveState=active`、`private_graph=reachable`、`codec=sbc`、Bluetooth側・Headphones側ともリンク2、`OTD_MEDIA_ROUTE codec=sbc`。このリンク数だけではFL/FRの組み合わせや重複は確定しない。
- 専用WAVの測定では、SBC Joint Stereo、44.1 kHz受信→48 kHz Headphones、全リンクがFL→FL・FR→FR、Headphonesへの重複入力0。17.96秒のHeadphonesモニターで反対側のトーンは検出されなかった。受信側PCMは0秒。 [実機測定の記録](research/earbud-audio/linux/PHASE4.md#専用wavのpi実機測定)
- Windowsの `overtooth-phase4-build/overtooth-p42-stereo.wav` は左660 Hzと右990 Hzを交互に収録した31秒の試験WAV。SHA-256は `6b91ba2b207327f00f53027164397cedd315a6e822c21d3dad4abdecb4b600aa`。音源はGit外に保存し、`stereo_probe.py --generate` で再生成できる。

**Windows PowerShell**で組み込みWorktreeを開き、診断スクリプトだけを転送する。

```powershell
$pi = 'overtooth@overtooth'
scp './research/earbud-audio/linux/stereo_probe.py' "${pi}:~/overtooth-phase4/linux/stereo_probe.py"
```

WAVをAndroidへコピーし、メディア出力をPiにして音楽プレーヤーで再生する。開始から数秒以内に **Raspberry PiのSSHシェル**で実行する。既存バンドルの `trial_audio.py` と、修正時に入れた `media_diag.py` を使う。

```sh
cd ~/overtooth-phase4
python3 linux/stereo_probe.py --seconds 18
```

- 専用WAVでも対側のスピーカーから聞こえる場合は、その聴感を記録する。元の動画との差と、Headphonesモニター以降の出力を切り分ける。
- 受信PCMを再測定する場合は、採取をノードのレートに合わせた更新版 `stereo_probe.py` を転送する。測定が成立しない場合は、新しい `link_checks` の出力を保存する。
- 受信側の分離が良く、Headphonesモニターだけ悪ければ、FL/FRリンクやHeadphonesの同じポートに入る複数のリンクを確認する。
- 採取のFL/FR検証が通らない場合は同じ再生で `python3 linux/stereo_probe.py --graph-only` を使う。PCMはPi上で一時処理し、集計だけを記録する。

WindowsのFFmpeg SBC Stereo往復で、既知のテスト信号の反対側が計算下限のままだったことを確認した。PiではHeadphones側を測定済みで、受信側のPCM比較と更新版の実機検証が残る。 [P4.2の測定記録](research/earbud-audio/linux/PHASE4.md#2026-12-01-sbc再生復旧と左右分離) · [詳しい試験手順](research/earbud-audio/linux/README.md#p42-左右が混ざる箇所を調べる)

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
