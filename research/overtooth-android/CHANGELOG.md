# Overtooth Built-in SDK 変更履歴

版の付け方は `docs/VERSIONING.md`。0.2.0 から、PCのイヤホン役と Raspberry Pi 4 試作機を相手に実機で動作を確かめている（遅延・安定性の判定用測定は未実施）。

## 0.3.1（2026-12-02）

配布物を外部の開発者向けに整えた版。公開APIと既定値は 0.3.0 と同じ。

変えたこと
- ネイティブライブラリが JNI の7関数だけを公開し、使わないコードを除き、デバッグ情報を外した。AAR が 2.13MB → 0.80MB（arm64 1.82MB → 0.38MB）。デバッグ情報つきの同じライブラリは `build/native/symbols/<abi>/` に残る（クラッシュの解析用）
- AAR に libopus の著作権表示（`META-INF/overtooth-sdk/THIRD_PARTY_NOTICES.txt`）。POM に Apache-2.0 と libopus の BSD 3-Clause を記載
- 公開APIのすべての型と項目に説明（`@param`・`@return`・`@throws`）。Javadoc の jar を AAR と一緒に配布
- `OvertoothDevice` の作成で、アドレスか対応状況が null なら `IllegalArgumentException`。`addOutput(null)` も同様（ほかの add と同じ）

確かめたこと
- 公開APIは 0.3.0 と同じ（203行）。javac の警告0（警告はエラー扱い）、SDK の lint 0件（警告もエラー扱い）、Javadoc の検査0件
- 新しいライブラリ：公開する名前が Java 側の native 宣言と一致、libopus の未解決シンボルなし、16KB ページ境界、デバッグ情報なし。x86_64 はエミュレーターで、R8 で縮小した Showcase のリリース版が Opus の符号化・復号をして PC 上の相手と通話できた（欠番0）。**arm64-v8a・armeabi-v7a は実機で未確認**

## 0.3.0（2026-12-02）

実機（Redmi Note 13 Pro 5G、PCのイヤホン役と Raspberry Pi 4 試作機）で見つかったことへの対応と、配布形式の拡大。0.2.0 と互換（足しただけ）。

足したもの
- `MicOptions.approvalTimeoutMs`（既定30秒）：機器がその場にいる（オーディオ接続中）のに接続がまだ通らないときは、機器側の承認待ちとみなして長く待つ。機器がいなければ従来どおり `connectTimeoutMs` でフォールバックする（Issue #5）
- ネイティブライブラリを3つの ABI で同梱：arm64-v8a、armeabi-v7a、x86_64（エミュレーター、ChromeOS）。`tools/build_native.py` が libopus をソースからビルドし、Windows・Linux・macOS で動く（Issue #7 の前半）
- 公開APIに `@NonNull` / `@Nullable`（androidx.annotation、コンパイル時のみ。実行時の依存は増えない）

直したこと（実機で発覚）
- 消えた機器への接続が約20秒止まり、タイムアウト（8秒）が効かずにフォールバックまで約30秒かかった：期限で接続を中止する。実機で13秒に
- 期限の直前に始まった接続が、成功の直前に打ち切られた：1回の試行に最低6秒を与える。実機でイヤホンへの復帰が19秒に

確かめたこと
- 異常系のテストに、承認待ちの2件（待つ・待った末に通る）を追加
- 並行処理のテスト3件を追加：多数のスレッドから同時に操作しながら回線が4回切れる、5スレッドから同時に停止（10回）、マイク制御を多数のスレッドから操作しながらフォールバックと復帰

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
