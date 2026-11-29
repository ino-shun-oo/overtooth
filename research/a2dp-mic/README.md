# A2DP playback and microphone capture

This line of research separates three measurements that can diverge on Bluetooth Classic headsets: the playback format reported by the OS, the audio data delivered by the host, and the stereo separation heard by the listener.

## Dated results

- [29 November 2026 · Direct-host simultaneous link experiment](results/2026-11-29-policy-free-host.md)
- [29 November 2026 · Windows baseline](results/2026-11-29-windows-baseline.md)
- [29 November 2026 · Initial WinUSB attempt](results/2026-11-29-stage0-winusb.md)

The dated results have the latest hardware findings. The original Japanese research notes document the planned conditions and hypotheses at the time of writing. The direct-host result records setup corrections and evaluates the hypotheses.

## Notes and tools

- [Observed behavior and evidence types](docs/observations.md)
- [Initial hypotheses](docs/hypotheses.md)
- [Original experiment plan](docs/experiments.md)
- [Prior art notes](docs/prior-art.md)
- [Reproduction guide](../../docs/REPRODUCIBILITY.md)

The [tools](tools/) include the Bumble direct host, WinUSB controller diagnostics, the Windows playback baseline, and prototypes for recording and a two-device setup. The two-device playback and microphone experiment remains unverified because the tested headset could not maintain both connections.
