# SDK life-cycle check — 2026-12-02 23:15:33

- build tested: `0.3.2+7191ddb.dirty.local` (commit of the checkout running the check: `7191ddb`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:30 | **FAIL** | 18.4 s | cycles=30 failures=2 sdk_threads_left=0 to_active_ms p50=162.0 p99=1432.9 max=1432.9 audio_after_active_ms p50=0.5 p99=28.3 max=28.3 stop_ms p50=42.6 p99=283.0 max=283.0 first_failures=[cycle 0: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 1: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)] |

Warnings and errors logged:

- `12-02 14:15:46.688  2201  2369 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized, 6 attempts in 2000 ms)`
- `12-02 14:15:46.695  2201  2328 W OvertoothCheck: FAIL cycle=0 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:15:48.590  2201  2574 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized, 6 attempts in 2000 ms)`
- `12-02 14:15:48.677  2201  2328 W OvertoothCheck: FAIL cycle=1 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
