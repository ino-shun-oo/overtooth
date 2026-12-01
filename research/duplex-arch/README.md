# duplex-arch：同期リンクを使わない双方向音声（Overtooth Duplex）

`../a2dp-mic/` の結論は「通話用の同期リンクがある間、イヤホンは音楽を鳴らさない。ホスト側からは動かせない」だった。
ここでは発想を変えて、**同期リンクを張らずにマイクを運ぶ通信方式** を設計し、ホスト側から確かめられる範囲を確かめる。

イヤホン内部（ファームウェア）は 組み込み担当 の担当。R&D はホスト側・通信方式・コーデック・プロトコル・実機の通信実験を受け持つ。

| ファイル | 中身 | 状態 |
|---|---|---|
| `overtooth_duplex.py` | パケット形式、Opusの上りコーデック、受信側の並べ直しと補間 | 自己テストあり |
| `sim_duplex.py` | 仮想の電話役とイヤホン役で、A2DPの音楽とOTDのマイクを同時に運ぶ通し試験 | 48条件を実行済み |
| `airtime.py` | 各方式が電波の時間をどれだけ使うかの計算 | 計算のみ |
| `echo_probe.py` | 実機イヤホンとのリンクで、音楽と同時に小さなデータを往復させて測る | 実機で実行済み |
| `pc_earbud.py` | PCのBluetoothアダプタをOTD対応イヤホン役にする（A2DPシンク＋OTDのRFCOMMサーバ） | 実機で実行済み |
| `android/` | スマホ側の計測アプリ（RFCOMMでOTDを開き、届いたものを記録）。`build.py` でGradleなしにビルド | 実機で実行済み |
| `analyze_uplink.py`、`check_integrity.py` | スマホの記録の集計（欠け、遅れ、送ったものとの一致、音質） | 実行済み |
| `PROTOCOL.md` | 組み込み側と共通の通信仕様（草案1）と、相互運用試験のやり方 | 机上・無線で確認済み |
| `EXISTING_APPS.md` | 既存の通話アプリからOTDのマイクを使う方法の比較 | 調査のみ |
| `analyze_long.py`、`wifi_scan.py` | 長時間試験の集計、無線LANスキャンの要求（原因調査用） | 実行済み |
| `otd_playout.py`、`sim_playout.py` | ホストの再生規則（時計のずれの補正）を、実測した到着時刻で模擬する | 実行済み（模擬） |
| `plc_eval.py` | 欠けた枠の埋め方（無音・補間・冗長データ）の比較 | 実行済み（机上） |
| `win_host.py`、`otd_tcp_endpoint.py` | デスクトップ用ホストと、無線なしの試験用の相手 | TCPで確認。Bluetoothは未実行 |
| `FIRMWARE_REQUIREMENTS.md` | イヤホン側ファームウェアへの要件（組み込み担当向け） | 草案0 |
| `results/` | 実験記録と出力。生の実機ログは `../../private/a2dp-mic/runs/` | |

結果は `results/2026-11-29-otd-draft0.md`（模擬・計算・市販イヤホンでの往復）、`results/2026-11-30-pc-as-earbud.md`（PCをイヤホン役にした無線実験）、`results/2026-11-30-phase3.md`（AAC、遅延の削減、適応バッファ、30分試験、組み込み担当との相互運用）、`results/2026-11-30-phase4.md`（時計のずれの補正、穴の補間、デスクトップ用ホスト、新しいアプリの実機測定。音楽ありの測定と1時間試験はまだ）。

`results/2026-12-01-phase5.md`（Overtooth Built-in SDK、Showcase、既存データの分析。実機測定は保留）、`results/2026-12-01-phase6.md`（SDK 0.2.0、ShowcaseのUI/UX、通話の検証、実機試験の準備）。実機試験の手順は `DEVICE_TEST_PLAN.md`。`results/2026-12-01-phase7.md`（**実機**：SDK・Showcase、Raspberry Pi・SBC との統合と通話）。SDKとShowcaseは `../overtooth-android/`。

**次回の再開は `NEXT.md` から**（環境の状態、手順、未解決事項、2026-11-30の方針変更：Overtooth Built-in と SDK を優先）。

依存：Bumble（Apache-2.0）、PyAV（libopus、SBC）、NumPy。実機の実験は `../a2dp-mic/docs/experiments.md` の準備（WinUSB）が前提。
