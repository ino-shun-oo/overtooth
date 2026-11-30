# 既存の通話アプリから Overtooth のマイクを使う方法（調査）

- 日付：2026-11-30、R&D（ホスト側）
- 状態：**調査のみ**。下の表で「実証」と書いたもの以外は、このプロジェクトでは動かしていない
- 根拠の種類：【実測】このプロジェクトで測った　【文書】公式文書・公開ソースを検索で確認した　【理解】確認していない一般的な理解

## 問題の形

いまのOTDホスト（`android/`）は、マイクの音を**自分のアプリの中で**受け取っている。
Discord、LINE、Google Meet は、OSが「マイク」として見せている入力しか使わない。
つまり必要なのは「OTDで受け取った音を、OSの録音経路に入れること」で、通信方式の問題ではなく、OSの音声の仕組みの問題になる。

## Android

| # | 方法 | 必要な権限 | 既存アプリから見えるか | 見込み |
|---|---|---|---|---|
| A1 | 普通のアプリが、他のアプリの録音に音を差し込む | なし | **見えない** | 不可と考える。他アプリの**再生音を録る**APIはある（録音権限と相手アプリの許可が必要）【文書】。**録音側へ入れる**公開APIは、検索した範囲では見つからなかった（「無い」と明記した公式文書は確認できていない）【理解】 |
| A2 | 通話アプリ側が対応する（SDKやプラグインとして、アプリ内でOTDから受け取る） | なし（各アプリの改修が要る） | そのアプリだけ | 技術的には今のアプリと同じ仕組みで可能【実測の延長】。Discord等の本体には入れられない。自作アプリやオープンソースのクライアント（WebRTCを使うもの）なら可能 |
| A3 | 音声ポリシーの差し込み（`AudioPolicy` / `AudioMix` の録音側、`REMOTE_SUBMIX`） | `MODIFY_AUDIO_ROUTING`（システム権限） | 見える | システムアプリか、adb/シェル権限の代行（Shizuku等）なら届く可能性がある【文書：権限の検査がAOSPにある。シェルから使えるという記述は個人の記事のみ】。**未検証** |
| A4 | 仮想デバイス（`VirtualDeviceManager` の `VirtualAudioDevice`、マイクへの音の注入） | `CREATE_VIRTUAL_DEVICE`（特定の役割を持つシステムアプリのみ）＋`MODIFY_AUDIO_ROUTING` | 仮想ディスプレイ上で動くアプリからだけ | 用途が違う（別画面にアプリを映す機能の一部）【文書：AOSPのソース】。一般配布は不可 |
| A5 | root化して、音声HALの入力を差し替える（Magiskモジュール等） | root | 見える | 可能と考えるが機種ごとの作業【理解】。プロジェクトの禁止事項（root化）に当たるので未着手 |
| A6 | カスタムAndroid（AOSP改造）：Bluetoothの音声HALに「OTDの入力デバイス」を足す | OSのビルド | 見える。OSからは普通のBluetoothマイクに見える | **正攻法**。A2DPの出力とOTDの入力を同時に開ける経路をOS側に作る。Androidが通話回線を開くと音楽を止める仕組み（`a2dp-mic/docs/observations.md` 3章）にも触れずに済む【理解】。対応機種が限られる |
| A7 | イヤホン側を、OSが既に「高音質＋マイク」として扱える標準規格にする（LE Audio） | なし | 見える | Overtoothとは別の解。対応するスマホとイヤホンが要る。クラシックBluetoothの既存機器を救えない |

**Androidでの結論**：root化もOS改造もしない端末で、既存の通話アプリにOTDのマイクを見せる方法は、調べた範囲では**無い**。
現実的な順は、(1) 自作・対応アプリ内で使う（A2、今日の実験がこれ）、(2) シェル権限の代行で A3 が動くか確かめる、(3) カスタムAndroidで A6 を実装する。

## Windows

| # | 方法 | 必要なもの | 既存アプリから見えるか | 見込み |
|---|---|---|---|---|
| W1 | 仮想オーディオドライバ（仮想マイク）を入れて、OTDホストがそこへ音を書く | ドライバのインストール（管理者）。自作する場合は署名が要る | 見える（普通の録音デバイスとして選べる） | 可能。Microsoftが仮想オーディオデバイスのドライバのサンプル（SysVAD、Simple Audio Sample）を公開している【文書】。既製の仮想ケーブル製品を使う手もある（再配布条件は未確認） |
| W2 | OTDホスト自体を、Bluetoothのプロファイルドライバとして作る | カーネルドライバ開発 | 見える（Bluetoothヘッドセットのマイクとして） | 正攻法だが大きい。Windowsは今、マイクを開くと通話用の経路に切り替える（`a2dp-mic` で実測）。そこを置き換える形になる |

Windowsは W1 で届く。ただし今のPCは実験のためBluetoothをWinUSBに切り替えていて、Windows自身のBluetoothが使えないので、**このプロジェクトのPCでは未実証**。
Windows標準のBluetooth（RFCOMMはアプリから開ける）でOTDホストを動かすのが前提になる。

## Linux / macOS

| OS | 方法 | 見込み |
|---|---|---|
| Linux | PipeWire / PulseAudio の仮想ソースに書く。または PipeWire の Bluetooth プラグインにOTDを足す | 仮想ソースは標準機能で、追加の権限なしに作れる【理解】。PipeWireには既にA2DPの双方向コーデック（FastStream等）の枠組みがあるので、組み込み先として自然 |
| macOS | 仮想オーディオデバイス（Audio Server Plug-in）。RFCOMMは IOBluetooth でアプリから開ける | 可能と考える【理解】。未検証 |
| iOS | アプリからクラシックBluetoothのRFCOMMを開けるのは、MFi認証を受けたアクセサリだけ | 普通のアプリでは不可【理解】。**特定OSに依存しない、という目標に対する最大の穴** |

## 特定機種・特定OSに依存しないために

- プロトコル自体（`PROTOCOL.md`）は、RFCOMMとSDPという、どのOSのクラシックBluetoothにもある部品しか使っていない
- 受け取った音を「OSのマイク」にする部分が、OSごとに別の作業になる。ここは通信方式では解けない
- iOSはRFCOMMをアプリに開放していないので、同じ方式では届かない。BLE（L2CAPチャネル）でマイクを運ぶ変種を別に用意するか、LE Audioに任せるかの判断が要る（未検討）

## 次にやるなら

1. Windows：標準のBluetoothスタックでOTDホストを書き、仮想マイク（W1）へ流して、実際の通話アプリで声が入るか確かめる。**PCのBluetoothを元のドライバに戻すことと、OTD対応のイヤホン役がもう1台要る**（今はPCがイヤホン役なので、開発ボードができてから）
2. Android：A3 がシェル権限の代行で動くかを、試験用の端末で確かめる
3. 自作の通話アプリ（WebRTC）にOTDの入力を組み込む（A2）。「既存アプリ」ではないが、root化なしで端から端まで通話できる唯一の形

## 出典（検索で確認したもの）

- Android「Sharing audio input」「Capturing audio in Android Q」（developer.android.com、android-developers.googleblog.com）
- AOSP `AudioMix.java`、`VirtualDeviceManager.java` のミラー（gitlab.e.foundation、git.aicp-rom.com）
- Microsoft「SysVAD Virtual Audio Device Driver Sample」「Simple Audio Sample Device Driver」（learn.microsoft.com）
