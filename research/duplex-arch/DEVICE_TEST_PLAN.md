# 実機試験の手順（保留が解けたら、この順に実行する）

2026-12-01 作成。スマホとBluetoothを使う作業は保留中で、**この手順はまだ一度も通して実行していません**（スクリプトは `--dry-run`、判定規則は作ったデータでのみ確認）。
測定の条件と有効・無効の規則は `results/2026-12-01-phase5.md` 1章で固定済みです。ここは「誰が・何を・どの順で」の手順書です。

## 0. 始める前の確認（5分）

| 確認 | 方法 | 担当 |
|---|---|---|
| 組み込み側の実機検証が終わっている | Project Owner に確認 | — |
| スマホがUSBでつながっている | `python android/adb.py devices` | R&D |
| 測定アプリを入れ直す（**必須**。スマホにあるのは `engine=3` の無い古い版） | `python android/build.py` → `python android/adb.py install -r android/build/otd-host.apk` | R&D |
| 声が出ることを伝える | 測定中、スマホのスピーカーから小さな声（録音、音量0.2倍）が出続ける | R&D → Owner |

## 1. PCのイヤホン役での試験（合計 約3時間。人の操作は再生ボタンだけ）

| # | 内容 | コマンド | 時間 | 人の操作 |
|---|---|---|---|---|
| 1-1 | AAC・10分×4本（10ms/5ms × 測定エンジン/SDKエンジン） | `python android/run_verdict.py aac` | 約45分 | 開始時に音楽を再生（出力先「Overtooth Dev Earbud」、10分以上続く曲） |
| 1-2 | SBC・10分×4本 | `python android/run_verdict.py sbc` | 約45分 | イヤホン役が起動し直されるので、再生をもう一度 |
| 1-3 | 1時間（AAC、1-1のSDKエンジン2本から規則で選んだ設定） | `python android/run_verdict.py long --codec <1か5> --engine 3` | 約65分 | 再生を続ける |
| 1-4 | 停止の切り分け | `python attribute_stalls.py <スマホの結果> <private/duplex/*_pc-trace.json> --session <k>`（1-1〜1-3の各測定に対して） | 数分 | なし |
| 1-5 | 5msの予備測定と、バッファ設定の候補（上限40ms） | `python android/run_phone.py "codec=5 engine=3 seconds=180" "codec=1 engine=3 cap=40 seconds=180"` | 約8分 | 再生を続ける |

- スクリプトは、イヤホン役の起動・停止（PID管理）、捨て測定、有効・無効の判定（1セッション、受信枚数、実際に動いたエンジン、測定ごとの音楽の連続性）、結果の保存（`results/phase5-verdict-*.json`）まで行う。**無効の回は理由つきで残し、同じ条件を1回だけやり直す**
- 1時間の設定の選び方：SDKエンジンの10分4本のうち「無音の割合が低いほう。差が無ければP99が低いほう」
- 終わったら `results/2026-12-01-phase5.md` 3章に、悪い回も含めて全部書く

## 2. 電力とCPU（合計 約1時間20分。USBを抜く操作がある）

CPUは1の各測定の結果に入っている（アプリのCPU時間）。電力は別に測る。

| # | 内容 | 手順 |
|---|---|---|
| 2-1 | 通話あり30分 | `python android/run_phone.py "codec=1 engine=3 seconds=1800 battery=true detail=false"` を始め、**開始直後にUSBを抜いてもらう**。終了後につないでもらい、結果を取り出す（アプリは結果を端末内に保存しているので、つなぎ直してから `adb pull`） |
| 2-2 | 音楽だけ30分（対照） | 同じ曲・同じ音量で、測定アプリを動かさずに30分。電池残量の差は端末の設定画面の値を前後で記録してもらう |

- 電池の記録は `battery=true` のときだけ、受信とは別のスレッドで取る。`dumpsys battery unplug` は使わない
- 結果ファイルの取り出しは、USBをつなぎ直した後に `run_phone.py` が行う取り出し部分を手で実行する（スクリプトは測定中ずっと接続されている前提なので、**この回は自動化されていない**。手順は初回に確かめて書き直す）

## 3. SDK と Showcase（約40分）

`../overtooth-android/docs/DEVICE_CHECKLIST.md` を上から。APKは `showcase/build/outputs/apk/debug/showcase-debug.apk` と `sample-minimal/build/outputs/apk/debug/sample-minimal-debug.apk`。

- 最初に `sample-minimal` を入れ、「Start microphone」で `ACTIVE — EARBUD` になること（SDKがイヤホン役とつながる最初の確認）
- 次に Showcase のエコー通話。「品質」タブの遅延の値を記録する（SDKのセッション全体を通した、初めての実測）

## 4. Raspberry Pi 試作機との統合（組み込み側の準備ができてから。約1.5時間）

| # | 内容 | 方法 |
|---|---|---|
| 4-1 | ペアリングと、スマホが覚えるサービス一覧 | スマホの設定でPiとペアリング。Showcaseの「デバイス」タブでバッジ（Overtooth対応／未確認）を記録 |
| 4-2 | 接続の確認 | `sample-minimal` で `ACTIVE — EARBUD` |
| 4-3 | **音楽と通話が同時に聞こえること** | Showcase でデモ曲を再生し、エコー通話。Piにつないだヘッドホンで、音が左右を行き来したまま自分の声が返ること。**左右が逆でないこと**（組み込み側で調査中の項目） |
| 4-4 | 測定（SBC。PiはAACの対応状況を組み込み担当に確認） | `python android/run_verdict.py sbc --peer pi --name "<Piの名前の一部>"`（10ms・20ms × 2エンジン、各10分） |
| 4-5 | 1時間 | `python android/run_verdict.py long --codec 1 --engine 3 --peer pi --name "<…>"` |
| 4-6 | 実際の声での遅延 | Piのマイクに向けて手を叩き、スマホのスピーカーから出るまでを、別の録音機（PCのマイクなど）で両方録って測る。**方法は未実施・未検証**。Pi側の取り込み時刻の記録（組み込み担当の `metrics.py`）と突き合わせる |
| 4-7 | 切断と再接続 | Piの電源を切る→入れる。Showcase が内蔵マイクへ切り替わり、戻ること |

- Piが出す設定は必須の3つ（20・10・40ms）だけなので、5msモードの測定はPiでは行わない（`--peer pi` の計画は10msと20ms）
- Piを相手にすると、PC側には音楽の記録が無い。**音楽が流れ続けたかは、Pi側の記録で確かめる**（結果には「ここでは未確認」と書かれる）
- 停止の切り分け（`attribute_stalls.py`）はPCのイヤホン役専用。Piでは、同じ時間帯のPi側の送信記録とスマホの到着記録を見比べる。PCのイヤホン役で出ていた停止がPiで出なければ、原因はPC側（プログラムかアダプター）ということになる

## 5. 聴感評価（約20分。耳を使う）

- 材料：`python android/run_phone.py "codec=1 engine=3 seconds=60 pcm=true"` で保存される、補間・速度補正の後の音（`private/duplex/phone/otd-*-s0.pcm`、48kHz・モノラル・16bit）
- 比べるもの：元の録音、補間なし（`plc=false`）、補間あり、わざと3%欠けさせた場合（イヤホン役 `--drop-percent 3`）
- 聴く前に予告し、音量を確かめ、小さい音から。PCのスピーカーかヘッドホンで再生する
- 記録するもの：違いが分かるか、不快な音（段差・金属的な響き・揺れ）があるか。数値では決めない

## 6. 2台での通話（Showcaseを入れたスマホが2台あるとき）

`../overtooth-android/docs/DEVICE_CHECKLIST.md` D章。1台しか無い間は、PC上の相手役 `../overtooth-android/tools/call_peer.py` を相手にできる（スマホとPCが同じWi-Fiにあること。スマホ側で「待ち受ける」→ 表示されたアドレスを `--join` に指定）。これは「スマホ ↔ PCのプログラム」の通話で、「スマホ ↔ スマホ」ではない。
