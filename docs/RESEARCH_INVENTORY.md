# Research inventory

Snapshot of the research carried out on 29 November 2026. The dated results preserve the original Japanese records. The summaries below use the same stated conditions and limits.

| Track | Retained materials | Evidence and limits |
| --- | --- | --- |
| A2DP and microphone | Three dated [result summaries](../research/a2dp-mic/README.md#dated-results), four [research notes](../research/a2dp-mic/README.md#notes-and-tools), and [experiment tools](../research/a2dp-mic/tools/) | Windows listening baseline, initial WinUSB failure, and later direct-host results. See the direct-host record for the five conditions, negative results, and differences between measured counters and listener reports. |
| Wristband protocol | Aggregate summary below | Raw acceleration was absent in the tested modes. A jump-count value reacted to wrist movements. Individual protocol transcripts and implementation provenance require separate review. |
| Acoustic sensing | Aggregate summary below | A loud earbud test produced measurable lateral differences. The comfortable-volume broadband variant was below the noise floor. A phone-based ultrasonic prototype distinguished selected motions in staged trials, while the live demo had unreliable triggering. |
| Teeth clicks | Aggregate summary below | Short transients of 8–22 ms appeared in the tested hands-free recording. Duration and spectral rules were fitted on the same material. Independent validation is pending. |

## Exploratory records

The wristband experiments used a Xiaomi Smart Band 9 Active. The jump-count value updated about once per second with an initial lag of roughly three seconds. A factory test read produced no response. These trials used one setup and provide a starting point for replication.

For acoustic sensing, the lateral comparison used earbud leakage picked up by a phone. The separate ultrasonic trial used the phone speaker and microphone. The live demo produced 38 activations in three minutes, with missed and unwanted activations reported by the participant. No controlled error rate was established.

The teeth-click exploration compared short impacts with speech, coughs, and tongue clicks in the same recording. Playback quality dropped during use of the headset microphone in that setup, motivating the primary A2DP experiment. The public record reports numerical summaries and behavior observed under the tested conditions.

## Repository layout

This inventory describes the 29 November 2026 snapshot. Later tracks were added to the same tree on 1 December 2026; see [Research logs](research-logs.md).

| Location | Purpose |
| --- | --- |
| `research/a2dp-mic/` | A2DP and eSCO study: tools, notes and dated results |
| `research/duplex-arch/` | Host research for Overtooth Duplex: PC earbud role, measurement app, simulations, results |
| `research/earbud-audio/` | Embedded audio core, Duplex endpoint, ESP32-LyraT firmware and the Raspberry Pi 4 backend |
| `research/overtooth-android/` | Android SDK, `sample-minimal` and the Showcase app |
| `docs/` | Maintained documentation, brand assets and handoff snapshots |
| `scripts/` | Privacy audit, reviewed binary list and link check |
| `.github/` | CI, issue forms and pull request template |
| `private/` | Ignored local inputs and results created when reproducing experiments |
