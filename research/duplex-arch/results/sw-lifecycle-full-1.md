# SDK life-cycle check — 2026-12-02 23:18:18

- build tested: `0.3.2+7191ddb.dirty.local` (commit of the checkout running the check: `7191ddb`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:100 | PASS | 30.7 s | cycles=100 failures=0 sdk_threads_left=0 to_active_ms p50=149.4 p99=784.5 max=784.5 audio_after_active_ms p50=0.6 p99=27.2 max=27.2 stop_ms p50=45.0 p99=185.7 max=185.7 |
| cycles:1000 | PASS | 158.1 s | cycles=1000 failures=0 sdk_threads_left=0 to_active_ms p50=111.6 p99=296.6 max=397.4 audio_after_active_ms p50=0.3 p99=8.7 max=19.3 stop_ms p50=28.5 p99=99.0 max=136.9 |
| rapid:300 | PASS | 38.6 s | rapid=300 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 11.4 s | cancel=90 failures=0 worst_stop_ms=170 sdk_threads_left=0 |
| recover | PASS | 2.3 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.6 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:300 | PASS | 65.0 s | leaks cycles=300 sdk_threads_left=0 active_recordings=0 threads 9->12 fds 91->90 java_heap_kb 1779->1783 native_heap_kb 5460->5493 opus_10000_native_heap_kb 5493->5517 |

Warnings and errors logged:

- `12-02 14:22:24.646 18472 18486 W Overtooth: phone microphone could not start: PERMISSION_MISSING: RECORD_AUDIO has not been granted (needed for the phone microphone)`
