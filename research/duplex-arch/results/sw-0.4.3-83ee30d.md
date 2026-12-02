# SDK life-cycle check — 2026-12-03 08:30:50

- build tested: `0.4.3+83ee30d.local` (commit of the checkout running the check: `83ee30d`)
- device: emulator-5584 (emulator, Android 16, x86_64); microphone silent

| suite | result | time | summary |
|---|---|---|---|
| apisafety | PASS | 2.5 s | apisafety cases=22 problems=[] |
| codecsafety:100000 | PASS | 10.3 s | codecsafety api_cases=9 fuzz_calls=100000 fuzz_decoded=29911 fuzz_refused=70089 violations=0 problems=[] |
| cycles:300 | PASS | 45.2 s | cycles=300 failures=0 sdk_threads_left=0 to_active_ms p50=104.5 p99=278.7 max=787.2 audio_after_active_ms p50=-0.2 p99=-0.1 max=-0.1 stop_ms p50=30.1 p99=72.2 max=86.9 |
| leaks:200 | PASS | 33.0 s | leaks cycles=200 sdk_threads_left=0 active_recordings=0 threads_without_binder 10->10 (new: [binder:7635_5]) fds 89->88 java_heap_kb 1779->1783 native_heap_kb 5444->5457 opus_10000_native_heap_kb 5457->5477 |
