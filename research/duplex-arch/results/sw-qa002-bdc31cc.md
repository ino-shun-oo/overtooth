# SDK life-cycle check — 2026-12-03 08:03:32

- build tested: `0.4.2+bdc31cc.local` (commit of the checkout running the check: `bdc31cc`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:1000 | PASS | 135.6 s | cycles=1000 failures=0 sdk_threads_left=0 to_active_ms p50=99.6 p99=193.3 max=277.6 audio_after_active_ms p50=-0.3 p99=-0.2 max=-0.1 stop_ms p50=25.0 p99=58.3 max=86.2 |
| rapid:300 | PASS | 22.1 s | rapid=300 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 8.2 s | cancel=90 failures=0 worst_stop_ms=180 sdk_threads_left=0 |
| recover | PASS | 2.2 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.7 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:200 | PASS | 29.8 s | leaks cycles=200 sdk_threads_left=0 active_recordings=0 threads 8->10 (new: [binder:17421_6, binder:17421_7]) fds 89->88 java_heap_kb 1775->1779 native_heap_kb 5446->5474 opus_10000_native_heap_kb 5474->5493 |
| codecsafety:100000 | PASS | 5.3 s | codecsafety api_cases=9 fuzz_calls=100000 fuzz_decoded=29911 fuzz_refused=70089 violations=0 problems=[] |

Warnings and errors logged:

- `12-02 23:05:50.307 14168 14182 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:50.329 14168 14194 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:50.446 14168 14200 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:50.531 14168 14209 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:50.580 14168 14217 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:50.711 14168 14228 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:50.774 14168 14236 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:50.858 14168 14245 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:50.976 14168 14253 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:51.040 14168 14261 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:51.143 14168 14272 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:51.170 14168 14281 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:51.203 14168 14287 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:51.308 14168 14293 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:51.333 14168 14314 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:51.362 14168 14323 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:51.453 14168 14329 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:51.485 14168 14337 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:05:51.595 14168 14343 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:05:51.662 14168 14351 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:06:12.494 16627 16672 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:06:12.647 16627 16678 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:06:12.672 16627 16687 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:06:12.701 16627 16693 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:06:12.805 16627 16699 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:06:12.835 16627 16710 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:06:13.039 16627 16725 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:06:13.056 16627 16731 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 23:06:13.114 16627 16737 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 23:06:13.136 16627 16745 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
