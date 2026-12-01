# Overtooth

*Beyond the limits of Bluetooth.*

[English](README.md)

Overtooth は、Bluetooth Audio の技術的制約を調べ、新しいワイヤレスオーディオの構成を探るオープンリサーチプロジェクトです。最初の問いは、Bluetooth Classic のイヤホンで、同じ機器のマイクを通話回線で使いながら A2DP のステレオ再生を途切れずに続けられるか、です。

## Overtooth Duplexの進捗（2026年12月1日）

| 状態 | 内容 |
| --- | --- |
| 実装済み | PiのBlueZと専用PipeWireによるA2DP再生、独立したALSA・Opus・RFCOMMの上り経路、受信側と有線出力側の左右分離を比較する診断を実装しました。 |
| 実機で確認済み | P4.4合格。同じAndroidでSBCステレオ再生とC270の実マイク上りが同時に動作しました。音声品質の試行では10 ms Opusを5,705フレーム連続で受信し、復号音声の発話を聞き取れました。別の同時試行では左右分離を聴感で確認し、90秒のHCI計測でSCO/eSCO関連イベントは0件でした。 |
| Windows・仮想環境で確認済み | LinuxバックエンドのPythonテスト19件に合格しました。FFmpegのSBC Stereo往復で合成信号の左右分離を確認しました。 |
| Piで未検証 | AAC-LC、リソースと遅延の計測、長時間動作。HCI付き試行で起きた上り開始遅れの原因も未確認です。 |

[Phase 4の記録](research/earbud-audio/linux/PHASE4.md) · [引き継ぎと再開手順](HANDOFF.md) · [変更履歴](CHANGELOG.md)

## 研究の現状（2026年11月29日）

| 根拠 | 結果 |
| --- | --- |
| Windows 11 の基準計測 | マイクを開くと、装着者1人は左右交互の音がモノラルに聞こえたと回答しました。OS が報告した形式は終始 2ch・48 kHz でした。無線上のコーデックは未測定です。[基準計測](research/a2dp-mic/results/2026-11-29-windows-baseline.md) |
| 自前ホストでの実測 | Redmi Buds 6 Lite で eSCO 回線を開いても、Bumble ホストによる A2DP パケットの配送は続き、CVSD の条件ではマイク音声を取得できました。試した5条件で装着者は A2DP のステレオ音を聞き取れず、eSCO を閉じると再び聞こえました。mSBC の条件では回線のデータを取得し、音声への復号は未実施です。[実験結果](research/a2dp-mic/results/2026-11-29-policy-free-host.md) |
| 失敗した試行 | 初回の WinUSB 試行では HCI 命令がタイムアウトしました。その後の実験で、eSCO の周期的な開閉は音切れを生み、評価できたモノラル補完は聴感を悪化させました。旧来の SCO の1回の試行では、ツールが異常終了するまで再生が戻りませんでした。[WinUSB 記録](research/a2dp-mic/results/2026-11-29-stage0-winusb.md) · [実験結果](research/a2dp-mic/results/2026-11-29-policy-free-host.md) |
| ソース読解と未確認事項 | AOSP のソースからホスト側の切り替え経路を確認しました。対象の Android 実機での通信確認は未実施です。eSCO の結果は、試した機器でイヤホン側が出力を切り替える仮説を支持します。内部の原因、他機種の挙動、再現性は未確認です。[観測記録](research/a2dp-mic/docs/observations.md) · [実験結果](research/a2dp-mic/results/2026-11-29-policy-free-host.md) |

聴取できるステレオ再生とマイク取得の同時成立は未達です。聴感はイヤホン1台・装着者1人の回答で、各条件は原則1回です。

## 研究記録と再現

- [A2DP・マイク研究](research/a2dp-mic/README.md) に実験計画、仮説、先行資料、結果、ツールの索引があります。記述が異なる場合は日付入りの結果記録を参照してください。
- [再現手順](docs/REPRODUCIBILITY.md) に実機なしの自己診断と、実機追試の記録・制約があります。
- [研究の棚卸し](docs/RESEARCH_INVENTORY.md) で本研究と初期の探索を確認できます。

[ロードマップ](ROADMAP.md)、[コントリビューションガイド](CONTRIBUTING.md)、[セキュリティ方針](SECURITY.md)、[依存ライセンス](docs/DEPENDENCIES.md) も参照してください。Overtooth 独自のコードと文書には [Apache License 2.0](LICENSE) が適用されます。
