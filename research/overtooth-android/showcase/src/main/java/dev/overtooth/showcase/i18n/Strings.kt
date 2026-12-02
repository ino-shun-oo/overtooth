package dev.overtooth.showcase.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.Locale

enum class Lang { JA, EN }

/** The language the interface starts in: Japanese on a Japanese phone, English otherwise. */
fun systemLang(): Lang = if (Locale.getDefault().language == "ja") Lang.JA else Lang.EN

val LocalLang = staticCompositionLocalOf { Lang.EN }

/** Every piece of text in the interface, in both languages. `%s` marks where a value goes. */
enum class T(val ja: String, val en: String) {
    AppName("Overtooth Showcase", "Overtooth Showcase"),
    Tagline("音楽はそのまま、マイクも使える。", "Keep the music. Use the mic."),

    TabExperience("体験", "Experience"),
    TabQuality("品質", "Quality"),
    TabDevices("デバイス", "Devices"),

    // stage
    StageIdle("音楽とマイクを、同時に。", "Music and microphone, together."),
    StageIdleBody("まず音楽を再生し、次に通話を始めてください。左右の音が動いたまま、マイクが入ります。", "Play the music, then start a call. The two ears keep moving while the microphone comes on."),
    StagePlaying("ステレオで再生中", "Playing in stereo"),
    StagePlayingBody("このまま通話を始めても、左右の音はそのままです。", "Start a call now: the two ears stay as they are."),
    StageSimulated("従来方式の音（模擬）", "The conventional sound (simulated)"),
    StageSimulatedBody("左右が1つにまとまり、高い音が消えています。「ステレオ」に戻すと違いが分かります。", "The two ears have become one and the top end is gone. Switch back to Stereo to hear the difference."),
    TilePlayHint("デモトラックを再生", "Play the demo track"),
    TileEchoHint("自分の声が1秒後に返ります", "Your voice returns a second later"),
    TileEchoActive("エコー通話中", "Echo call in progress"),
    QualityEmptyBody("Overtooth対応のイヤホンで通話を始めると、遅延・補間の割合・スコアがここに表示されます。", "Start a call on an Overtooth earbud to see delay, concealment and a score here."),
    // hero
    HeroOvertooth("Overtoothで接続中", "Connected with Overtooth"),
    HeroOvertoothBody("イヤホンのマイクを使いながら、音楽はステレオのまま流れています。", "The earbud microphone is on and the music is still in stereo."),
    HeroPhoneMic("スマホのマイクを使用中", "Using the phone microphone"),
    HeroPhoneMicBody("この機器はOvertoothに対応していないため、スマホ本体のマイクに切り替えました。音楽はステレオのままです。", "This device does not support Overtooth, so the phone's own microphone is in use. The music stays in stereo."),
    HeroPhoneMicNoDevice("マイクに使うイヤホンが選ばれていないので、スマホ本体のマイクを使っています。", "No earbud is selected for the microphone, so the phone's own microphone is in use."),
    HeroPhoneMicLost("イヤホンに届かないため、スマホ本体のマイクを使っています。つながり次第、自動で戻します。", "The earbud cannot be reached, so the phone's own microphone is in use. It switches back by itself."),
    HeroLegacy("従来方式（ハンズフリー）で接続中", "Connected the conventional way (hands-free)"),
    HeroLegacyBody("マイクのために通話用の回線を使っています。音楽は通話品質のモノラルになります。", "The call channel carries the microphone. Music drops to call-quality mono."),
    HeroIdle("マイクは止まっています", "The microphone is off"),
    HeroIdleBody("音楽を再生して通話を始めると、同時に使えることを確かめられます。", "Play the music and start a call to hear both at once."),
    HeroConnecting("イヤホンに接続しています…", "Connecting to the earbud…"),
    HeroReconnecting("つなぎ直しています…", "Reconnecting…"),
    HeroFailed("マイクを使えませんでした", "The microphone could not be used"),

    // music
    Music("音楽", "Music"),
    DemoTrackName("Overtooth デモトラック", "Overtooth demo track"),
    DemoTrackBy("アプリ内で生成したステレオ音源", "A stereo loop generated in the app"),
    PickedTrack("選んだ曲", "Your track"),
    Play("再生", "Play"),
    Pause("一時停止", "Pause"),
    ChooseTrack("曲を選ぶ", "Choose a track"),
    UseDemoTrack("デモトラックに戻す", "Back to the demo track"),
    Left("左", "L"),
    Right("右", "R"),
    StereoHint("イヤホンで聴くと、音が左右を行き来します。", "On earbuds the notes jump from ear to ear."),
    PreparingTrack("デモトラックを準備しています…", "Preparing the demo track…"),

    // call
    Call("通話", "Call"),
    EchoCall("エコー通話", "Echo call"),
    EchoCallBody("自分の声が1秒遅れて返ってきます。相手のいない確認用で、実際の通話ではありません。", "Your own voice comes back a second later. A check without a far end, not a real call."),
    LanCall("2台で通話", "Call another phone"),
    LanCallBody("同じWi-Fiの2台で、実際に相手と話します。", "A real call between two phones on the same Wi-Fi."),
    HostCall("待ち受ける", "Host"),
    JoinCall("かける", "Join"),
    PeerAddress("相手のアドレス", "The other phone's address"),
    YourAddress("このスマホのアドレス", "This phone's address"),
    WaitingForPeer("相手を待っています…", "Waiting for the other phone…"),
    NoWifiAddress("Wi-Fiのアドレスを取得できません。Wi-Fiにつないでください。", "No Wi-Fi address. Connect to Wi-Fi."),
    BadAddress("アドレスの形が正しくありません。", "That is not a valid address."),
    LanNotice("デモ用の通話です。暗号化していないので、信頼できるネットワークで使ってください。", "A demonstration link without encryption. Use it on a network you trust."),
    Calling("通話中", "In a call"),
    CallConnecting("接続中…", "Connecting…"),
    EchoNeedsHeadset("エコー通話はイヤホンをつないでから始めてください。スマホのスピーカーでは、返ってきた声をマイクが拾い続けてしまいます。", "Connect earbuds before an echo call. On the phone speaker the returning voice would be picked up again and again."),
    HangUp("終了", "Hang up"),
    Mute("ミュート", "Mute"),
    Unmute("ミュート解除", "Unmute"),
    CallEndedPeer("相手が通話を終了しました。", "The other side hung up."),
    CallEndedSilent("相手からの音声が途絶えました。", "The other side went silent."),
    CallEndedNetwork("ネットワークのエラーで終了しました。", "The call ended with a network error."),
    YourVoice("あなたの声", "Your voice"),
    TheirVoice("相手の声", "Their voice"),
    EchoVoice("返ってくる声", "Returning voice"),

    // mixer
    Mixer("音量", "Volume"),
    MusicVolume("音楽", "Music"),
    VoiceVolume("通話の声", "Call voice"),

    // comparison
    Compare("聴き比べ", "Hear the difference"),
    ModeOvertooth("Overtooth", "Overtooth"),
    ModeLegacy("従来方式", "Conventional"),
    CompareBody("従来のBluetoothでは、マイクを使うと音楽がモノラルの通話品質になります。同じ曲で切り替えて確かめてください。", "With ordinary Bluetooth, the microphone turns music into call-quality mono. Switch on the same track to hear it."),
    LegacyLive("このイヤホンで実際に切り替える", "Switch this headset for real"),
    LegacyUnavailable("接続中の機器はハンズフリー通話に対応していないため、実際の切り替えはできません。下の「音で比べる」は使えます。", "The connected device has no hands-free profile, so the real switch is not available. The listening comparison below still works."),
    LegacyNoHeadset("Bluetoothヘッドセットが接続されていません。", "No Bluetooth headset is connected."),
    SimCompare("音で比べる（シミュレーション）", "Listen to the difference (simulation)"),
    SimCompareBody("従来方式の音は模擬です。モノラル化と帯域の制限（約7kHz）だけを再現しており、実際の通話回線の歪みは含みません。", "The conventional sound is a simulation: mono and band-limited (about 7 kHz), without the distortion of a real call channel."),
    SimStereo("ステレオ", "Stereo"),
    SimLegacy("従来方式（模擬）", "Conventional"),
    Simulated("シミュレーション", "Simulation"),
    Measured("実測", "Measured"),
    RealSwitch("実際に切替", "Real switch"),
    LegacyListen("従来方式に切り替えました。音楽の聞こえ方はイヤホンで確かめてください（アプリの中からは測れません）。", "Switched to the conventional way. Judge the music by ear: the app cannot measure what the headset plays."),
    CallChannel("通話回線", "Call channel"),

    // quality
    Quality("通信品質", "Link quality"),
    QualityGood("良好", "Good"),
    QualityFair("ふつう", "Fair"),
    QualityPoor("不安定", "Poor"),
    QualityUnknown("測定中", "Measuring"),
    QualityNoLink("イヤホンのマイク回線は使っていません", "The earbud microphone link is not in use"),
    Score("スコア", "Score"),
    MicDelay("マイクの遅延", "Mic delay"),
    MicDelayHelp("イヤホンが音を取り込んでから、アプリに届くまで（中央値）。スピーカーなど出力側の遅れは含みません。", "From capture in the earbud to delivery to the app (median). Output devices add their own delay."),
    DelayP95("遅延 95%点", "Delay, 95th pct."),
    Hold("バッファの保持", "Buffer hold"),
    HoldHelp("到着のばらつきを吸収するために待つ時間。", "Time held back to absorb uneven arrival."),
    Original("元の音", "Original"),
    Concealed("補間", "Concealed"),
    Silent("無音", "Silent"),
    RoundTrip("往復時間", "Round trip"),
    Bitrate("ビットレート", "Bitrate"),
    ClockCorrection("時計の補正", "Clock correction"),
    Codec("コーデック", "Codec"),
    Reconnects("再接続", "Reconnections"),
    Source("マイク", "Microphone"),
    SourceEarbud("イヤホン（Overtooth）", "Earbud (Overtooth)"),
    SourcePhone("スマホ本体", "Phone"),
    SourceLegacy("イヤホン（従来方式）", "Earbud (conventional)"),
    Last60s("直近60秒", "Last 60 seconds"),
    DelayChart("遅延（ms）", "Delay (ms)"),
    LossChart("元の音でない割合（%）", "Not original (%)"),
    QualityFootnote("数値はこのスマホの中で測ったものです。相手に聞こえる音質そのものではありません。", "These figures are measured inside this phone. They are not the sound quality the other side hears."),
    Ms("%s ms", "%s ms"),
    Percent("%s %%", "%s %%"),
    Kbps("%s kbit/s", "%s kbit/s"),
    Ppm("%s ppm", "%s ppm"),

    // devices
    Devices("デバイス", "Devices"),
    PairedDevices("ペアリング済みのオーディオ機器", "Paired audio devices"),
    NoDevices("ペアリング済みのオーディオ機器がありません。", "No paired audio device."),
    BadgeOvertooth("Overtooth対応", "Overtooth"),
    BadgeOrdinary("一般の機器", "Ordinary"),
    BadgeUnknown("未確認", "Not checked"),
    BadgePlaying("オーディオ接続中", "Audio connected"),
    BadgeSelected("マイクに使用", "Microphone"),
    UseForMic("マイクに使う", "Use for the microphone"),
    PhoneMicOnly("スマホ本体のマイクだけを使う", "Phone microphone only"),
    OpenBluetoothSettings("Bluetooth設定を開く", "Open Bluetooth settings"),
    PairingHint("ペアリングはスマホのBluetooth設定で行います。", "Pair devices in the phone's Bluetooth settings."),
    Refresh("更新", "Refresh"),
    BluetoothOff("Bluetoothがオフです。", "Bluetooth is off."),
    PermissionTitle("許可が必要です", "Permission needed"),
    PermissionBody("イヤホンとの接続に「付近のデバイス」、スマホ本体のマイクに「マイク」の許可を使います。", "Nearby devices is used to reach the earbud, Microphone for the phone's own microphone."),
    Grant("許可する", "Grant"),
    UnsupportedPhone("このスマホのプロセッサには対応していません（arm64のみ）。", "This phone's processor is not supported (arm64 only)."),

    // settings
    Settings("設定", "Settings"),
    Language("言語", "Language"),
    LangSystem("自動", "Auto"),
    LangJa("日本語", "日本語"),
    LangEn("English", "English"),
    Latency("遅延と安定性", "Delay and stability"),
    LatencyBalanced("バランス", "Balanced"),
    LatencyBalancedBody("10msフレーム。安定。", "10 ms frames. Steady."),
    LatencyLow("低遅延", "Low delay"),
    LatencyLowBody("5msフレーム。約10ms短いが回線の影響を受けやすい。", "5 ms frames. About 10 ms quicker, more sensitive to the link."),
    LatencyRobust("混雑に強い", "Robust"),
    LatencyRobustBody("20msフレーム。パケットが少ない。", "20 ms frames. Fewer packets."),
    AppliesNextCall("次の通話から反映されます。", "Applies from the next call."),
    About("このアプリについて", "About"),
    AboutBody("Overtooth Built-in SDK %s を使ったリファレンスアプリです。フォント：LINE Seed JP（SIL Open Font License 1.1、© LY Corporation）。", "A reference app built on the Overtooth Built-in SDK %s. Typeface: LINE Seed JP (SIL Open Font License 1.1, © LY Corporation)."),

    // status line at the top
    StNeedsPermission("許可が必要です", "Permission needed"),
    StBluetoothOff("Bluetoothがオフです", "Bluetooth is off"),
    StNoDevice("イヤホン未選択・スマホのマイク", "No earbud · phone microphone"),
    StReadyOvertooth("%s・Overtooth対応", "%s · Overtooth"),
    StReadyOrdinary("%s・一般のイヤホン", "%s · ordinary headset"),
    StReadyUnknown("%s・対応を未確認", "%s · not checked"),
    StConnecting("%sに接続中", "Connecting to %s"),
    StAwaitingApproval("%sの承認待ち", "Waiting for %s to approve"),
    StReconnecting("つなぎ直し中", "Reconnecting"),
    StOvertooth("%s・Overtooth", "%s · Overtooth"),
    StPhoneMic("スマホのマイクで通話中", "On the phone microphone"),
    StLegacy("%s・ハンズフリー", "%s · hands-free"),
    StFailed("マイクを使えません", "Microphone unavailable"),
    StOpenDevices("デバイスの画面を開く", "Opens the devices screen"),
    ApprovalHint("機器の側で接続を承認してください。Raspberry Pi などでは、接続のたびに承認が必要なことがあります。承認されれば、そのままつながります。", "Approve the connection on the device. Some devices, such as a Raspberry Pi, ask every time. Once approved, the call carries on."),
    // what to do about an error
    RemedyBluetooth("Bluetooth設定を開く", "Open Bluetooth settings"),
    RemedyGrant("許可する", "Grant permission"),
    RemedyChoose("イヤホンを選ぶ", "Choose an earbud"),
    RemedyRetry("もう一度", "Try again"),
    RemedyWhilePhone("スマホのマイクで続けています。イヤホンにつながれば自動で戻ります。", "Carrying on with the phone microphone. It returns to the earbud by itself."),
    // call
    CallTime("通話中・%s", "In a call · %s"),
    EchoTime("エコー通話中・%s", "Echo call · %s"),
    // quality in words
    SummaryQuick("声はほとんど遅れずに届いています（%s ms）。", "Your voice arrives with hardly any delay (%s ms)."),
    SummarySlight("声はわずかに遅れて届いています（%s ms）。", "Your voice arrives slightly late (%s ms)."),
    SummaryNoticeable("声の遅れが目立つかもしれません（%s ms）。", "The delay of your voice may be noticeable (%s ms)."),
    SummaryRare("途切れはほとんどありません。", "Gaps are rare."),
    SummaryOccasional("ときどき音を補っています。", "Sound is filled in now and then."),
    SummaryFrequent("途切れが多めです。イヤホンをスマホに近づけると改善することがあります。", "Gaps are frequent. Bringing the earbud closer to the phone may help."),
    ScoreOf("スコア %s（100点満点）", "Score %s out of 100"),
    ChartSummary("最新 %s、最大 %s", "latest %s, highest %s"),
    StageStereo("左右の音が別々に動いています", "The two ears move separately"),
    StageMono("左右の音が1つにまとまっています", "The two ears move as one"),
    StageMicOn("マイク入力中", "microphone on"),

    BuildLabel("ビルド %s", "Build %s"),

    // errors
    ErrBluetooth("Bluetoothがオフです。オンにすると自動でつなぎ直します。", "Bluetooth is off. It reconnects by itself once it is on."),
    ErrPermission("必要な許可がありません。", "A required permission is missing."),
    ErrNotPaired("この機器はペアリングされていません。", "This device is not paired."),
    ErrNoService("この機器はOvertoothに対応していません。", "This device does not support Overtooth."),
    ErrConnect("イヤホンに接続できませんでした。", "Could not connect to the earbud."),
    ErrProtocol("イヤホンと通信の形式が合いませんでした。", "The earbud did not speak the expected protocol."),
    ErrCodec("イヤホンと共通の音声形式がありません。", "No audio format in common with the earbud."),
    ErrLinkLost("イヤホンとの接続が切れました。", "The link to the earbud was lost."),
    ErrDecoder("音声の復号を開始できませんでした。", "The audio decoder could not start."),
    ErrFallback("スマホ本体のマイクを使えませんでした。", "The phone microphone could not be used."),
    ErrInternal("予期しないエラーが起きました。", "An unexpected error occurred."),
    ;

    fun get(lang: Lang): String = if (lang == Lang.JA) ja else en
}

/** The text in the current language, with `%s` filled in. */
@Composable
@ReadOnlyComposable
fun tr(text: T, vararg args: Any): String {
    val s = text.get(LocalLang.current)
    return if (args.isEmpty()) s.replace("%%", "%") else String.format(s, *args)
}
