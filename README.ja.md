<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/brand/banner-dark.png">
    <img alt="Overtooth — 1本のBluetooth Classic接続で、ステレオの音楽とマイクの声を同時に" src="docs/assets/brand/banner-light.png" width="100%">
  </picture>
</p>

<p align="center">
  <a href="https://github.com/ino-shun-oo/overtooth/actions/workflows/checks.yml"><img alt="Checks" src="https://github.com/ino-shun-oo/overtooth/actions/workflows/checks.yml/badge.svg?branch=main"></a>
  <a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-0B9E86"></a>
  <img alt="Stage: archived" src="https://img.shields.io/badge/stage-archived-8A8F98">
</p>

<p align="center"><a href="README.md">English</a> · <a href="docs/getting-started.md">Getting started</a> · <a href="docs/README.md">ドキュメント</a> · <a href="ROADMAP.md">ロードマップ</a></p>

Overtoothは、Bluetooth Classicのオーディオを対象にしたオープンな研究プロジェクトです。**イヤホンのマイクを使っている間も、音楽をステレオのまま聴き続けられるか**を問い、そのための通信方式、Android SDK、リファレンス機を作って確かめています。

> [!IMPORTANT]
> Overtoothは研究段階のソフトウェアで、一般向けの製品ではありません。Overtoothに対応した市販イヤホンは、いまはありません。下の結果は、すべて測った条件とあわせて書いています。

> [!NOTE]
> **2026年12月7日にアーカイブしました。** Overtoothの開発は終わりました。研究の記録として、このリポジトリは読めるまま残します。
>
> **どこまで進んだか。** Overtooth Duplexの方式は、リファレンス機で動きました。Raspberry Pi 4と、イヤホン役のPCが、A2DPのステレオを流したまま、マイクの音をOpusにしてRFCOMMで返しました（[現状](#現状2026年12月1日)）。この方式は、イヤホンの側がOvertoothに対応している必要があり、対応した市販イヤホンはありません。
>
> 手を加えていない市販イヤホンでは、Bluetooth Classicの標準のプロファイルで使えるのは、マイクのないA2DPのステレオか、モノラルの通話音声になるHFPのどちらかです。試したスマホとイヤホンの組み合わせでは、スマホの側だけで両方を同時に使う方法は見つかりませんでした。両方を運べるLE Audioは、その組み合わせでは使えませんでした。
>
> [ロードマップ](ROADMAP.md)に残った項目と、開いたままのIssueは、終わっていません。コード、記録、SDKは、Apache License 2.0のまま使えます。

## 解決したい問題

いまのBluetoothイヤホンでマイクを開くと、多くの場合、音声はハンズフリー（HFP）に切り替わります。音楽はA2DPのステレオから、モノラルで帯域の狭い通話用の音になります。市販イヤホンでの最初の実験では、eSCO（通話用の回線）を開いている間もA2DPのデータは届き続けていましたが、eSCOを閉じるまで音楽は聞こえませんでした。（[記録](research/a2dp-mic/results/2026-11-29-policy-free-host.md)）

## Overtoothの方式

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/brand/approach-dark.png">
  <img alt="従来のBluetoothは、マイクを開くとHFPのモノラルの通話用の音に切り替わる。Overtooth Duplexは、A2DPのステレオを保ったまま、マイクの声を同じ接続のRFCOMMでOpusとして返す。" src="docs/assets/brand/approach-light.png" width="100%">
</picture>

| | 従来のヘッドセット | Overtooth |
| --- | --- | --- |
| マイク使用中の音楽 | HFPの通話用の音に切り替わる（モノラル、8または16 kHz） | A2DP（SBCまたはAAC）のステレオのまま |
| マイクの経路 | SCO/eSCOの同期リンク | 同じACLリンク上のRFCOMMでOpusを送る。SCO/eSCOは使わない |
| マイクを読む側 | OSの通話の仕組み | Overtooth SDKを組み込んだアプリ |

- **Overtooth Duplex** は通信方式です。HELLO・START・PING・STOPの制御と、通し番号と収音時刻の付いた10・20・40 msのOpusフレームで構成します。[プロトコル](docs/protocol.md)
- **Overtooth Built-in** は組み込みの方針です。アプリがSDKを組み込み、イヤホンのマイクを直接使います。既存アプリへの仮想マイクの提供は対象外です。[アーキテクチャ](docs/architecture.md)

## 構成要素

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/assets/brand/components-dark.png">
  <img alt="3つの構成要素。Android SDK（Built-in）、リファレンスアプリのShowcase、イヤホン役のRaspberry Pi 4。それぞれの検証状況つき。" src="docs/assets/brand/components-light.png" width="100%">
</picture>

| 構成要素 | 内容 | 場所 |
| --- | --- | --- |
| Android SDK 0.2.0 | Android 8以降向けのOvertooth Built-in SDK。接続、再生エンジン、スマホのマイクへのフォールバック。開発版で、パッケージレジストリには公開していない | [research/overtooth-android](research/overtooth-android/) · [ガイド](docs/android-sdk.md) |
| Showcase | SDKを使ったリファレンスアプリ。ステレオのデモ曲、エコー通話、Wi-Fi通話、通信品質の表示。日本語と英語、ライトとダーク | [research/overtooth-android/showcase](research/overtooth-android/showcase/) · [ガイド](docs/showcase.md) |
| Raspberry Pi 4 リファレンス | イヤホン役の試作機。BlueZとPipeWireでA2DPを受けて有線スピーカーで鳴らし、USBマイクの声をOvertooth Duplexで返す | [research/earbud-audio/linux](research/earbud-audio/linux/) · [セットアップ](docs/raspberry-pi.md) |
| 組み込み向けのコアとファームウェア | 移植できるCの音声処理、Duplexのエンドポイント、ESP32-LyraT用ファームウェア（ビルド済み、基板では未実行） | [research/earbud-audio](research/earbud-audio/) |
| ホスト側の研究ツール | PCのイヤホン役、計測アプリ、シミュレーションと分析 | [research/duplex-arch](research/duplex-arch/) |

## 現状（2026年12月1日）

| | 結果 | 根拠 |
| --- | --- | --- |
| **実機で確認** | Raspberry Pi 4でSBCのステレオを有線スピーカーに流しながら、USBマイクの声をAndroidへ返した（P4.4）。60秒の試行で10 msのOpusを5,705フレーム、欠番なしで受信。HCIを観測した別の2回（75秒と90秒）では、SCO/eSCOのコマンド、イベント、データは0件 | [Pi Phase 4](research/earbud-audio/linux/PHASE4.md) |
| **実機で確認** | Android 16のスマホでShowcaseがSDK経由でPCのイヤホン役とPiにつながり、機器の検出、音楽とマイクの同時利用、スマホのマイクへの切り替えと復帰、Wi-Fi通話が動いた。各1回。ステレオは耳で確認 | [Phase 7](research/duplex-arch/results/2026-12-01-phase7.md) |
| **実機で確認** | イヤホン役のPCがAndroidからAACまたはSBCのステレオを受けながら、RFCOMMでOpusを返した。AACでの30分の試行で179,980フレームを受信し、欠番と切断は0 | [Phase 3](research/duplex-arch/results/2026-11-30-phase3.md) |
| **ソフトウェアで確認** | JVMで動く自動テスト62件（SDKのコア49件、Showcase 13件）、プロトコルと音声処理のPythonとCの検査、エミュレーターとPC上の相手役との通話 | [Phase 6](research/duplex-arch/results/2026-12-01-phase6.md) · [ベンチマーク](docs/benchmarks.md) |
| **未解決・未検証** | PiのAAC-LCは接続できるが、左右が分かれて聞こえない（P4.5は保留）。長時間の動作、消費電力、音楽を流しながらの遅延、スマホどうしの通話、実際のイヤホンでのファームウェアは未検証 | [既知の問題](docs/known-issues.md) |

対応状況の一覧は [Compatibility](docs/compatibility.md) にあります。記録に書かれていない限り、各結果は1回の試行です。

## クイックスタート

ハードウェアなしの検査（Python 3.13）：

```sh
python -m pip install -r requirements/selftest.txt
python research/a2dp-mic/tools/dual_link.py --selftest
python research/duplex-arch/overtooth_duplex.py
```

SDKのコアのテスト（JDK 17とAndroid SDK）：

```sh
cd research/overtooth-android
./gradlew :sdk-core:test
```

SDKのAARとShowcaseのAPKを作るには、Android向けにビルドしたlibopusも必要です。[Getting started](docs/getting-started.md) を見てください。実機での実験には、Bluetoothアダプター、Androidスマホ、Piの場合は [Raspberry Pi](docs/raspberry-pi.md) の環境が必要です。

## ドキュメント

| 目的 | ページ |
| --- | --- |
| はじめに | [Getting started](docs/getting-started.md) · [Troubleshooting](docs/troubleshooting.md) |
| 仕組み | [Architecture](docs/architecture.md) · [Protocol](docs/protocol.md) |
| 使う・作る | [Android SDK](docs/android-sdk.md) · [Showcase](docs/showcase.md) · [Raspberry Pi](docs/raspberry-pi.md) |
| 結果 | [Benchmarks](docs/benchmarks.md) · [Compatibility](docs/compatibility.md) · [Known issues](docs/known-issues.md) · [Research logs](docs/research-logs.md) |
| プロジェクト | [Roadmap](ROADMAP.md) · [Releases](docs/releases.md) · [Changelog](CHANGELOG.md) · [Handoff](HANDOFF.md) |

日々の研究記録（日本語）は `research/` の下にあり、一覧は [Research logs](docs/research-logs.md) です。開発記はQiitaにあります：[#1 A2DPとeSCO](https://qiita.com/ino_shun/items/3937aab26d955e3a484b) · [#2 RFCOMMでマイク音声を返す](https://qiita.com/ino_shun/items/2689b63ce5180ef42af4)

## 参加とセキュリティ

Issue、追試の報告、プルリクエストを歓迎します。先に [CONTRIBUTING.md](CONTRIBUTING.md) を読んでください。脆弱性や情報の露出は、[SECURITY.md](SECURITY.md) の方法で非公開で報告してください。Bluetoothアドレス、鍵、録音、生ログは公開のIssueに載せないでください。

## ライセンス

Overtoothのコードと文書は [Apache License 2.0](LICENSE) です。同梱する第三者の素材は、それぞれのライセンスに従います（LINE Seed JPフォントはSIL OFL 1.1）。[依存関係とライセンス](docs/DEPENDENCIES.md) を見てください。
