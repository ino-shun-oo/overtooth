# SDK life-cycle check — 2026-12-03 08:26:20

- build tested: `0.4.3+50a85fd.dirty.local` (commit of the checkout running the check: `83ee30d`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| apisafety | PASS | 1.6 s | apisafety cases=22 problems=[] |
| codecsafety:100000 | PASS | 10.0 s | codecsafety api_cases=9 fuzz_calls=100000 fuzz_decoded=29911 fuzz_refused=70089 violations=0 problems=[] |
| cycles:300 | PASS | 44.6 s | cycles=300 failures=0 sdk_threads_left=0 to_active_ms p50=109.2 p99=220.4 max=254.5 audio_after_active_ms p50=-0.3 p99=-0.2 max=-0.2 stop_ms p50=27.0 p99=67.8 max=114.4 |
| rapid:100 | PASS | 8.1 s | rapid=100 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 8.2 s | cancel=90 failures=0 worst_stop_ms=143 sdk_threads_left=0 |
| recover | PASS | 2.3 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.8 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:200 | PASS | 29.9 s | leaks cycles=200 sdk_threads_left=0 active_recordings=0 threads_without_binder 10->10 (new: [binder:9289_4, binder:9289_5, binder:9289_6]) fds 89->88 java_heap_kb 1779->1783 native_heap_kb 5427->5464 opus_10000_native_heap_kb 5464->5484 |

Warnings and errors logged:

- `12-02 23:27:19.465  7488  7503 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:19.496  7488  7515 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:19.628  7488  7521 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:19.701  7488  7530 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:19.827  7488  7538 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:19.902  7488  7549 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:19.949  7488  7558 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:19.977  7488  7571 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:20.100  7488  7580 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.180  7488  7591 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.243  7488  7602 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.353  7488  7611 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.378  7488  7620 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:20.448  7488  7626 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.478  7488  7634 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:20.545  7488  7643 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.603  7488  7651 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.631  7488  7659 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:20.705  7488  7665 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:20.780  7488  7673 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:27:27.929  8441  8488 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:27.956  8441  8494 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:27.978  8441  8500 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:27.996  8441  8506 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:28.018  8441  8515 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:28.038  8441  8521 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:28.068  8441  8527 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:28.097  8441  8536 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:28.118  8441  8542 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:27:28.137  8441  8548 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
