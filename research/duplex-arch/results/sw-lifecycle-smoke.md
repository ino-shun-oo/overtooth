# SDK life-cycle check — 2026-12-02 23:07:18

- build tested: `0.3.2+7191ddb.dirty.local` (commit of the checkout running the check: `7191ddb`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:20 | **FAIL** | 14.3 s | cycles=20 failures=12 sdk_threads_left=0 to_active_ms p50=-1.0 p99=1107.8 max=1107.8 audio_after_active_ms p50=-1.0 p99=2.8 max=2.8 stop_ms p50=55.5 p99=275.4 max=275.4 first_failures=[cycle 0: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 1: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 2: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 3: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 4: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)] |
| cancel | PASS | 22.6 s | cancel=90 failures=0 worst_stop_ms=866 sdk_threads_left=0 |
| recover | PASS | 3.9 s | recover [no earbud, no fallback -> FAILED/EARBUD/SERVICE_NOT_FOUND, ordinary start after a failed start -> ACTIVE with audio, unreachable earbud -> STOPPED/PHONE/null with audio, ordinary start after the unreachable earbud -> ACTIVE with audio] sdk_threads_left=0 |
| nopermission | PASS | 0.7 s | nopermission last=FAILED/PHONE/PERMISSION_MISSING sdk_threads_left=0 active_recordings=0 |

Warnings and errors logged:

- `12-02 14:07:26.844  2243  2322 W OvertoothCheck: FAIL cycle=0 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:26.871  2243  2322 W OvertoothCheck: FAIL cycle=1 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:27.121  2243  2322 W OvertoothCheck: FAIL cycle=2 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:27.352  2243  2322 W OvertoothCheck: FAIL cycle=3 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:27.506  2243  2322 W OvertoothCheck: FAIL cycle=4 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:27.593  2243  2322 W OvertoothCheck: FAIL cycle=5 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:27.754  2243  2322 W OvertoothCheck: FAIL cycle=6 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:28.270  2243  2322 W OvertoothCheck: FAIL cycle=7 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:28.408  2243  2322 W OvertoothCheck: FAIL cycle=8 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:28.630  2243  2322 W OvertoothCheck: FAIL cycle=9 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:28.690  2243  2322 W OvertoothCheck: FAIL cycle=10 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:07:28.769  2243  2322 W OvertoothCheck: FAIL cycle=11 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
