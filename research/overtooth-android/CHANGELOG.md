# Overtooth Built-in SDK 変更履歴

版の付け方は `docs/VERSIONING.md`。0.2.0 から、PCのイヤホン役と Raspberry Pi 4 試作機を相手に実機で動作を確かめている（遅延・安定性の判定用測定は未実施）。

## 0.4.4（2026-12-03）

QA-002 の残り：イヤホンの経路の順序の修正。公開APIは同じ。

直したこと
- **イヤホンの最初の音より先に `ACTIVE` + `EARBUD` が届くことがあった**：0.4.2 で「最初の音の塊を渡した時点で `ACTIVE`」にしたが、制御側の作業スレッドへ `ACTIVE` を頼むのが、音のスレッドがアプリへ塊を渡す**前**だった。速い PC では音のスレッドが先に終わるので見えず、GitHub の CI（負荷をかけた単体テスト）で見つかった。今は全部の受け手に渡し終えてから頼む
- スマホのマイクの経路は 0.4.2 のとおり（開始を呼んだスレッドで最初の塊を渡してから戻る）で、この問題はなかった

確かめたこと
- 【PC】`earbudActiveWaitsForASlowSink`：最初の塊で 150ms 止まるアプリの受け手を置き、イヤホンでもスマホのマイクでも音が先であること。**0.4.3 のコードでは必ず失敗し（`ACTIVE/EARBUD` が先）、0.4.4 では合格**。エンジンのテスト全部を3回
- エミュレーターの `LifecycleCheck` はイヤホンがないのでスマホのマイクの経路しか通らず、この問題は見つけられない（限界として記録）

## 0.4.3（2026-12-03）

設定値と引数の確かめの修正（QA-003・QA-004・QA-005）。公開APIの形は同じ（不正な値で例外を投げるようになった）。

直したこと
- **`MicOptions` が NaN を通していた**（QA-003）：`maxBufferMs`・`coverage` の確かめが `x < 下限 || x > 上限` の形で、NaN はどちらの比較も偽になって通った。NaN の `maxBufferMs` ではジッターバッファの再生時計が止まり、イヤホンの音が無音のまま戻らない（PC の模擬）。今は NaN・無限大も `IllegalArgumentException`（項目の名前つき）
- 時間の項目（`retryEarbudMs`・`connectTimeoutMs` など）は 0〜1時間（`dev.overtooth.core.Limits.MAX_TIME_MS`）。大きすぎる値はナノ秒の計算で桁あふれしていた
- エンジンの側でも確かめる：`PlayoutEngine.Settings.validate()`・`DuplexSession.Options.validate()`（作るときに呼ぶ）
- **`openStream(bufferMs)` に上限がなかった**（QA-004）：`Integer.MAX_VALUE` は桁あふれして 10ms のバッファに、1億は `OutOfMemoryError`。今は 60000ms（1分）を超えると `IllegalArgumentException`。40 未満は今までどおり 40
- **`Overtooth.get(null)` は2回目以降なら通っていた**（QA-005）：今は毎回 `IllegalArgumentException`
- `MicStream.read`：`out` が null なら `NullPointerException`、`offset`・`length` が配列の外なら `IndexOutOfBoundsException`。音があるかどうかに関係なく、すぐ確かめる（前は音が来たときだけ見つかった）。`length` 0 は待たずに 0。とても長い待ち時間（`Long.MAX_VALUE`）が桁あふれしてすぐ戻っていたのを直した

確かめたこと
- 【PC】`SettingsValidationTest`（NaN・無限大・桁あふれ、空の流れでの引数の確かめ、長い待ち時間）。エンジンのテスト全部
- 【エミュレーター】`LifecycleCheck` に `apisafety` を足した（公開APIの誤った呼び出しが決めた例外になること、端の値は使えること）。結果は研究記録

## 0.4.2（2026-12-03）

`ACTIVE` と最初の音の順序の修正（QA-002）。公開APIは同じ。

決めたこと（仕様）
- **`ACTIVE` を知らせる時点で、その音源の最初の音の塊はすでにアプリ（音声のリスナーと出力）に渡っている**。イヤホンでもスマホのマイクでも同じ。負荷が高くても、スレッドの順番がどうでも変わらない
- **音の塊は一度に1つの音源からだけ届く**。切り替えの間も混ざらない

直したこと
- スマホのマイク：最初の塊を、開始を呼んだスレッドで渡してから戻る（前は新しく作ったスレッドで渡していたので、負荷が高いとそのスレッドが遅れ、`ACTIVE` の 124ms 後に音が届いた回があった）
- イヤホン：最初のパケットが届いた時点でなく、最初の音の塊を渡した時点で `ACTIVE`（前はジッターバッファの分、約40ms 早かった）
- イヤホンに戻るとき：前はイヤホンの音が出る前にスマホのマイクを止めていた（短い無音）。今はイヤホンの最初の塊でスマホのマイクと入れ替わる。それより後のスマホのマイクの塊は渡さない

確かめたこと
- 【PC】音と状態を1つの記録に並べ、イヤホン → スマホ → イヤホンの各切り替えで「音が先、`ACTIVE` が後」、イヤホンに戻った後にスマホの音が来ないこと。CPU を忙しくするスレッドを走らせて20回。エンジンのテスト65件を3回

## 0.4.1（2026-12-03）

メモリの安全性の修正（QA-001）。公開APIの形は 0.4.0 と同じ（不正な引数で例外を投げるようになった）。

直したこと
- **`OpusCodec` が配列の外を読み書きしていた**：`Decoder.decode` の `frameSamples` や `Encoder.encode` の `samples` が配列より大きいと、libopus が配列の外へ書き（`decode`）、外から読んだ（`encode`）。エミュレーターではプロセスが落ちた（QA の報告）。SDK 自身の経路では長さが合っているので起きていなかった
- Java の側：配列が null なら `NullPointerException`、`samples` が Opus のフレーム（2.5〜60ms）でないか配列に収まらない、`frameSamples` が 2.5ms の倍数・120ms 以下・配列に収まる、のどれかを満たさない、標本化周波数・ビットレートが範囲外、パケットが 4000 バイトを超える、のときは `IllegalArgumentException`（`dev.overtooth.core.OpusLimits`）
- ネイティブの側：libopus に Java の配列のメモリを渡さない。決まった大きさの作業領域に JVM が範囲を確かめながら写し（`Get/Set…ArrayRegion`）、すべての長さを配列の長さと比べ直す。不正なら `OPUS_BAD_ARG`。呼び出し側が何を渡しても、配列と作業領域の外は読み書きされない
- `hasRedundancy` の長さの確認、`encode` で片方の配列だけ取れたときの解放漏れ、ビットレートの設定失敗の扱い
- SDK の復号器（`OpusFrameDecoder`）の `decode`・`hasRedundancy` を排他にした（`close` と同時に呼ばれても、解放した復号器を使わない）

確かめたこと
- 【PC】引数の確認の単体テスト（QA の2件、null、範囲外、整数の端の値）。エンジンのテスト63件
- 【エミュレーター】公開APIの誤った呼び出し9件がすべて決めた例外。ネイティブ層を直接、誤った長さ・null・モードで呼んで、すべてエラーで配列の番兵の値が変わらない。**ランダムな呼び出し20万回（ファジング）で、結果より先への書き込み・要求より多い結果 0件、クラッシュなし**。符号化・復号の時間は変わらない（復号 9.3µs／10ms）
- 実機（arm64・armeabi-v7a）での再試験は QA

## 0.4.0（2026-12-03）

0.3.2 に1項目を足した版（足しただけ。0.3.x と互換）。

足したもの
- `MicOptions.bridgeWhileReconnecting`（既定 false）：イヤホンとの接続が切れたら、つなぎ直しを待たずにすぐスマホのマイクで続け（`ACTIVE` ＋ `PHONE`、理由 `LINK_LOST`）、イヤホンが戻れば戻す。既定の false では従来どおり、つなぎ直しの間は `RECONNECTING`（無音）で、`reconnectTimeoutMs` を過ぎてから切り替える。実機（12-01）では切り替えまで約13秒無音だった
- 既定にするかは Owner の判断（仕様の変更にあたるため）

確かめたこと
- 【PC】模擬の回線（つなぎ直しの上限1.2秒）で、つなぎ直しの間の無音が「つなぎ直しの上限まで」から「300ms 未満」に。短い途絶ではイヤホンが戻ると切り替え直し、スマホのマイクを解放する。スマホのマイクが使えなければ従来どおり `RECONNECTING`（エンジンのテスト58件）
- 実機では未確認

## 0.3.2（2026-12-02）

スマホのマイク（フォールバック）の開始・停止の修正。公開APIは同じ。

直したこと
- **`ACTIVE` を、音が実際に流れ始めてから知らせる**。前は録音を開始した直後に `ACTIVE` を知らせ、最初の音はその後に届いた（エミュレーターで最大約150ms 後）。`ACTIVE` を「音が来ている」と受け取るアプリには、その間が無音に見えた（最小サンプルの自己検査で 1000回中6回の取りこぼし）。イヤホンの経路は前から最初の音が届いてから `ACTIVE`
- 録音が始まらない、または1.5秒以内に音が来ないときは、`ACTIVE` でなく `FAILED`（`FALLBACK_FAILED`）
- 録音の途中で読み取りが失敗したら、黙って音を止めるのでなく `FAILED`（`FALLBACK_FAILED`）を知らせる
- 停止の順序：録音を止める → 読み取りのスレッドの終わりを待つ → 録音を解放する（前は、読み取り中のスレッドを待たずに解放していた）
- 録音が「初期化されていない」で返ったとき（起動直後などに Android の音声サービスが一時的に断る）、最長2秒、間隔を伸ばしながら作り直す。前は1回で `FAILED` だった（エミュレーターの起動直後、30回中8〜17回）
- スマホのマイクが開始できなかった理由をログに残す（`Overtooth` タグの警告）。アプリには `FALLBACK_FAILED` などしか届かないため

配布物
- ビルドの識別：AAR と APK に `<SDKの版>+<コミット>[.dirty].<ビルド>`（SDK は起動時に1回ログに出す。Showcase と最小サンプルは画面と版名に出す）
- ネイティブライブラリにビルドした場所のパスが入らない（libopus の assert の文字列）。同じソースから別の場所でビルドしても同じバイト列になる

確かめたこと
- 【エミュレーター】開始・停止1000回：取りこぼし0（前は6）、`ACTIVE` から最初の音まで中央値0.2ms・最大4ms、すべて `ACTIVE`、警告・クラッシュなし
- 【PC】フォールバックが途中で失敗したとき `FAILED` になり解放されるテストを追加（エンジンのテスト56件）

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
