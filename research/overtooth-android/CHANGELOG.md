# Overtooth Built-in SDK 変更履歴

版の付け方は `docs/VERSIONING.md`。どの版も、実機のBluetoothでは未確認です（PC上のテスト、ビルド、エミュレーターまで）。

## 0.2.0（2026-12-01）

外部の開発者が使う前提で、公開APIを見直した版。**0.1.0 とは互換性がありません**（0.1.0 は外へ出していません）。

変えたこと
- 公開APIを `dev.overtooth.sdk` にまとめた。状態・出どころ・設定の型が、内部のエンジンの型（`MicController.State`、`MicFrame.Source`、`CodecConfig.Preference`）ではなく、`MicState`、`MicSource`、`LatencyMode`、`FallbackMode`、`AudioKind` になった
- 状態の通知は `MicListener.onMicState(state, source, reason)`。`addListener(executor, listener)` で、呼ばれるスレッドを指定できる。`Overtooth.mainExecutor()` を追加（Android 8 でも使える）
- 音声の受け取りは `MicAudioListener.onMicAudio(pcm, sampleCount, info)`、読み出し形は `MicStream`
- 通信品質は `MicQuality`（変更できないスナップショット。`isMeasured()` で値の有無が分かる）
- `MicOptions`：`preference` → `latency`、`maxHoldMs` → `maxBufferMs`。SDKが写しを取り、範囲外の値は `IllegalArgumentException`
- `OvertoothDevice.audioOutputActive` → `audioConnected`（「接続中」であって「再生中」ではないため）
- `LegacyHeadsetMic.start` の引数が `MicAudioListener` になった
- `AudioTrackSink` は `OvertoothMic.addOutput` で渡す（エンジンの型を公開APIに出さない）
- `Overtooth.PROTOCOL_VERSION`、`Overtooth.openMicrophone(device)` を追加

直したこと
- 音声スレッドの優先度を、測定したエンジンと同じ（URGENT_AUDIO）にした
- スマホが覚えているサービス一覧が古いときに、対応機器を「非対応」と決めつけない（機器に問い合わせ直す。60秒ごとに聞き直す）
- オーディオ接続中の機器を A2DP プロファイルから調べる
- STARTの送信に失敗したとき復号器を解放する。リスナーの中から `stop()` しても固まらない

足したもの
- 版の一元管理（`gradle.properties`）、Maven 形式での配布（`:sdk:publish`）、公開APIの差分検査（`tools/api_check.py`）
- 最小のサンプルアプリ `sample-minimal`（配布物だけを参照してビルドする）
- 異常系・リークのテスト10件（`ResilienceTest`）

## 0.1.0（2026-12-01）

最初の版。測定アプリから通信・音声処理・接続管理を切り出した。外へは出していない。
