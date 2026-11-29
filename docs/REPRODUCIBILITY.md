# Reproduction guide

## Hardware-free check

From the repository root on Windows with Python 3.13:

```powershell
py -3.13 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements/selftest.txt
.\.venv\Scripts\python.exe -m pip check
.\.venv\Scripts\python.exe research/a2dp-mic/tools/dual_link.py --selftest
```

On Linux or macOS, use `python3.13 -m venv .venv` and `.venv/bin/python` for the remaining commands. The initial dependency set was resolved on Windows.

The self-test generates SBC frames, checks frame looping and left/right tone separation, and detects two synthetic microphone bursts. It uses no controller, headset, pairing, or recordings. GitHub Actions runs it on Windows and also compiles the Python tools.

## Hardware follow-up

The reported setup used Windows 11, Python 3.13, Bumble 0.0.236, Redmi Buds 6 Lite, and a Realtek Bluetooth/Wi-Fi USB controller (VID:PID `0BDA:C820`). The [original experiment plan](../research/a2dp-mic/docs/experiments.md) describes the controls and the driver restoration procedure. Follow the corrections in the [direct-host result](../research/a2dp-mic/results/2026-11-29-policy-free-host.md#実験環境で見つかった問題と対処) where setup instructions differ. In the reported successful setup, the controller's Wi-Fi function was enabled and the built-in controller firmware was used. Changing the controller driver can temporarily remove Windows Bluetooth access and require re-pairing.

For the optional Windows tools, run `python -m pip install sounddevice pycaw comtypes` inside the virtual environment.

The Windows baseline and recording tools also use `sounddevice`. The baseline uses `pycaw` and `comtypes` for Windows endpoint reporting. The optional two-device prototype expects Android platform-tools with `adb` on the PATH or set via the local `OVERTOOTH_ADB` environment variable. The original baseline uses Windows endpoint names that include the tested headset and Japanese localization. The exact optional dependency versions in the original runs are unrecorded. An import-only check used sounddevice 0.5.6, Pycaw 20260927, and comtypes 1.5.0.

The direct-host experiment reads the local headset address from `private/a2dp-mic/target.txt`. Keep local addresses and captures under `private/`. Bumble's default JSON keystore holds pairing material in the user's application data outside the checkout. Keep any copies private. Store redirected console output there too, especially when running the registry or controller diagnostics. Publish only sanitized, aggregate results. A hardware replication should document repeated controls, controller/firmware versions, and listening and transport measurements separately.
