# Releases

Overtooth has made no releases. This page fixes how releases will work so that nothing is published before it meets its criteria.

## What gets versioned

| Item | Version | Where it is written |
| --- | --- | --- |
| Android SDK | `MAJOR.MINOR.PATCH`, now `0.2.0` | `research/overtooth-android/gradle.properties` ([rules](../research/overtooth-android/docs/VERSIONING.md)) |
| Overtooth Duplex protocol | Draft number and the HELLO `v` field, now draft 1, `v: 0` | [PROTOCOL.md](../research/duplex-arch/PROTOCOL.md) |
| Repository snapshots | Tags `research-YYYY-MM-DD` (none yet) | Git tags |

Until 1.0 the SDK may change its public API in a minor version. Each change needs a CHANGELOG entry and, for API changes, an updated `api/overtooth-sdk.api`.

## Release stages and criteria

| Stage | Tag form | Required before tagging |
| --- | --- | --- |
| Research snapshot | `research-2026-12-01` | Privacy audit passes (`scripts/check_public_tree.py`), CI green, CHANGELOG entry, every claim in the README linked to a record |
| SDK preview | `sdk-v0.3.0-preview` | The above, plus the verdict measurements in [Phase 5 §1](../research/duplex-arch/results/2026-12-01-phase5.md) run on hardware with the SDK engine and reported in full, plus a device checklist run on at least one phone |
| SDK alpha | `sdk-v0.x.0-alpha` | The above on two or more phones and two earbud-side implementations, with the AAC and SBC results reported separately |
| SDK 1.0 | `sdk-v1.0.0` | Measured on an Overtooth-capable earbud (prototype or product), protocol frozen at a numbered version, public API reviewed |

The project owner decides each release. No release is published automatically by CI.

## Release notes format

```markdown
## <tag> · <date>

**Stage:** research snapshot | SDK preview | alpha | 1.0

### Verified on hardware
- <result> — <setup, runs> ([record](...))

### Verified on emulator or in software
- ...

### Changed
- ...

### Known issues
- ...

### Not verified
- <what this release does not claim>
```

Keep the four evidence headings even when a section is empty, and write "none" rather than dropping it.
