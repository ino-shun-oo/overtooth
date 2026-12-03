# SDK life-cycle check — 2026-12-03 09:46:20

- build tested: `0.4.6+e126019.local` (commit of the checkout running the check: `e126019`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| earbud:100 | PASS | 40.4 s | earbud starts=100 switch_rounds=10 (each with and without the bridge) completed_switches=20 failures=0 sdk_threads_left=0 active_recordings=0 first_failures=[] |
| cycles:300 | PASS | 39.5 s | cycles=300 failures=0 sdk_threads_left=0 to_active_ms p50=93.9 p99=196.1 max=241.4 audio_after_active_ms p50=-0.3 p99=-0.2 max=-0.1 stop_ms p50=24.5 p99=56.2 max=67.9 |
| rapid:100 | PASS | 8.3 s | rapid=100 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 8.2 s | cancel=90 failures=0 worst_stop_ms=149 sdk_threads_left=0 |
| recover | PASS | 2.2 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.7 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:200 | PASS | 29.5 s | leaks cycles=200 sdk_threads_left=0 active_recordings=0 threads_without_binder 10->10 (new: []) fds 89->88 java_heap_kb 1779->1783 native_heap_kb 5446->5457 opus_10000_native_heap_kb 5457->5481 |
| codecsafety | PASS | 0.7 s | codecsafety api_cases=9 fuzz_calls=100 fuzz_decoded=31 fuzz_refused=69 violations=0 problems=[] |
| apisafety | PASS | 0.6 s | apisafety cases=22 problems=[] |

Warnings and errors logged:

- `12-03 00:48:01.769  9945  9974 W Overtooth: phone microphone could not start: PERMISSION_MISSING: RECORD_AUDIO has not been granted (needed for the phone microphone)`
