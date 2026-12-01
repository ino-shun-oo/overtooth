# Phase 3 hardware integration

1. LyraT v4.3 用に SBC / AAC-LC のステレオ再生と実マイクの Opus / RFCOMM 上りを実装した。
2. PC や Android 側の最新 Overtooth Duplex ホストが使う HELLO、PING/PONG、10 / 20 / 40 ms の設定に合わせた。
3. 実基板での起動、I2S の実信号、暗号化した無線の相互接続、30 ms の実測は未完了。
4. 接続と書き込みの承認後、基板の復旧手段を確認し、有線 I2S、Android との無線接続の順に検証する。

## 機材

- **Espressif ESP32-LyraT v4.3**。ESP32-WROVER-E と ES8388 を搭載する基板。電源・データ用 USB ケーブルと、左右を判別できる有線ステレオヘッドホンまたは2チャンネル録音機を用意する。LyraT Mini や ESP32-S3 は別の基板で、このイメージの対象外。 [LyraT v4.3 の公式資料](https://docs.espressif.com/projects/esp-adf/en/latest/multimedia-boards/dev-boards/board-esp32-lyrat-v4.3.html)
- 最新の Overtooth Duplex 計測アプリを使う Android スマートフォン。試験用ホストの Classic Bluetooth アドレスはローカルの SDK 設定にのみ保存する。
- 短いマイク試験用の外部音源。物理遅延の検証には、既知の音響マーカーを出す音源と同期した測定機器を使う。無線の送信時刻まで立証する場合は、タイムスタンプの取れる BR/EDR 測定環境を加える。

## ビルド

ESP-IDF **6.1.1** と ESP32 用 Xtensa GCC のシェルで作業する。固定小数点 libopus **1.6.1** の取得と SHA-256 は [前回の再現手順](../duplex/RESULTS.md#reproduction) を参照。ESP32 用アーカイブは同じツールチェーンで作る。

```powershell
cmake -S $opusSource -B $opusBuild -G Ninja -DCMAKE_C_COMPILER=xtensa-esp32-elf-gcc -DCMAKE_SYSTEM_NAME=Generic -DCMAKE_TRY_COMPILE_TARGET_TYPE=STATIC_LIBRARY -DCMAKE_BUILD_TYPE=MinSizeRel "-DCMAKE_C_FLAGS=-mlongcalls -ffunction-sections -fdata-sections" -DOPUS_FIXED_POINT=ON -DOPUS_ENABLE_FLOAT_API=OFF -DOPUS_DISABLE_INTRINSICS=ON -DOPUS_STACK_PROTECTOR=OFF
cmake --build $opusBuild
$env:OVERTOOTH_OPUS_INCLUDE = Join-Path $opusSource 'include'
$env:OVERTOOTH_OPUS_LIBRARY = Join-Path $opusBuild 'libopus.a'
idf.py -B $appBuild "-DSDKCONFIG=$localSdkconfig" build
```

空の `OTD_PEER` では有線の確認モードを起動し、Bluetooth 初期化をスキップする。実ホスト試験では `idf.py -B $appBuild "-DSDKCONFIG=$localSdkconfig" menuconfig` の **Overtooth Duplex LyraT** で認可したホストのアドレスを登録する。遅延の計測時は `OTD_TRACE` を有効にして再ビルドする。付録の SDK 構成や依存パッケージは `sdkconfig.defaults` と `dependencies.lock` に記録した。

ESP-IDF の SDK が SBC と AAC の A2DP エンドポイントを提供し、AAC の LATM から AAC アクセスユニットを取り出す。デコーダーは Espressif の `esp_audio_codec`。このライブラリは Espressif 製品に用途が限定される。該当バイナリは取得してローカルでリンクする。ES8388 の制御には Apache-2.0 の `esp_codec_dev` を使う。別 SoC には共通 C コアと Opus を再利用し、その SoC のデコーダー、I2S、Bluetooth SDK を接続する。 [ESP-IDF 6.1.1 A2DP API](https://github.com/espressif/esp-idf/blob/v6.1.1/components/bt/host/bluedroid/api/include/api/esp_a2dp_api.h) · [Espressif audio decoder](https://components.espressif.com/components/espressif/esp_audio_codec/versions/2.6.2/readme) · [ESP Codec Device](https://components.espressif.com/components/espressif/esp_codec_dev/versions/1.6.2/readme)

## 承認後に行う実機試験

1. LyraT v4.3 の型番とフラッシュ容量を確認する。開発基板に限り、USB-UART の BOOT/RESET で ROM ローダーに入れ、承認された既知の復旧イメージとフラッシュ引数を別途保存する。元イメージの保全が必要なら、その基板の権限と状態を確認してから正規ローダーの読み出し機能を使用する。復旧は同じローダーで既知の開発基板イメージを書き戻す。 [公式のブートモード手順](https://docs.espressif.com/projects/esptool/en/latest/esp32/advanced-topics/boot-mode-selection.html)
2. まず有線確認モードを承認済みの開発基板に書き込む。USB-UART のポートは基板を接続して確認し、`idf.py -p PORT -B $appBuild "-DSDKCONFIG=$localSdkconfig" flash monitor` をそのポートに対してのみ使う。左右交互の弱い試験音を確認し、UART の左右 ADC ピークで実マイクが入るスロットを選ぶ。再生系統と入力系統の両方が通った時点で無線試験へ移る。
3. 認可した Android ホストで `Overtooth LyraT` とペアリングする。アプリで OTD のサービスを見つけ、まず `codec=1` の 10 ms、次に `codec=0` の 20 ms を試す。SBC と AAC-LC はそれぞれ別の A2DP セッションで選び、基板の `media codec=` ログで交渉結果を確認する。既存ホストが音楽を開始しない環境向けに、基板は対象ホストの ACL 確立後、2秒待って AVDTP 開始を試みる。
4. 無音、左右別の音、外部マイク刺激を順に流す。START 前と STOP 後に新規のマイクパケットが無いこと、再接続後は再度 HELLO / START が必要なこと、PONG の時計が進むことを確認する。通常・ホスト受信停止・再開を測り、A2DP の左右が止まらないかを確認する。最後に一時間走らせ、欠落、再接続、割り当ての最小余裕とスタックを記録する。

## 遅延と処理負荷の記録

基板の UART ログを非公開領域に保存して、オフラインで集計する。

```powershell
python measure_latency.py $uartLog
```

`OTD_TX` は最初のサンプルから SDK が書き込みを受理するまでの推定値。起点は I2S 読み出し完了から10 ms戻した時刻なので、DMA の滞留があると過小評価しうる。`OTD_DONE` は SPP 完了イベントまでの推定値。無線の送信時刻と Android の着信、音声再生はそれぞれ別に計測する。ホストの PING/PONG と独立した物理マーカーを併用する。遅延しきい値を越えた未送信パケットは送出前に破棄するため、30 ms以内の割合と併せて破棄数も確認する。40 ms は送信頻度を比較するモード。 `OTD_MEDIA` と `OTD_ENCODE` は処理区間の経過時間とスタック余裕を記録する。
