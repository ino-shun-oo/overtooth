# Overtooth Built-in SDK 導入ガイド（Android）

- SDKの版：0.4.0（`Overtooth.VERSION`）。通信の版：0（`Overtooth.PROTOCOL_VERSION`）
- 対象：Android 8.0（API 26）以上。ネイティブライブラリは arm64-v8a・armeabi-v7a・x86_64（エミュレーター、ChromeOS）
- 状態：PC上の自動テスト、ビルド、エミュレーターでのライフサイクル確認。**実機では 2026-12-01 に、スマホ1台（Xiaomi XIG05）で PC のイヤホン役と Raspberry Pi 4 試作機（SBC）を相手に動作を確認**。遅延・安定性の判定用の測定（10分×8本、1時間）は未実施（確認項目は `DEVICE_CHECKLIST.md`）
- 最小の動く例：`../sample-minimal/`（Activity 1つ、約170行、ほかのライブラリなし）

## 1. 何をしてくれるか

| すること | しないこと |
|---|---|
| ペアリング済みの機器の一覧と、Overtooth対応の見込みを返す | ペアリング（スマホのBluetooth設定で行う） |
| イヤホンのマイク音声を、16kHz（または48kHz）のPCMでアプリへ渡す | 音楽の再生（アプリが普通にメディアとして再生すればよい） |
| 途切れたら自動でつなぎ直す。届かなければスマホ内蔵マイクへ切り替え、戻れば自動で戻す | 通話相手への送信（PCMをどう使うかはアプリが決める） |
| 遅延・補間の割合などの通信品質を数値で返す | バックグラウンドでの常駐（アプリのフォアグラウンドサービスの中で使う） |

音楽側には何もしません。**音楽も通話相手の声も「メディア」（`USAGE_MEDIA`）として再生する**のが要点です。
通話用の出力（`USAGE_VOICE_COMMUNICATION`）や `MODE_IN_COMMUNICATION` を使うと、Androidが通話用の回線を張り、音楽がモノラルに落ちます。

## 2. 組み込み

### 2.1 ライブラリを入れる

SDKは Maven 形式のフォルダとして配布します（`./gradlew --offline :sdk:publish` で `dist/maven/` にできる。中身は AAR、ソース、POM、チェックサム）。
このフォルダを置いた場所をリポジトリとして指します。ほかの依存はありません。

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        maven { url = uri("<dist/maven を置いた場所>"); content { includeGroup("dev.overtooth") } }
        google()
        mavenCentral()
    }
}

// app/build.gradle.kts
android { defaultConfig { ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") } } }   // 絞るなら必要なものだけ
dependencies { implementation("dev.overtooth:overtooth-sdk:0.4.0") }
```

AARを直接置く場合は `implementation(files("libs/overtooth-sdk-0.4.0.aar"))`。公開APIには `@NonNull` / `@Nullable`（androidx.annotation）が付いているので、Kotlin では null を返しうる戻り値（`activeDevice()`、`lastError()`、`device()`、`unavailableReason()`）が `?` の型になります。注釈はコンパイル時だけのもので、実行時の依存は増えません。`sample-minimal` は上の Maven 形式で SDK を参照しており、この手順どおりにビルドできることの確認を兼ねています。

- 実行時の依存はありません。R8/ProGuard の規則は SDK が持っているので、縮小したリリースビルドでもアプリ側の追加は不要です（2026-12-02、新しいプロジェクトで確認。端末での実行は未確認）
- **ライセンス表示**：AAR の中のネイティブライブラリに libopus（BSD 3-Clause）が入っています。アプリのライセンス画面などに、その表示を載せてください。全文は AAR の `META-INF/overtooth-sdk/THIRD_PARTY_NOTICES.txt` にあります。SDK 自体は Apache License 2.0 です
- APIの説明（Javadoc）は、AAR と同じ場所に `overtooth-sdk-<版>-javadoc.jar` として配布しています。手元では `./gradlew :sdk:apiJavadoc` で `sdk/build/docs/api` に HTML ができます

### 2.2 権限

AARのマニフェストが宣言します（アプリ側で書き足す必要はありません）。実行時の許可はアプリが求めます。

| 権限 | 使う場面 | 実行時の許可 |
|---|---|---|
| `BLUETOOTH_CONNECT`（Android 12以上） | イヤホンへの接続、機器の一覧 | 要る（「付近のデバイス」） |
| `RECORD_AUDIO` | スマホ内蔵マイクへのフォールバック、従来方式のマイク | 要る（「マイク」） |
| `MODIFY_AUDIO_SETTINGS` | 従来方式のマイク（`LegacyHeadsetMic`）だけ | 不要 |

## 3. 最小の例

```java
Overtooth overtooth = Overtooth.get(context);
if (!overtooth.hasPermissions()) { requestPermissions(overtooth.requiredPermissions(), 1); return; }

OvertoothDevice device = overtooth.activeDevice();              // オーディオ接続中の機器。無ければ null（内蔵マイクになる）
OvertoothMic mic = overtooth.openMicrophone(device);            // まだ接続しない
mic.addListener(overtooth.mainExecutor(), (state, source, reason) -> {
    // メインスレッドで呼ばれる
    // ACTIVE + EARBUD：イヤホンのマイク（音楽はステレオのまま）
    // ACTIVE + PHONE ：内蔵マイクに切り替え中。reason が理由（SERVICE_NOT_FOUND＝非対応の機器 など）
    // RECONNECTING   ：つなぎ直し中（この間は音が来ない）
});
mic.addAudioListener((pcm, sampleCount, info) -> {              // 音声スレッド。16kHz・モノラル・16bit
    encoder.feed(pcm, sampleCount);                             // ブロックしない。pcm は呼び出しの間だけ有効
});
mic.start();
// …
mic.stop();                                                     // 通話の終わり、onDestroy などで必ず呼ぶ
```

Kotlin でも同じ形です（`mic.addListener(overtooth.mainExecutor()) { state, source, reason -> … }`）。
通話アプリの中での使い方は `showcase/.../call/CallEngine.kt` の `startMic()`。

## 4. API

公開APIは `dev.overtooth.sdk` パッケージです（一覧は `../api/overtooth-sdk.api`。変更は `tools/api_check.py` が検出します）。

### 4.1 `Overtooth`（入口）

| メソッド | 返すもの |
|---|---|
| `Overtooth.get(context)` | このアプリ用のSDK（アプリケーションコンテキストだけを持つ） |
| `requiredPermissions()` / `hasPermissions()` / `hasBluetoothPermission()` | 実行時の許可 |
| `unavailableReason()` | いま使えない理由（`BLUETOOTH_UNAVAILABLE`、`PERMISSION_MISSING`、`DECODER_FAILED`＝非対応のCPU）。使えるなら `null` |
| `devices()` | ペアリング済みのオーディオ機器。オーディオ接続中 → 対応の見込みあり → 名前順 |
| `activeDevice()` | オーディオ接続中の機器、または `null` |
| `headsetOutputPresent()` | 音の出先がヘッドセット（Bluetooth・有線・USB）なら `true` |
| `openMicrophone(device)` / `openMicrophone(device, options)` | マイク（まだ接続しない）。`device` が `null` なら内蔵マイクだけ。設定値が範囲外なら `IllegalArgumentException`（どの項目かを含む） |
| `mainExecutor()` | メインスレッドで実行する `Executor`（Android 8 でも使える） |

`OvertoothDevice`：`name`、`address`、`support`（`LISTED`／`NOT_LISTED`／`UNKNOWN`。接続前の見込み）、`audioConnected`。
`address` は個人に結び付く情報です。ログに出したり外へ送ったりしないでください（`toString()` には含めていません）。
`NOT_LISTED` はスマホが覚えている一覧に無いという意味で、一覧は古いことがあります。SDKは接続を一度試し、機器に問い合わせ直してから「非対応」と判断します。

### 4.2 `MicOptions`

| 項目 | 既定 | 意味 |
|---|---|---|
| `latency` | `BALANCED` | `BALANCED`＝10msフレーム（安定）。`LOW_LATENCY`＝5ms低遅延（イヤホンが出していれば）。`ROBUST`＝20ms |
| `sampleRate` | 16000 | 16000 か 48000 |
| `fallback` | `PHONE_MICROPHONE` | イヤホンが使えないとき内蔵マイクを使う。`NONE` なら失敗にする |
| `retryEarbudMs` | 15000 | 内蔵マイク中に、イヤホンを探し直す間隔。0で探さない |
| `retryUnsupportedMs` | 60000 | 「非対応」と見えた機器に聞き直す間隔。0で聞き直さない |
| `autoReconnect` | true | 切れたら自動でつなぎ直す |
| `reconnectTimeoutMs` / `connectTimeoutMs` | 8000 / 8000 | これを過ぎたらフォールバックへ（`connectTimeoutMs` は1000以上） |
| `bridgeWhileReconnecting` | false | 接続が切れたとき、つなぎ直しの間もスマホのマイクで続ける（0.4.0）。false では、つなぎ直しの間は無音（`RECONNECTING`） |
| `approvalTimeoutMs` | 30000 | 機器がその場にいる（オーディオ接続中）のに接続が通らないとき、機器側の承認待ちとみなして待つ長さ。`connectTimeoutMs` 以上。機器がいなければ `connectTimeoutMs` でフォールバックする（0.3.0） |
| `maxBufferMs` | 60 | ジッターバッファの上限（20〜500）。超える停止は補間・無音にして、遅延を増やさない |
| `coverage` | 0.99 | バッファが間に合わせるパケットの割合（0.90〜0.999） |

渡した `MicOptions` はSDKが写しを取ります。渡した後に書き換えても反映されません。範囲外の値は `openMicrophone` が `IllegalArgumentException`（項目名つき）で知らせます。

Kotlin で `MicOptions().apply { … }` と書くとき、ブロックの中の名前は `MicOptions` の項目を指します。アプリ側の同じ名前の変数を使うつもりで `connectTimeoutMs` と書くと、項目どうしの代入になります（Showcase が 2026-12-01 にこれで、待ち時間0を渡して落ちた）。アプリ側の値は `this@MyClass.connectTimeoutMs` のように書くか、`apply` を使わずに代入してください。

### 4.3 `OvertoothMic`

| メソッド | 内容 |
|---|---|
| `start()` / `stop()`（`close()`） | 1回ずつ。止めたら作り直す。`stop()` はどのスレッドからでも、リスナーの中からでも、何度でも安全 |
| `addListener(listener)` / `addListener(executor, listener)` / `removeListener` | 状態の通知。executor を渡すとその上で呼ばれる |
| `addAudioListener` / `removeAudioListener` | PCMの受け取り（コールバック、音声スレッド） |
| `openStream(bufferMs)` | PCMを読み出す形（`MicStream.read(buf, off, len, timeoutMs)`、`close()`）。読み手が遅いと古い音から捨てる（`droppedSamples()`） |
| `addOutput(AudioTrackSink)` / `removeOutput` | マイクの音をそのまま出力機器で鳴らす（モニター）。SDKが出力の待ち行列を短く保つ |
| `state()` / `source()` / `lastError()` / `device()` | いまの状態 |
| `quality()` | 通信品質（4.5） |

| `MicState` | 意味 |
|---|---|
| `CONNECTING` | イヤホンへ接続中。まだ音は来ない |
| `ACTIVE` | 音が来ている。出どころは `MicSource`（`EARBUD` / `PHONE`） |
| `RECONNECTING` | 回線が切れ、つなぎ直し中。間に合わなければフォールバックへ |
| `STOPPED` | `stop()` した（終わり） |
| `FAILED` | どのマイクも使えなかった（終わり）。理由が付く |

### 4.4 PCM

- モノラル・16bit・`MicOptions.sampleRate`。1ブロックは約1フレーム（5〜20ms）
- **ブロックの長さは1〜2サンプル変わります**（イヤホンの時計に合わせて、フレームごとにわずかに伸縮するため）。固定長を前提にしない
- `MicAudioInfo.kind()`：`ORIGINAL`（イヤホンが送った音）、`CONCEALED`（間に合わず補間）、`RECOVERED`（冗長データから復元。既定では使わない）、`SILENCE`（60ms超何も無い）、`INSERTED`（遅延の調整で足した音）
- `MicAudioInfo.ageMs()`：取り込みから渡すまでの見積もり（開始約1秒後から。内蔵マイクでは `NaN`）
- `MicAudioInfo` は使い回されます。保持したい値は取り出しておく

### 4.5 通信品質（`MicQuality`）

`mic.quality()` は軽い呼び出しで、変更できないスナップショットを返します。**すべて、このスマホの中で測った値**です。

| メソッド | 意味 |
|---|---|
| `isMeasured()` | イヤホンの回線で音が流れていて、値が出ているとき `true`。`false` のときほかの値は意味を持たない |
| `level()` / `score()` | `GOOD`（80以上）/ `FAIR`（55以上）/ `POOR`、0〜100。補間1%で−6、無音1%で−30、遅延60ms超は2msごとに−1 |
| `delayMs()` / `delayP95Ms()` | 取り込みからアプリに渡すまで（中央値 / 95%点）。出力機器の遅れは含まない |
| `bufferMs()` | ジッターバッファの保持 |
| `originalShare()` / `concealedShare()` / `silentShare()` | 直近約5秒の割合（0〜1） |
| `roundTripMs()` / `bitrateKbps()` / `clockCorrectionPpm()` | 往復時間、受信ビットレート、時計の補正量 |
| `frameMs()` / `lowDelay()` | 使っている設定 |
| `reconnects()` / `streamSeconds()` / `total…()` | つなぎ直した回数、経過、通算 |

### 4.6 エラー（`OvertoothError`）

| 値 | 意味 | やり直せるか | アプリがすること |
|---|---|---|---|
| `BLUETOOTH_UNAVAILABLE` | Bluetoothがオフ | ○ | オンにするよう促す（SDKは探し続ける） |
| `PERMISSION_MISSING` | 許可が無い | ○ | 許可を求める |
| `DEVICE_NOT_PAIRED` | ペアリングされていない | ○ | 設定画面へ案内 |
| `SERVICE_NOT_FOUND` | Overtoothに対応していない機器 | × | 何もしなくてよい（フォールバックで続く。60秒ごとに聞き直す） |
| `CONNECT_FAILED` | 届かない・電源が入っていない | ○ | 何もしなくてよい（探し直す） |
| `LINK_LOST` | 途中で切れて戻らなかった | ○ | 同上 |
| `PROTOCOL_ERROR` / `NO_COMMON_CODEC` | イヤホン側と形式が合わない | × | イヤホン側の版を確認 |
| `DECODER_FAILED` | 復号を始められない（非対応のCPUなど） | × | — |
| `FALLBACK_FAILED` | 内蔵マイクも使えない | × | — |
| `INTERNAL` | 想定外 | × | 報告 |

フォールバックが有効なら、アプリは `ACTIVE + PHONE` と理由を受け取るだけで、通話は続きます。

## 5. ライフサイクルとスレッド

- `OvertoothMic` は Bluetooth のチャネルとスレッドを持ちます。**使い終わったら必ず `stop()`**（通話終了、`ViewModel.onCleared()`、`onDestroy()`）
- 画面を閉じても続けるなら、種別 `microphone` のフォアグラウンドサービスの中で `start()` する。SDKはサービスを持ちません
- Bluetoothのオン・オフ、圏外、復帰はSDKの中で処理します
- 画面回転では作り直さない（`ViewModel` などに持たせる）
- 状態の通知は順番どおり。PCMは音声スレッドで届くので、UIに触らない・待たない。アプリのリスナーが例外を投げても、SDKは止まりません
- どのメソッドも、どのスレッドから同時に呼んでかまいません（PC上のテスト：6スレッドから操作しながら回線が4回切れる、5スレッドから同時に `stop()`、マイク制御を4スレッドから操作しながらフォールバックと復帰）
- 確かめてあること：開始・停止を繰り返しても、SDKのスレッド・復号器・接続が残らない（PC上のテストで25回。Androidのエミュレーター上で、内蔵マイクの経路を30回）。イヤホンの経路のAndroid上での繰り返しの確認はまだ

### 5.1 接続のたびに承認を求める機器

Raspberry Pi などは、接続のたびに機器側で人の承認（yes）を求めます。0.3.0 では、機器がオーディオでつながっているのに接続が `connectTimeoutMs` を過ぎても通らないとき、承認待ちとみなして `approvalTimeoutMs`（既定30秒）まで待ちます。その間の状態は `CONNECTING` のままです。アプリは、`CONNECTING` が数秒以上続いたら「機器の側で接続を承認してください」と案内すると親切です（Showcase は8秒で案内を出します）。

### 5.2 状態の意味（0.3.2 から）

- `ACTIVE` は「音が来ている」。イヤホンでもスマホのマイクでも、最初の音が届いてから知らせる（0.3.1 まで、スマホのマイクだけは録音を始めた直後に知らせていた）
- スマホのマイクは、Android が録音を一時的に断ったとき（起動の直後など）最長2秒作り直し、録音が始まらない・1.5秒以内に音が来ない・途中で読めなくなったときは `FAILED`（`FALLBACK_FAILED`）。理由はログ（タグ `Overtooth`）に出る。アプリには理由の種類だけが届く
- 開始の途中で `stop()` しても、開始が終わるのを待たない。そのときの終わりは `STOPPED`（`FAILED` ではない）。ただし Android の録音の作成・解放そのものは中断できず、音声サービスが忙しいとき（エミュレーターの起動直後で最大約2秒）はその分 `stop()` が戻るのが遅れる。メインスレッドの応答が大事な場面では、`stop()` を別のスレッドで呼んでもよい（どのスレッドから呼んでも安全）
- 接続が切れたとき、既定では `RECONNECTING`（無音）のあと `reconnectTimeoutMs` を過ぎてからスマホのマイクに切り替わる。`bridgeWhileReconnecting = true` なら、すぐスマホのマイクで続け、イヤホンが戻れば戻す（通話向き。Showcase は通話でこれを使う）

### 5.3 どのビルドか

SDK は起動時に1回、ログ（タグ `Overtooth`）に `Overtooth SDK <版>+<コミット>[.dirty].<ビルド>, protocol 0` を出す。不具合の報告にはこの1行を添えてください。

### 5.4 開始・停止の耐久試験（エミュレーター）

`tools/run_lifecycle_check.py --serial emulator-<ポート> --start-emulator <AVD>`：開始・停止の繰り返し、短い間隔の操作、開始の途中の停止、失敗からの復旧、許可なし、資源の残り（スレッド、ファイル記述子、ヒープ、録音）を、先に決めた合格基準で試す。エミュレーター専用（スマホの serial は受け付けない）。

## 6. 非対応の機器・従来方式

- **非対応のヘッドセット**：`ACTIVE + PHONE`（理由 `SERVICE_NOT_FOUND`）になり、内蔵マイクで続きます。音楽はそのヘッドセットでステレオのまま鳴ります
- **ヘッドセットなし**：`openMicrophone(null)` で内蔵マイクだけを使えます（アプリのコードは1通りで済みます）
- **従来方式との比較**：`LegacyHeadsetMic` が、通話用の回線（HFP）でヘッドセットのマイクを取ります。動作中は音楽が通話品質に落ちます。**比べて聴かせるための道具で、Overtoothの動作には使いません**

## 7. 版と互換性

`VERSIONING.md` と `../CHANGELOG.md`。要点：公開APIは `dev.overtooth.sdk`（と `OvertoothError`・`OvertoothException`）。`dev.overtooth.core` はエンジンで、互換性の約束の外です。1.0 より前は、マイナー版で公開APIが変わることがあります。

## 8. 既定値の根拠と、まだ分かっていないこと

| 既定 | 根拠 |
|---|---|
| 10msフレーム | 測定アプリの実測（2026-11-30、音楽なし）で、5msより挿入・削除が少なかった |
| FECを選ばない | 同実測：再送つきの回線では、冗長データが間に合わない |
| 保持の上限60ms | 同実測：上限なしだと、回線の停止のあと遅延が100ms超のまま数十秒残った |

- 上の実測は**測定アプリのエンジン**の値です。SDKを通した実機の値は、Showcase で見たマイクの遅延（約61ms、PCのイヤホン役、2026-12-01）と、Raspberry Pi 相手の 35〜46ms の2つだけで、判定用の測定ではありません
- 判定用の測定（10分×8本）、1時間の連続、消費電力は未実施です
- 確認した機種は1台（Xiaomi XIG05、Android 16）で、相手はPCのイヤホン役と Raspberry Pi 4 試作機です。Overtooth対応の市販イヤホンは、この時点で存在しません
- 時計のずれ：2026-12-01 のスマホ側の到着記録のうち、Raspberry Pi（USBマイク C270）が相手とみられる5本で、音声の時計の差は約 +140〜+155ppm（記録に相手の名前は無く、3本は時刻と受信数で Pi と対応、2本は未確認）。速度補正で追える範囲（持続するずれは ±0.2%＝2000ppm まで。それを超えると1フレーム単位の挿入・削除で遅延を保つ）に収まります
