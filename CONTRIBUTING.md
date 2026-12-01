# Contributing

Thanks for looking at Overtooth. English is the primary language for issues, pull requests and the maintained docs. Japanese is welcome, and the original experiment records are in Japanese. Add a short English summary to new results when you can.

## Ways to help

| You want to | Start here |
| --- | --- |
| Report a bug in a tool, the SDK or the docs | [Bug report](https://github.com/ino-shun-oo/overtooth/issues/new?template=bug.yml) |
| Propose a feature or design change | [Feature proposal](https://github.com/ino-shun-oo/overtooth/issues/new?template=feature.yml) |
| Replicate an experiment or propose one | [Experiment](https://github.com/ino-shun-oo/overtooth/issues/new?template=experiment.yml) |
| Report results on a device we have not tested | [Device report](https://github.com/ino-shun-oo/overtooth/issues/new?template=device.yml) |
| Report a vulnerability or exposed data | Privately, see [SECURITY.md](SECURITY.md) |

## Making a change

1. Open or comment on an issue first for anything larger than a small fix.
2. Work on a topic branch.
3. Run the checks that apply:
   - `python scripts/check_public_tree.py` (privacy audit, always)
   - `python scripts/check_links.py` (documentation links)
   - Python: the commands in [Getting started](docs/getting-started.md#1-without-hardware)
   - Android: `./gradlew :sdk-core:test` in `research/overtooth-android`, plus `python tools/api_check.py` if you touched the SDK's public API
4. Say in the pull request what you ran, and which checks need hardware you did not have.

CI runs the hardware-free checks on every push and pull request. Nothing that needs Bluetooth hardware runs in CI.

## Experiments and results

Record the date, hypothesis, controls, test signal, device models, software and firmware versions, condition order and repetition count. Report transport counters, decoded audio, listener responses and source inspection as separate evidence. Include failed, interrupted and invalid runs, and departures from the protocol.

Use the status words from [docs/README.md](docs/README.md#status-words): verified on hardware, verified on emulator, verified in software, implemented, untested, planned. Do not describe something as supported because it was implemented.

## Privacy and provenance

- Use device models and aggregate measurements in public records. Keep Bluetooth addresses, keys, serial numbers, recordings, captures and raw logs in the ignored `private/` folder.
- Review the staged diff and commit metadata before pushing.
- Cite the upstream source and exact revision for adapted code, and keep its license notices. New binary files (images, fonts, audio) need their origin and license recorded and a line in `scripts/reviewed_binaries.txt`.
- Test only equipment you have permission to test.

## Review

The maintainer reviews research claims, privacy, provenance and license scope. Keep the English and Japanese READMEs aligned when the project status changes.

By contributing you agree that your contribution is licensed under the [Apache License 2.0](LICENSE).
