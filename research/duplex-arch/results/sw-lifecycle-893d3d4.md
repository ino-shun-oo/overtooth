# SDK life-cycle check — 2026-12-02 23:35:12

- build tested: `0.3.2+893d3d4.local` (commit of the checkout running the check: `893d3d4`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:100 | PASS | 40.6 s | cycles=100 failures=0 sdk_threads_left=0 to_active_ms p50=223.9 p99=946.8 max=946.8 audio_after_active_ms p50=0.5 p99=87.0 max=87.0 stop_ms p50=59.5 p99=439.1 max=439.1 |
| cycles:1000 | PASS | 145.7 s | cycles=1000 failures=0 sdk_threads_left=0 to_active_ms p50=95.6 p99=275.9 max=681.8 audio_after_active_ms p50=0.3 p99=9.7 max=77.6 stop_ms p50=29.1 p99=94.7 max=171.4 |
| rapid:300 | PASS | 29.1 s | rapid=300 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 9.7 s | cancel=90 failures=0 worst_stop_ms=109 sdk_threads_left=0 |
| recover | PASS | 2.0 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.6 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:300 | PASS | 32.5 s | leaks cycles=300 sdk_threads_left=0 active_recordings=0 threads 7->8 (new: [binder:18576_5]) fds 89->88 java_heap_kb 1771->1775 native_heap_kb 5437->5453 opus_10000_native_heap_kb 5453->5477 |

Warnings and errors logged:

- `12-02 14:39:05.252 18530 18544 W Overtooth: phone microphone could not start: PERMISSION_MISSING: RECORD_AUDIO has not been granted (needed for the phone microphone)`
