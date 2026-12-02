# SDK life-cycle check — 2026-12-02 23:55:56

- build tested: `0.4.0+f567953.local` (commit of the checkout running the check: `4893faa`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cancel | PASS | 12.1 s | cancel=90 failures=0 worst_stop_ms=707 sdk_threads_left=0 |
| cycles:300 | PASS | 40.3 s | cycles=300 failures=0 sdk_threads_left=0 to_active_ms p50=94.3 p99=182.3 max=261.0 audio_after_active_ms p50=0.3 p99=6.9 max=11.5 stop_ms p50=28.8 p99=69.7 max=94.1 |
| rapid:200 | PASS | 16.6 s | rapid=200 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| recover | PASS | 2.4 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| leaks:100 | PASS | 16.8 s | leaks cycles=100 sdk_threads_left=0 active_recordings=0 threads 8->8 (new: []) fds 89->88 java_heap_kb 1771->1775 native_heap_kb 5446->5456 opus_10000_native_heap_kb 5456->5480 |

Warnings and errors logged:

- `12-02 14:56:01.626  4496  4570 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:02.498  4496  4600 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:02.853  4496  4630 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:02.952  4496  4642 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.216  4496  4661 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.292  4496  4672 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.415  4496  4678 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.482  4496  4684 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.695  4496  4690 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:03.721  4496  4700 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.750  4496  4706 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.870  4496  4712 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:03.895  4496  4720 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:03.993  4496  4726 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:04.038  4496  4734 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:04.075  4496  4740 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:04.112  4496  4752 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:04.139  4496  4759 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:04.246  4496  4765 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:04.286  4496  4773 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:52.273  8110  8142 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:52.418  8110  8148 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:52.471  8110  8157 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:52.507  8110  8163 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:52.660  8110  8172 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:52.687  8110  8180 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 14:56:52.836  8110  8186 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:53.039  8110  8194 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:53.124  8110  8202 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 14:56:53.286  8110  8213 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
