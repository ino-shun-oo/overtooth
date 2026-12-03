# SDK life-cycle check — 2026-12-03 09:07:29

- build tested: `0.4.5+0eb7ad8.local` (commit of the checkout running the check: `c003f53`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| apisafety | PASS | 2.1 s | apisafety cases=22 problems=[] |
| codecsafety:100000 | PASS | 15.1 s | codecsafety api_cases=9 fuzz_calls=100000 fuzz_decoded=29911 fuzz_refused=70089 violations=0 problems=[] |
| cycles:1000 | **FAIL** | 140.5 s | cycles=1000 failures=1 sdk_threads_left=0 to_active_ms p50=98.0 p99=240.3 max=1971.2 audio_after_active_ms p50=-0.2 p99=-0.2 max=-0.1 stop_ms p50=25.3 p99=74.6 max=1625.0 first_failures=[cycle 120: stop took 1625 ms] |
| rapid:300 | PASS | 22.0 s | rapid=300 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 8.2 s | cancel=90 failures=0 worst_stop_ms=159 sdk_threads_left=0 |
| recover | PASS | 2.3 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.7 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:200 | PASS | 29.4 s | leaks cycles=200 sdk_threads_left=0 active_recordings=0 threads_without_binder 10->10 (new: [binder:17089_5, binder:17089_6]) fds 89->88 java_heap_kb 1779->1783 native_heap_kb 5436->5466 opus_10000_native_heap_kb 5466->5486 |

Warnings and errors logged:

- `12-03 00:08:09.185  4391  4405 W OvertoothCheck: FAIL cycle=120 stop took 1625 ms`
- `12-03 00:10:10.714 13836 13851 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:10.737 13836 13864 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:10.850 13836 13870 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:10.917 13836 13879 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.074 13836 13888 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.140 13836 13899 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.282 13836 13907 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.345 13836 13915 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.472 13836 13923 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.557 13836 13931 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.634 13836 13942 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.669 13836 13950 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.688 13836 13956 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:11.813 13836 13962 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:11.841 13836 13970 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:11.896 13836 13979 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:12.052 13836 13987 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:12.088 13836 13995 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:12.144 13836 14001 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:12.167 13836 14009 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:32.851 16286 16331 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:32.869 16286 16337 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:32.993 16286 16343 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:33.013 16286 16352 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:33.090 16286 16358 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-03 00:10:33.122 16286 16367 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:33.155 16286 16373 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:33.185 16286 16379 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-03 00:10:33.326 16286 16385 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
