# SDK life-cycle check — 2026-12-02 23:11:14

- build tested: `0.3.2+7191ddb.dirty.local` (commit of the checkout running the check: `7191ddb`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:30 | **FAIL** | 10.9 s | cycles=30 failures=17 sdk_threads_left=0 to_active_ms p50=-1.0 p99=1300.3 max=1300.3 audio_after_active_ms p50=-1.0 p99=13.5 max=13.5 stop_ms p50=5.7 p99=124.2 max=124.2 first_failures=[cycle 0: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 1: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 2: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 3: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 4: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)] |

Warnings and errors logged:

- `12-02 14:11:20.239  2061  2179 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.243  2061  2157 W OvertoothCheck: FAIL cycle=0 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.319  2061  2223 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.327  2061  2157 W OvertoothCheck: FAIL cycle=1 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.427  2061  2233 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.436  2061  2157 W OvertoothCheck: FAIL cycle=2 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.474  2061  2242 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.476  2061  2157 W OvertoothCheck: FAIL cycle=3 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.577  2061  2254 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.579  2061  2157 W OvertoothCheck: FAIL cycle=4 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.604  2061  2266 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.605  2061  2157 W OvertoothCheck: FAIL cycle=5 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.636  2061  2272 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.640  2061  2157 W OvertoothCheck: FAIL cycle=6 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.652  2061  2277 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.653  2061  2157 W OvertoothCheck: FAIL cycle=7 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.701  2061  2282 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.704  2061  2157 W OvertoothCheck: FAIL cycle=8 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:11:20.711  2061  2286 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:11:20.712  2061  2157 W OvertoothCheck: FAIL cycle=9 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
