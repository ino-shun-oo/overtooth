# Roadmap

## Recorded work

- Windows 11 baseline with an audible loss of stereo separation during microphone use.
- Direct-host controls for A2DP-only playback and hands-free microphone capture, followed by simultaneous link trials.
- Dated records for the initial WinUSB failure, the successful direct-host link setup, and the unsuccessful attempts to keep stereo audible or mask periodic dropouts.

## Next experiments

1. Repeat the A2DP-only and microphone-only controls and the five direct-host conditions. Log packet delivery, voice-link establishment, decoded microphone capture, and audible stereo separation as separate measurements. Record unsuccessful and interrupted runs.
2. Compare one-bud and two-bud modes, additional headset models, and the headset's available operating modes. Evaluate two-host operation only on hardware that supports simultaneous connections.
3. Measure the distribution of microphone start latency and playback recovery. Evaluate event-driven voice windows as a separate interaction design with measured interruptions.
4. Compare the tested Bluetooth Classic setup with alternative audio architectures using explicit playback, latency, and microphone criteria.

## Milestone

Demonstrate continuous audible left/right stereo and decoded microphone audio during the same interval, with A2DP delivery and voice-link establishment recorded independently. Document device and software versions, controls, repeated trials, and the limits of generalization.

## Public research releases

Confirm publication rights and complete the privacy and history audit for the exact commit proposed for publication. For each release, record the tested configuration, results, failed conditions, open questions, and changes to reproducibility. Distribute reviewed source and aggregate records.
