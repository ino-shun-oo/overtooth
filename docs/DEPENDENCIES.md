# License and provenance review

Original Overtooth code and documentation are licensed under [Apache License 2.0](../LICENSE). Obtain third-party tools and dependencies from their upstream distributors under their respective licenses. This repository distributes source and research summaries.

## Lead experiment tools

| Dependency | Scope | Upstream license |
| --- | --- | --- |
| Bumble 0.0.236 | Direct host and controller tools | [Apache-2.0](https://pypi.org/project/bumble/0.0.236/) |
| PyAV 19.0.2 | SBC generation and self-test | [BSD-3-Clause for PyAV source](https://github.com/PyAV-Org/PyAV/blob/master/LICENSE.txt). The tested Windows wheel reports LGPL-3.0-or-later for its bundled libavcodec. Inspect the complete FFmpeg build, dependencies, and notices before redistributing a wheel. [FFmpeg legal notes](https://ffmpeg.org/legal.html) |
| NumPy 2.5.5 | Signal generation and analysis | [BSD-3-Clause for NumPy source](https://github.com/numpy/numpy/blob/main/LICENSE.txt). Included runtime libraries and notices vary by wheel. [PyPI release](https://pypi.org/project/numpy/2.5.5/) |
| python-libusb1 3.4.0 | Direct USB transport and an in-process workaround for ISO packet handling | [LGPL-2.1-or-later](https://github.com/vpelletier/python-libusb1). The project records describe the replacement routine as independently written. |
| libusb-package 1.0.26.4 | Bumble's default USB package | [Apache-2.0 for the packaging code](https://github.com/pyocd/libusb-package/blob/main/LICENSE). Bundled [libusb](https://github.com/libusb/libusb/blob/master/COPYING) is LGPL-2.1-or-later. |
| sounddevice and PortAudio | Baseline, recording, and split prototypes | [MIT for sounddevice](https://github.com/spatialaudio/python-sounddevice/blob/master/LICENSE), [permissive MIT-style license for PortAudio](https://github.com/PortAudio/portaudio/blob/master/LICENSE.txt). Inspect the selected wheel for third-party notices before redistribution. |
| Pycaw and comtypes | Windows audio endpoint reporting | [MIT for Pycaw](https://github.com/AndreMiras/pycaw/blob/main/LICENSE) and [MIT for comtypes](https://github.com/enthought/comtypes/blob/main/LICENSE.txt). |
| Zadig / libwdi | Optional WinUSB driver installation | [GPL-3.0 upstream](https://github.com/pbatard/libwdi/blob/master/COPYING). Obtain the tool from its [official site](https://zadig.akeo.ie/). |

The resolved hardware-free environment is recorded in [requirements/selftest.txt](../requirements/selftest.txt). Source-level licenses for its Python transitives include BSD variants for Click, pyserial, pyserial-asyncio, PyUSB, prompt-toolkit, wcwidth, websockets, and pycparser. platformdirs and pyee are MIT, cffi is MIT-0, importlib-resources is Apache-2.0, typing-extensions is PSF-2.0, and cryptography offers Apache-2.0 or BSD-3-Clause. Binary redistribution would require reviewing the selected artifacts, their native libraries, and their notices. [cryptography license](https://github.com/pyca/cryptography/blob/main/LICENSE) · [PyUSB license](https://github.com/pyusb/pyusb/blob/master/LICENSE) · [wcwidth license](https://github.com/jquast/wcwidth/blob/master/LICENSE)

## Wristband exploration

The original wristband client adapts communication and authentication code from Gadgetbridge. The AstroBox protobuf definitions used to build the local descriptor also come from an upstream repository with an AGPL-3.0 license. The exact source revisions and the descriptor's provenance require confirmation. The public repository includes aggregate findings for the wristband experiments. Any later source import needs a file-level provenance and license decision that preserves upstream terms. The Apache license text does not grant rights to the AGPL-derived material. [Gadgetbridge licensing](https://github.com/Freeyourgadget/Gadgetbridge/blob/master/README.md#code-licenses) · [AstroBox upstream license](https://github.com/AstralSightStudios/AstroBox-NG-Module-Pb/blob/main/LICENSE) · [GNU license compatibility](https://www.gnu.org/licenses/license-compatibility.html)

The exploratory client imports [Bleak (MIT)](https://github.com/hbldh/bleak/blob/develop/LICENSE), [cryptography (Apache-2.0 or BSD-3-Clause)](https://github.com/pyca/cryptography/blob/main/LICENSE), and [Protocol Buffers (BSD-3-Clause)](https://github.com/protocolbuffers/protobuf/blob/main/LICENSE). The vendor firmware, installers, and compiled descriptors remain outside the public snapshot.
