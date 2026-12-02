# SDK life-cycle check — 2026-12-03 00:05:15

- build tested: `0.4.0+ce8cc99.local` (commit of the checkout running the check: `ce8cc99`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:1000 | PASS | 133.8 s | cycles=1000 failures=0 sdk_threads_left=0 to_active_ms p50=97.1 p99=196.9 max=223.5 audio_after_active_ms p50=0.3 p99=3.6 max=9.4 stop_ms p50=24.5 p99=56.6 max=82.3 |
| rapid:300 | PASS | 20.9 s | rapid=300 exceptions=0 unfinished=0 sdk_threads_left=0 active_recordings=0 |
| cancel | PASS | 8.3 s | cancel=90 failures=0 worst_stop_ms=180 sdk_threads_left=0 |
| recover | PASS | 2.2 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.6 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |
| leaks:300 | PASS | 41.9 s | leaks cycles=300 sdk_threads_left=0 active_recordings=0 threads 7->8 (new: [binder:16904_5]) fds 89->88 java_heap_kb 1771->1775 native_heap_kb 5436->5459 opus_10000_native_heap_kb 5459->5479 |
| codec:60 | PASS | 2.4 s | codec frames=6000 encode_us=106.6 decode_us=5.3 conceal_us=7.7 per 10 ms frame; mean packet 30.0 bytes |

Warnings and errors logged:

- `12-02 15:07:30.653 13586 13610 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:30.684 13586 13616 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:30.830 13586 13622 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:30.892 13586 13631 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:30.940 13586 13642 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.065 13586 13648 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.133 13586 13657 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.247 13586 13665 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.307 13586 13673 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.401 13586 13684 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.464 13586 13692 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.482 13586 13700 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:31.618 13586 13706 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.680 13586 13714 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.740 13586 13725 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.806 13586 13733 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.867 13586 13741 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.928 13586 13750 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:31.949 13586 13758 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:32.067 13586 13767 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:51.802 16105 16150 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:51.824 16105 16156 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:51.840 16105 16162 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:51.857 16105 16168 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:51.876 16105 16174 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:51.894 16105 16180 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:52.032 16105 16186 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
- `12-02 15:07:52.062 16105 16195 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:52.205 16105 16210 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while the phone microphone was opening`
- `12-02 15:07:52.326 16105 16216 W Overtooth: phone microphone could not start: FALLBACK_FAILED: stopped while waiting for the first sound`
