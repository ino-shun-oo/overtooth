# overtooth-android：Overtooth Built-in SDK と Showcase

Overtooth Built-in は、**アプリ自身が Overtooth を組み込む**方式です。既存アプリへ仮想マイクを差し込む方式は採りません（2026-12-01 方針）。

Overtooth対応イヤホンは、マイクの音を「通話用の回線（HFP）」ではなく、音楽の回線の横を通るデータとして送ります。
そのためマイクを使っても音楽はステレオのままです。ただしこれは、そのデータを受け取るアプリがいて初めて成り立ちます。このSDKが、アプリ側の受け口です。

| モジュール | 中身 | 状態 |
|---|---|---|
| `sdk-core/` | 通信の形式、コーデックの選択、再生エンジン、セッション（接続・再接続・品質）、マイクの制御（フォールバック）。Androidに依存しないJava | **PC上の自動テスト48件に合格**（模擬。電波は使っていない） |
| `sdk/` | Android用ライブラリ（AAR、版 0.2.0）。公開APIは `dev.overtooth.sdk`。`sdk-core` を同梱 | ビルド、lint、公開APIの差分検査。**実機で、イヤホンの経路（PCのイヤホン役、Pi）とフォールバックが動作**。遅延・安定性の判定用測定は未実施 |
| `sample-minimal/` | 最小のサンプルアプリ（Activity 1つ、約170行）。配布物（Maven形式）だけを参照する | ビルド、lint。エミュレーターで開始・停止30回の自己検査 |
| `showcase/` | SDKを使った公式デモアプリ（Kotlin / Compose） | **実機で動作確認済み**（2026-12-01深夜）：PCのイヤホン役と Raspberry Pi 4 試作機（SBC）を相手に、機器の検出・接続・音楽と通話の同時・品質表示・フォールバックと復帰・Wi-Fi通話。記録は `../duplex-arch/results/2026-12-01-phase7.md` |
| `tools/` | ネイティブライブラリのビルド、テスト用データ、デモ曲の事前生成、公開APIの検査、通話の相手役 | 実行済み |
| `api/` | 公開APIの記録（`tools/api_check.py` が比べる） | — |

導入の手順は [docs/SDK_GUIDE.md](docs/SDK_GUIDE.md)、版と配布は [docs/VERSIONING.md](docs/VERSIONING.md) と [CHANGELOG.md](CHANGELOG.md)、実機で確かめる項目は [docs/DEVICE_CHECKLIST.md](docs/DEVICE_CHECKLIST.md)。
検証の記録は `../duplex-arch/results/2026-12-01-phase5.md` と `2026-12-01-phase6.md`。

## ビルド

このPCにあるもの（Gradle 8.14、Android Gradle Plugin 8.12.3、Kotlin 2.0.21、Compose BOM 2024.10、NDK）だけでビルドできます。ネットワークは使いません。

```
python tools/build_native.py                       # libopus と libovertooth.so を3つの ABI で（下）
python tools/make_demo_assets.py                   # Showcaseのデモ曲を生成して res/raw へ（変えたときだけ。PyAVが要る）
./gradlew --offline :sdk-core:test                 # コアの自動テスト（PC上）
./gradlew --offline :sdk:assembleRelease :sdk:publish   # dist/maven/dev/overtooth/overtooth-sdk/<版>/
python tools/api_check.py                          # 公開APIが変わっていないこと
./gradlew --offline :sample-minimal:assembleDebug  # 配布物だけを参照する最小サンプル（先に :sdk:publish）
./gradlew --offline :showcase:assembleDebug        # showcase/build/outputs/apk/debug/showcase-debug.apk
./gradlew --offline :showcase:testDebugUnitTest    # Showcase の画面以外のテスト（PC上）
python tools/make_fixtures.py --endpoint <組み込み担当のエンドポイントの実行ファイル>   # テスト用データの作り直し
```

- `JAVA_HOME` は JDK 17 を指す（SDK は javac の警告をすべてエラーにしているので、新しい JDK では通らないことがある）
- `local.properties` に `sdk.dir=<Android SDKの場所>`（Gitには入れない）
- libopus（Opus 1.6.1、BSDライセンス）は `tools/build_native.py` がソースからビルドする。ソースは `OPUS_SRC`（展開したもの）か `OPUS_TARBALL`（公式の配布物。`OPUS_SHA256` で照合）で渡す。`OVERTOOTH_NDK_VERSION`・`OVERTOOTH_CMAKE_VERSION` で NDK と CMake の版を固定できる。Windows・Linux・macOS で動く（Linux は CI で確認、macOS は未確認）。**`libovertooth.so` と `libopus.a` はGitに入れていない**
- CI（公開リポジトリ）は Linux で、libopus の取得と照合 → ネイティブライブラリ → AAR と `dist/maven` → 公開APIの差分検査 → Showcase のテスト → `sample-minimal` までを行う

## 通信の互換性

- 通信の形式は `../duplex-arch/PROTOCOL.md`（草案1）。このSDKは形式を変えていない
- `sdk-core` のテストは次を確かめる（いずれもPC上）：
  - ホスト基準実装（Python、`../duplex-arch/overtooth_duplex.py`）が作ったパケット11種を、同じバイト列で読み書きできる
  - **組み込み担当のエンドポイント（C）**が HELLO・START・PING・STOP に返したバイト列を解釈でき、そのHELLOに対してこのSDKが送るSTARTが、エンドポイントが受け付けたSTARTと同じバイト列である
- 実機のイヤホン役（PC、Raspberry Pi）とこのSDKの組み合わせは**未実行**

## 測定値との関係

- 遅延などの実測値（10msで中央値 約88ms、5ms低遅延で約77ms。2026-11-30、音楽なし）は、**測定アプリ（`../duplex-arch/android/`）の再生エンジン `Player2` の値**で、このSDKの値ではない
- SDKの再生エンジン（`PlayoutEngine`）は同じ規則を移したもので、PC上の模擬では基準の規則（`otd_playout.py`）と一致する（遅延の中央値の差4ms以内など。`PlayoutEngineTest.agreesWithTheReferenceRule`）
- 次回の実機測定では、測定アプリに足した `engine=3`（SDKのエンジンで再生）を同じ条件で並べて測る。それまで、SDKの遅延は「未測定」

## 同梱物のライセンス

| もの | ライセンス | 場所 |
|---|---|---|
| LINE Seed JP（Regular / Bold / ExtraBold、無改変） | SIL Open Font License 1.1、© LY Corporation | `showcase/src/main/res/font/`、ライセンス文は `showcase/licenses/LINE-Seed-JP-OFL.txt` |
| Opus 1.6.1（libopus。リンクするだけで、Gitには無い） | BSD 3条項 | — |
| デモ曲 | このリポジトリのコードが生成したもの（他者の録音物ではない）。FLACで同梱 | 生成：`showcase/src/test/.../audio/DemoTrack.kt`、同梱：`showcase/src/main/res/raw/` |
