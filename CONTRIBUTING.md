# Contributing

English is the primary language for public discussion and repository documentation. Japanese contributions and original experiment notes are welcome. Include a short English summary with new experiment results when practical.

## Start a change

- Discuss a proposed experiment or change to the research layout in an issue. Use a topic branch or a separate worktree so ongoing experiments can continue.
- For changes to the tools, run the [hardware-free checks](docs/REPRODUCIBILITY.md) from a Python 3.13 virtual environment. Report what you ran and any checks that require hardware.
- Cite the upstream source and exact revision for adapted code. Include the original notices and applicable license terms with any proposed import.
- Keep the English and Japanese root READMEs aligned when changing the research status.

## Submit an experiment

Record the date, hypothesis, controls, test signal, device models, software and firmware versions, condition order, and repetition count. Report host counters, decoded microphone audio, listener responses, device declarations, and source inspection as separate evidence. Include failures, incomplete runs, departures from the protocol, and unresolved interpretations.

Use device models and aggregate measurements in public records. Keep Bluetooth addresses, keys, device serial numbers, recordings, capture files, and raw logs in local ignored storage. Review the staged diff and commit metadata before sharing a branch. Follow the [security policy](SECURITY.md) if private material has already been exposed.

## Submit a pull request

Describe the change, link the evidence or related issue, and summarize the checks performed. The maintainer reviews the research claims, privacy, provenance, and license scope. Use equipment and recordings you have permission to test and share.
