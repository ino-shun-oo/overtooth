# Handoff

Where to resume, as of 1 December 2026 (late evening, JST). Each track keeps its own detailed notes; this page says which to open and what comes first.

## Tracks

| Track | Detailed notes | First next step |
| --- | --- | --- |
| Host, SDK and Showcase | [research/duplex-arch/NEXT.md](research/duplex-arch/NEXT.md) | Run the verdict measurements (AAC and SBC, 10-minute runs and one hour) with the SDK engine and music playing |
| Raspberry Pi and embedded | [docs/handoff/embedded-2026-12-01.md](docs/handoff/embedded-2026-12-01.md) | Find why AAC-LC mixes left and right (P4.5), then the delayed uplink start |
| Host diagnostics build | [docs/handoff/host-diagnostics-2026-12-01.md](docs/handoff/host-diagnostics-2026-12-01.md) | Kept for reference; the phone now runs the R&D measurement app |

## Rules that carry over

- Do not count AAC-LC on the Pi as passed until the left/right problem is solved.
- Do not change the Pi's firmware or settings without the owner; give the owner the exact commands to run on the Pi.
- Keep Bluetooth addresses, keys, recordings and raw logs in the ignored `private/` folder.
- Report every run, including failed and invalid ones, with its conditions. Fix the measurement protocol before measuring.

## Branches

| Branch | Content |
| --- | --- |
| `main` | Everything below in one tree: research records, Android SDK and Showcase, Pi backend, docs |
| `research/earbud-audio` | Embedded and Raspberry Pi work branch, archived daily |
| `research/duplex-host` | Host research branch, archived daily; contains the speaker-diagnostics variant of the measurement app |

Work happens on topic branches or worktrees. Each published update is one reviewed archive commit on top of the remote branch; history is never rewritten.

## Open items

See [docs/known-issues.md](docs/known-issues.md) and the GitHub issues.
