# SDK life-cycle check — 2026-12-02 23:11:59

- build tested: `0.3.2+7191ddb.dirty.local` (commit of the checkout running the check: `7191ddb`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:30 | **FAIL** | 14.7 s | cycles=30 failures=8 sdk_threads_left=0 to_active_ms p50=320.0 p99=1010.9 max=1010.9 audio_after_active_ms p50=0.4 p99=19.4 max=19.4 stop_ms p50=49.9 p99=150.8 max=150.8 first_failures=[cycle 0: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 1: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 2: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 3: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED), cycle 4: not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)] |

Warnings and errors logged:

- `12-02 14:12:07.310  2166  2280 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:07.376  2166  2231 W OvertoothCheck: FAIL cycle=0 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:12:07.795  2166  2325 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:07.801  2166  2231 W OvertoothCheck: FAIL cycle=1 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:12:08.124  2166  2374 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:08.130  2166  2231 W OvertoothCheck: FAIL cycle=2 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:12:08.152  2166  2411 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:08.160  2166  2231 W OvertoothCheck: FAIL cycle=3 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:12:08.251  2166  2417 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:08.281  2166  2231 W OvertoothCheck: FAIL cycle=4 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:12:08.393  2166  2429 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:08.413  2166  2231 W OvertoothCheck: FAIL cycle=5 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:12:08.423  2166  2450 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:08.451  2166  2231 W OvertoothCheck: FAIL cycle=6 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
- `12-02 14:12:08.480  2166  2454 W Overtooth: phone microphone could not start: FALLBACK_FAILED: the phone microphone could not be opened (AudioRecord not initialized)`
- `12-02 14:12:08.486  2166  2231 W OvertoothCheck: FAIL cycle=7 not ACTIVE within 3 s (FAILED/PHONE/FALLBACK_FAILED)`
