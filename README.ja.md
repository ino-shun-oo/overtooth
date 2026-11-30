# Overtooth

*Beyond the limits of Bluetooth.*

[English](README.md)

Overtooth は、Bluetooth Audio の技術的制約を調べ、新しいワイヤレスオーディオの構成を探るオープンリサーチプロジェクトです。最初の問いは、Bluetooth Classic のイヤホンで、同じ機器のマイクを通話回線で使いながら A2DP のステレオ再生を途切れずに続けられるか、です。

## Overtooth Duplexホストの進捗（2026年11月30日）

| 状態 | 内容 |
| --- | --- |
| 実装済み | Androidの計測アプリにRFCOMMでのOpus受信、適応バッファ、クロック補正、欠落補間を実装しました。Windows向け試作ホストとTCP試験用の相手役もあります。 |
| 実機で確認済み | Phase 3ではPCをイヤホン役にした無線試験で、AACのA2DP受信とマイク用チャネルの同時通信を確認しました。Phase 4の新しいプレーヤーは、音楽を止めてPC相手に実測しました。入力には合成音源または録音済みの音声を使用しました。 |
| ソフトウェアで確認済み | Windows向けホストはTCPで動作を確認しました。共通仕様の10・20・40 ms Opusは組み込み側との相互運用試験に合格しました。 |
| 未確認 | Piの再生復旧と左右分離、Piの実マイク、新しいプレーヤーでの音楽併用、1時間の実機試験は未確認です。 |

[ホストの実装と結果](research/duplex-arch/README.md) · [引き継ぎ](HANDOFF.md) · [変更履歴](CHANGELOG.md)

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
