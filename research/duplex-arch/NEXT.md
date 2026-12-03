

**最新（2026-12-03）**：
- `results/2026-12-03-software.md`：この日の記録（SDK 0.4.1〜0.4.6、無音の判定時間の比較、意図しない切り替えの設計、speexdsp の試作）
- SDK 0.4.6：`OpusCodec` の範囲の確かめ（0.4.1）、`ACTIVE` は最初の音の後（0.4.2、イヤホンの経路は 0.4.4）、設定値の NaN・桁あふれの拒否（0.4.3）、切り替え直後の切断の古い `ACTIVE`・切り替え後のスマホの塊（0.4.5）、遅れたイヤホンの塊で橋渡しの音が止まる QA-006（0.4.6）。エミュレーターの `LifecycleCheck earbud`（偽のイヤホン、本物の Opus）でイヤホンの経路も Android の上で確かめられる

## SOFTWARE の次の作業

1. CI（`dev/software`）の結果を確かめる。0.4.2 の版は CI で `MicControllerTest.soundComesBeforeActiveUnderLoad` が失敗（イヤホンの経路の順序。0.4.4 で修正）
3. エコーキャンセル：時計のずれの補正で speexdsp のエコーの低下が戻るかの模擬（`nsbench/run.py` に補正つきの場面を足す）。CPU の時間は PC に別の負荷がないときに測り直す
5. ノイズ抑制：QA の聴感試験の後、SDK に入れるか（自作の Wiener か speexdsp か）を決める。RNNoise・WebRTC は未比較
6. CI：エミュレーターでの `LifecycleCheck` を GitHub Actions に足す

## 0. 次回の最初にやること

**スマホ・Bluetooth・PCのイヤホン役は、Owner の明示の許可まで使わない**（2026-12-02 の指示。組み込み側がスマホで実機検証を行う）。許可が出たら：

1. Showcase は 2026-12-02 夜に更新済み（Owner の許可、起動確認のみ。phase8 7.1）。ただし**その版のネイティブライブラリは 0.3.1 の前のもの**。0.3.1（記号を外して小さくしたライブラリ）は x86_64 をエミュレーターで動かしただけで、arm64 は未確認。最初に入れ直して、イヤホンのマイク（Opus の復号）が動くことを確かめる（`install -r` でデータを残す）
2. `DEVICE_TEST_PLAN.md` 7章を上から（Showcase × Pi：検出 → 接続 → 実際のマイク → SBC同時 → 端末間通話 → 音量 → フォールバック → 比較 → 10分 → 1時間）
3. PC のイヤホン役での判定用測定（1章、`--showcase-music`）。終わると `verdict_report.py` が自動で報告（P50/P95/P99/最大、欠落・無音、停止の発生時刻と分類、SBC と AAC の比較、試験条件）を `results/` に書く

許可が無い間に進められること：
- 通信品質：11-30 と 12-01 の停止の差の原因（phase9 2.1）は、PC の時刻記録つきの判定用測定でしか切り分けられない。測定の自動集計は準備済み
- ノイズ抑制：外部ライブラリ（speexdsp・WebRTC NS など）を試すには Owner の承認が要る（phase9 2.7）
- Issue #5 は実機の Pi で確かめてから閉じる。#7 は完了（CI は Linux でネイティブライブラリ・AAR・公開API・Javadoc・lint・Showcase のテスト・最小サンプルのリリースビルドまで）

**禁止・保留**：Pi の AAC 試験を合格扱いにしない（左右分離の問題が解決するまで）。Pi・組み込み担当 のファームウェアや設定は無断で変えない。Pi の操作は Owner にコマンドを示して行ってもらう。

## 1. 方針（Project Owner の指示）

- **Overtooth Built-in を正式な方針とする**：アプリ自身がOvertoothを組み込む。既存アプリへの仮想マイク提供は開発対象外（2026-12-01）
- 優先順位：(1) Overtooth Built-in SDK、(2) Overtooth Showcase、(3) 通信品質の改善
- **実機検証は再び保留**（2026-12-02）：スマホへのADB・APKのインストール・Bluetooth接続の変更・スマホでの測定・PCのイヤホン役の起動は、Owner の明示の許可まで禁止

## 2. いまの環境の状態

| もの | 状態 |
|---|---|
| PCのBluetoothアダプター（0BDA:C820） | 実験用ドライバ（WinUSB）のまま |
| スマホ（Redmi Note 13 Pro 5G、XIG05と同型） | 測定アプリは `engine=3` 入りの最新版（組み込み担当 の診断版を上書き。上書き前の端末内の結果228件は `private/duplex/phone_backup_before_engine3/`、元のAPKは `overtooth-phase4-build/`）。Showcase（デバッグ版）と最小サンプルを導入済み、権限は許可済み。**この端末は `pm grant` と `input tap` を拒否する**ので、Showcase はデバッグ版の `am start` 追加情報で操作する。Pi はペアリング済みで、終了時点で接続中のまま |
| 実験用プロセス | すべて停止済み |

## 3. どこに何があるか

| 場所 | 中身 |
|---|---|
| `../overtooth-android/` | **SDK と Showcase**（Gradle）。入口は `README.md`、導入は `docs/SDK_GUIDE.md`、実機での確認項目は `docs/DEVICE_CHECKLIST.md` |
| `android/` | 測定アプリ（従来どおり `build.py` でビルド）。`engine=2`＝測定アプリのエンジン、`engine=3`＝SDKのエンジン |
| `android/run_verdict.py` | 判定用測定の自動実行（手順は `results/2026-12-01-phase5.md` 1章で固定済み） |
| `replay_traces.py`、`stall_census.py` | 既存の到着記録の再生し直しと、停止の集計 |
| `PROTOCOL.md` | 通信の取り決め（草案1。今回、形式の変更なし） |

## 4. 保留が解けたらやること

`DEVICE_TEST_PLAN.md` に、順番・コマンド・所要時間・人の操作をまとめた（未実行）。要点だけ：

1. 測定アプリを入れ直す（スマホの版は古い）
2. `python android/run_verdict.py aac` → `sbc` → `long`（音楽の再生が要る。合計約3時間）
3. `attribute_stalls.py` で停止の切り分け
4. 電力（USBを抜く操作あり）
5. `sample-minimal` → Showcase の順に入れて `../overtooth-android/docs/DEVICE_CHECKLIST.md`
6. Raspberry Pi 統合（`run_verdict.py --peer pi --name …`）
7. 聴感評価

## 5. 未解決・未確認

| 項目 | 状態 |
|---|---|
| SDKの実機での遅延・安定性・負荷 | 未測定。これまでの77ms・88msは測定アプリのエンジンの値 |
| Showcaseの画面・操作 | v2に作り直し、エミュレーターで表示・操作・PC上の相手役との通話を確認（`results/2026-12-01-phase6.md` 2〜3章、`../overtooth-android/docs/screens/v2-*.png`）。**動き・実機での見え方・Bluetoothを使う状態の画面・第三者の評価は未確認。「製品品質」とはまだ言えない** |
| スマホが機器のサービス一覧（UUID）にOvertoothを覚えているか | 未確認。SDKの「対応／非対応」の表示と、非対応と判断するまでの挙動に関わる |
| 80〜255msの停止の原因 | 未特定。既存の記録では切り分け不可能（記録機能を追加済み） |
| 5msモード | 模擬では挿入・削除が大きく減った。実機では未確認。無音の割合は規則では減らない |
| 無音0.01%未満・P99 120ms以下 | 停止が起きる回線では両立しない見込み（模擬で無音0.04〜0.19%）。判定は実機測定で |
| 10msフレームの中央値 約88ms（目標80ms） | 届いていない（2026-11-30、音楽なし） |
| 2台通話 | PC内のリンクどうし、エミュレーター ↔ PC上の相手役（本物のOpus）で確認。スマホどうしは未確認。自動のかけ直しは無い |
| SDKのイヤホン経路のAndroid上での動作 | 未確認（エミュレーターでは内蔵マイクの経路だけ） |
| エミュレーターの使い方 | Project Owner の了承（2026-12-01夜、「使ってよい」）：画面の確認、アプリの自動検査、PC上の相手役との通話に使ってよい。それ以外の新しい使い方は先に確認する。起動は `emulator -avd <名前> -read-only -no-snapshot -no-audio -no-window -port 5580`、ADBは必ず `-s emulator-5580`。Git Bash では `MSYS_NO_PATHCONV=1` を付ける（`/sdcard/…` が化ける）。**スマホを指定したADBは禁止のまま** |
| バッファ設定の候補 | 模擬では「上限40ms」が10msでP99を約4ms下げる。5msを安定させる設定は見つかっていない（`results/2026-12-01-phase5.md` 6.4）。採用は実機の予備測定の後 |
| 従来方式（HFP）への実際の切り替え | 未確認。HFPを持つヘッドセットが要る |
| 速さの補正の揺れ・補間の聞こえ方 | 未評価 |
| `win_host.py`（Windowsの仮想マイク向け） | 開発対象外になった。消してはいない |
| `airtime.py` の前提（69パケット/秒。実機は43） | 未修正 |
