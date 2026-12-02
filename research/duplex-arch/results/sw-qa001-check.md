# SDK life-cycle check — 2026-12-03 07:46:44

- build tested: `0.4.0+04b32a6.dirty.local` (commit of the checkout running the check: `04b32a6`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| codecsafety:200000 | PASS | 16.6 s | codecsafety api_cases=9 fuzz_calls=200000 fuzz_decoded=59817 fuzz_refused=140183 violations=0 problems=[] |
| codec:60 | PASS | 4.9 s | codec frames=6000 encode_us=167.9 decode_us=9.3 conceal_us=9.3 per 10 ms frame; mean packet 30.0 bytes |
| cycles:200 | PASS | 45.9 s | cycles=200 failures=0 sdk_threads_left=0 to_active_ms p50=139.0 p99=579.6 max=841.7 audio_after_active_ms p50=0.4 p99=25.8 max=37.3 stop_ms p50=38.7 p99=150.1 max=400.5 |
