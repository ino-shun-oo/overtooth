# SDK life-cycle check — 2026-12-02 23:30:45

- build tested: `0.3.2+93321cf.local` (commit of the checkout running the check: `93321cf`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:100 | **FAIL** | 16.6 s | crashed: java.lang.RuntimeException: java.util.concurrent.TimeoutException: Timeout while connecting UiAutomation@7da5c85[id=-1, displayId=0, flags=0] |
| cycles:1000 | **FAIL** | 19.0 s | crashed: java.lang.RuntimeException: java.util.concurrent.TimeoutException: Timeout while connecting UiAutomation@7da5c85[id=-1, displayId=0, flags=0] |
| rapid:300 | PASS | 68.4 s | rapid=300 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 11.7 s | cancel=90 failures=0 worst_stop_ms=154 sdk_threads_left=0 |
| recover | PASS | 2.7 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.8 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:300 | PASS | 43.7 s | leaks cycles=300 sdk_threads_left=0 active_recordings=0 threads 9->10 (new: [binder:8245_6]) fds 91->90 java_heap_kb 1779->1783 native_heap_kb 5477->5482 opus_10000_native_heap_kb 5482->5506 |

Warnings and errors logged:

- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: crashed`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: java.lang.RuntimeException: java.util.concurrent.TimeoutException: Timeout while connecting UiAutomation@7da5c85[id=-1, displayId=0, flags=0]`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	at android.app.UiAutomation.connect(UiAutomation.java:346)`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	at android.app.Instrumentation.getUiAutomation(Instrumentation.java:2552)`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	at android.app.Instrumentation.getUiAutomation(Instrumentation.java:2501)`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	at dev.overtooth.sdk.check.LifecycleCheck.onStart(LifecycleCheck.java:77)`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	at android.app.Instrumentation$InstrumentationThread.run(Instrumentation.java:2597)`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: Caused by: java.util.concurrent.TimeoutException: Timeout while connecting UiAutomation@7da5c85[id=-1, displayId=0, flags=0]`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	at android.app.UiAutomation.connectWithTimeout(UiAutomation.java:410)`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	at android.app.UiAutomation.connect(UiAutomation.java:344)`
- `12-02 14:31:10.045  2789  2883 E OvertoothCheck: 	... 4 more`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: crashed`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: java.lang.RuntimeException: java.util.concurrent.TimeoutException: Timeout while connecting UiAutomation@7da5c85[id=-1, displayId=0, flags=0]`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	at android.app.UiAutomation.connect(UiAutomation.java:346)`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	at android.app.Instrumentation.getUiAutomation(Instrumentation.java:2552)`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	at android.app.Instrumentation.getUiAutomation(Instrumentation.java:2501)`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	at dev.overtooth.sdk.check.LifecycleCheck.onStart(LifecycleCheck.java:77)`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	at android.app.Instrumentation$InstrumentationThread.run(Instrumentation.java:2597)`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: Caused by: java.util.concurrent.TimeoutException: Timeout while connecting UiAutomation@7da5c85[id=-1, displayId=0, flags=0]`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	at android.app.UiAutomation.connectWithTimeout(UiAutomation.java:410)`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	at android.app.UiAutomation.connect(UiAutomation.java:344)`
- `12-02 14:31:29.763  3138  3209 E OvertoothCheck: 	... 4 more`
- `12-02 14:32:58.001  8205  8219 W Overtooth: phone microphone could not start: PERMISSION_MISSING: RECORD_AUDIO has not been granted (needed for the phone microphone)`
