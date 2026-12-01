# 次回の実機確認

1. 左右で周波数が異なる再生信号、独立したマイク信号、ローカル WAV の判定ツールを用意した。
2. 実機で音楽が遮断された際、パケットの配送、左右の発音、マイク信号の取得のどこで止まったかを分けて判定できる。
3. 実測の録音位置・ゲイン・時計合わせをまだ確認していない。100 ms の判定窓より短い途切れには、別途カウンタや波形での確認が必要。
4. 夜間制限の解除後に、純正状態の参照機で再生だけ、マイクだけ、同時利用の順に対照測定する。開発基板がある場合は先に有線 I2S 経路を確認する。

## 実機を使わず準備する

研究ディレクトリから、書き込み可能な非公開領域にテスト音を生成する。生成器はファイルだけを書き、音声デバイスや Bluetooth を開かない。

```powershell
$probeDir = Join-Path (Resolve-Path ../..).Path 'private/earbud-audio/next-trial'
[IO.Directory]::CreateDirectory($probeDir) | Out-Null
python trial_audio.py generate stereo (Join-Path $probeDir 'stereo-probe.wav') --seconds 65
python trial_audio.py generate mic (Join-Path $probeDir 'mic-probe.wav') --seconds 65
```

再生用は左 660 Hz・右 880 Hz。マイク確認用の 1230 Hz は別の音源から与える。耳に装着して測る場合は、出力を安全な低音量から上げる。テスト音をマイク入力へソフトウェアで混ぜる経路は使わない。

## 夜間制限の解除後

1. 型番、ファームウェア版、片耳・両耳、利用中の ANC モード、接続先を記録する。純正機の OTA 更新やファームウェア変更はこの実験に含めない。
2. 左右の出力を別チャネルで測り、マイクの返りを別の WAV に記録する。共通の時刻基準か同期マーカーを用意し、両ファイル内の同じ実時間の開始位置を控える。機材が複数のクロックを持つ場合は終了側でもズレを測る。
3. **対照**として、A2DP ステレオだけの再生で左右を確認し、マイクだけの経路で 1230 Hz を確認する。続けて、A2DP の配送を継続する既存のホスト実験と同じ条件で eSCO を開く。配送、音声回線、左右発音、マイク入力の4項目を別々に記録する。
4. 同時利用区間を切り出して次のコマンドで判定する。ここでは開始時刻に例を使っているので、実測で控えた値に置き換える。60 秒なら 600 窓。既定の振幅しきい値は -52 dBFS、左右分離は 12 dB。対照測定で録音系の感度を確認する。

```powershell
python trial_audio.py analyze "$captureDir/playback-capture.wav" "$captureDir/mic-capture.wav" --playback-start 2.5 --microphone-start 0.8 --windows 600
```

出力の `stereo`、`mic`、`simultaneous` は条件を満たした窓の数。出力は集計だけ。生 WAV、機器アドレスやログは非公開領域に保管する。試行が失敗した場合も、それぞれの対照と最初に失敗した条件を記録する。

## Overtooth Duplex を開発基板で評価する場合

Owner の接続指示と、その基板の既知の復旧手順に沿って試験環境を用意する。有線 I2S の入出力を先に確認し、A2DP と独自 RFCOMM の評価はその後に行う。[SDK の境界](SDK_INTEGRATION.md#overtooth-duplex-esp32-backend)

1. A2DP 単独で左右を録音する。次に同じ ACL 接続で、ホストが SDP の UUID を確認し、認証・暗号化した RFCOMM を開く。START の前にマイク音声が流れないことを確認する。
2. 20 ms（毎秒50パケット）と 10 ms（毎秒100パケット）の Opus を、それぞれステレオ再生と同時に測る。SCO/eSCO の開設、左右の再生、マイクの復号、欠落、遅延、ADC/DAC のバッファ、CPU/スタックを別々に記録する。
3. 意図的にアプリ側の読み取りを遅らせ、古いマイク音声を捨てても再生が続くかを確認する。STOP と切断後に新しいマイクフレームの生成が止まることを確認する。
