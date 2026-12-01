# Portable earbud audio architecture

## Scope

The first reference device is Redmi Buds 6 Lite. Its stock firmware and its supported development interfaces determine which experiments can run on that product. ESP32 and the host simulator are independently useful targets. The same PCM core will run on each target where a supported adapter is available.

| Layer | Responsibility | Boundary |
| --- | --- | --- |
| PCM core | Stereo rate conversion, mixing, mic filtering, fixed-size blocks | Portable C, memory supplied by caller, no device or Bluetooth dependencies |
| Transport control | Stream epochs, deadlines, queue depth, clock adaptation and link events | Normalized PCM blocks and source timestamps. The backend can group uplink PCM at the negotiated cadence before encoding |
| HAL | PCM capture/playback, monotonic time, uplink delivery, explicit capability reporting | A synchronous callback table for initial verification. Device drivers own DMA and threading |
| SoC backend | Codec/DMA configuration, Bluetooth SDK callbacks and runtime capability probes | Separate implementations for host simulation, the ESP32 reference bench and future documented SoCs |
| Device profile | Product/board revision, expected SoC, approved programming paths and known limits | Declarative data. Unknown or unsupported capabilities remain explicit |
| Host plugin | Adds profile declarations without changing the C core | Explicitly supplied data manifests. Reported capabilities only become eligible after the corresponding backend probe |

## Compatibility contract

A model name and a Bluetooth version describe identity. A working transport, a confirmed codec route, independently scheduled playback/capture and a verified microphone format are separate capabilities. Public support claims require recorded model, board/firmware revision and evidence for each tested combination. A simulator proves the behavior of the provided model. Treat unverified capabilities as unavailable when planning a hardware experiment.

The next reference test is a predictable stereo signal and independent mic stimulus. Add the Bluetooth link after the wired route and clocking are verified on a supported board. Keep the production device's custom-write and recovery decisions separate from the end-to-end PCM proof.

The [prior findings](README.md) record the board photo evidence, vendor documents, approved development-board boot path and unresolved production-device recovery.

## Profile plugins

The host registry loads the built-in profiles and explicitly supplied TOML plugins. A profile declares the product-model identifier, SoC, HAL backend, revisions, expected capabilities and documented update path. Identifier collisions and invalid manifests are errors. A new backend implements the same C HAL. A profile alone grants no device functionality.

The offline assessor compares profile declarations with a probe report carrying exact identity, a revision and independently observed capability flags. For example, A2DP and HFP present on their own do not establish concurrent PCM, and a model with an unknown revision or contradictory SoC is left unverified. Synthetic evidence can qualify the virtual workflow only. Run the included sample from the research directory:

```text
python device_profiles.py --probe fixtures/virtual-duplex.toml
python test_profiles.py -v
```

For a new model, supply a TOML manifest with the same fields as the built-in profiles using `--plugin PATH`. The physical backend is responsible for translating real SDK and codec probes into a report. Opening stock Redmi firmware for modification is outside this tooling.
