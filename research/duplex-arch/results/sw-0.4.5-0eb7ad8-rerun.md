# SDK life-cycle check — 2026-12-03 09:38:38

- build tested: `0.4.5+0eb7ad8.local` (commit of the checkout running the check: `d3fd7d0`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| cycles:1000 | PASS | 135.6 s | cycles=1000 failures=0 sdk_threads_left=0 to_active_ms p50=100.7 p99=189.4 max=324.9 audio_after_active_ms p50=-0.3 p99=-0.2 max=-0.1 stop_ms p50=25.2 p99=57.3 max=85.3 |
| diagnose:200 | PASS | 27.0 s | diagnose cycles=200 not_active=0 no_audio_within_3s=0 audio_after_active_ms p50=-0.3 p99=-0.2 max=-0.2 |
