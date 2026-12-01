# SDKの版管理と配布

## 版の付け方

`MAJOR.MINOR.PATCH`（セマンティック バージョニング）。書く場所は `gradle.properties` の `overtoothSdkVersion` の1か所だけで、`Overtooth.VERSION`、Maven の座標、AARの名前がそこから決まります。

| 変更 | 上げる桁 |
|---|---|
| 公開APIから何かを消す・形を変える（アプリのビルドや動作が変わる） | MAJOR（1.0 より前は MINOR） |
| 公開APIに足す、既定の動作を変える | MINOR |
| 公開APIも既定も変えない修正 | PATCH |

1.0 にするのは、実機（Overtooth対応のイヤホン、または試作機）での測定と確認が済んでからです。それまでの 0.x は、マイナー版で公開APIが変わることがあります。

## 何が公開APIか

| 範囲 | 扱い |
|---|---|
| `dev.overtooth.sdk` のpublicな型（`internal` を除く） | **公開API**。互換性を保つ対象 |
| `dev.overtooth.core.OvertoothError`、`OvertoothException` | 公開API（上の型の引数・例外に出るため） |
| それ以外の `dev.overtooth.core` | エンジン。Javaからは見えるが、互換性の約束の外。アプリからは使わない |
| `dev.overtooth.sdk.internal` | 内部 |

公開APIの現在の姿は `api/overtooth-sdk.api`（ビルドしたAARから `javap` で出したもの）としてGitに入っています。

```
./gradlew --offline :sdk:assembleRelease
python tools/api_check.py            # 変わっていれば差分を出して失敗する
python tools/api_check.py --update   # 版を上げ、CHANGELOG を書いたうえで、新しい姿を受け入れる
```

## 通信の版

SDKの版とは別に、通信の版（HELLOの `v`、いまは 0。`Overtooth.PROTOCOL_VERSION`）があります。取り決めは `../../duplex-arch/PROTOCOL.md`。
SDKは `v` が合わない相手とは接続をやめます（`PROTOCOL_ERROR`）。通信の版が上がるときは、SDKのMINOR以上を上げ、古い版の相手とどう振る舞うかを CHANGELOG に書きます。

## 配布

```
python tools/build_native.py                 # libovertooth.so（libopus を静的リンク）
./gradlew --offline :sdk:publish             # dist/maven/dev/overtooth/overtooth-sdk/<版>/
```

`dist/maven/` は Maven 形式のただのフォルダです（AAR、ソースのjar、POM、Gradleのモジュール情報、それぞれのチェックサム）。
そのまま渡す、社内のサーバーに置く、プロジェクトから `maven { url = … }` で指す、のどれでも使えます。Gitには入れていません（ビルドの生成物）。

リリースの手順：

1. `gradle.properties` の版を上げ、`CHANGELOG.md` に書く
2. `./gradlew --offline :sdk-core:test`、`:sdk:assembleRelease`、`:sdk:lintDebug`
3. `python tools/api_check.py`（公開APIが変わっていれば、版の上げ方が合っているかを見て `--update`）
4. `./gradlew --offline :sdk:publish`、続けて `:sample-minimal:assembleDebug`（配布物だけでアプリがビルドできることの確認）
5. Gitにタグ `sdk-<版>` を付ける

公開の場（Maven Central など）への配布は行っていません。行うかどうか、名前（`dev.overtooth`）の扱い、ライセンス表記は、リポジトリの管理側の判断です。同梱している libopus は BSD 3条項で、配布物には著作権表示が要ります。
