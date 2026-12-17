<p align="center">
  <img src="assets/isung-logo.svg" alt="iSung Logo" width="126">
</p>

[![Get it on Orion Store](https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png)](https://rookieenough.github.io/Orion-Data/app/?id=isung)

# iSung

> If Sam won't sing, "i" will.

[Join our Discord Server!](https://discord.gg/cNSvKNkaMM)

**iSung** is a fork of [tiann/iDroid](https://github.com/tiann/iDroid) that runs an unmodified iOS system natively inside an ordinary Android app—no flashing, no root, and no CPU emulation.

### Project Focus
Built directly on top of iDroid's `ikernel` + `reims-vgpu`/`metal2vulkan` architecture, **iSung** focuses on:
- **iOS app compatibility:** Closing kernel, networking, entitlement, and framework gaps so more real-world `.ipa` apps launch and run reliably.
- **Performance & stability:** Reducing microstutters, frame-pacing stalls, and full-app/guest crashes.
- **Modern Samsung device optimization:** Tuning for modern Galaxy hardware (targeting **Galaxy S25+**, Snapdragon 8 Elite / Adreno 830, 120 Hz LTPO display, and One UI).

> **Work in progress.** Expect rough edges and missing features. iSung contains no Apple software: the app downloads the firmware directly from Apple's servers onto your device.

## How it works

Android phones and iPhones share the `arm64` architecture, so only the kernel is replaced:

- **`ikernel` plays XNU.** Every system call iOS makes is intercepted via `seccomp` and answered by `ikernel` (BSD calls, Mach IPC, IOKit, and more).
- **Real processes.** Each iOS process runs as a Linux process inside the app's sandbox, sharing kernel state through shared memory.
- **Metal on your GPU.** On supported GPUs, Metal is translated to Vulkan through [reims-vgpu](https://github.com/steelbrain/reims-vgpu) and `metal2vulkan`, with CPU rendering as fallback.
- **Hardware described, not emulated.** The display, touch, volume keys, speaker, and motion sensors are exposed directly to iOS as its own devices.

For technical details, see [docs/architecture.md](docs/architecture.md) and [gpu/README.md](gpu/README.md).

## Requirements

See [KNOWN-ISSUES.md](KNOWN-ISSUES.md) for upstream device and GPU compatibility notes.

| Requirement | Details |
| --- | --- |
| **Processor** | `arm64` with LSE atomics |
| **Kernel** | Linux 4.19+ without pointer authentication. With it, Linux 5.13+ or a kernel with PAC key control backported (e.g. Android 5.10 GKI). |
| **Memory** | 6 GB RAM minimum, 8 GB+ recommended (12 GB on Galaxy S25+) |
| **Free storage** | 50 GB free (less when using a local IPSW file) |
| **GPU** | Vulkan hardware rendering requires Android 11+ and a supported GPU (otherwise CPU fallback) |
| **Firmware** | iOS 27.2.1 for iPhone 14, downloaded from Apple's servers during setup (Apple's software, under Apple's license; complying with that license is up to you) |

## Documentation

| Document | Contents |
| --- | --- |
| [docs/building.md](docs/building.md) | Building from source, deploying from a computer, and host-side firmware setup |
| [docs/development.md](docs/development.md) | Running tests, `ikernel` options, remote panel/audio tools, and debugging |
| [docs/architecture.md](docs/architecture.md) | System internals, Android app details, host links, and repository layout |
| [gpu/README.md](gpu/README.md) | Hardware rendering, GPU build, tests, and frame-rate benchmarks |
| [docs/gpu/README.md](docs/gpu/README.md) | GPU engineering notes and driver workarounds |
| [KNOWN-ISSUES.md](KNOWN-ISSUES.md) | Known issues, device requirements, and GPU support status |
| [CONTRIBUTING.md](CONTRIBUTING.md) | Licensing rules, DCO sign-off, and clean-room policy |

## Legal

iSung is an independent fork of [tiann/iDroid](https://github.com/tiann/iDroid), not affiliated with or endorsed by Apple, Google, Samsung, or the upstream iDroid project. iOS and iPhone are trademarks of Apple Inc.; Android is a trademark of Google LLC; Samsung and Galaxy are trademarks of Samsung Electronics Co., Ltd.

This repository contains no firmware and no code of Apple's. `kernel/gen/` holds names of system calls and MIG routines taken from the tables in Apple's open-source XNU; `gpu/bundle/compat/` declares a few calls and records as those sources give them, and names one class of the firmware's IOGPU framework, for the link.

## License

iSung is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version ([LICENSE](LICENSE)).

Third-party components retain their own licenses:
- `gpu/patches/` and `gpu/bundle/compat/`: `GPL-2.0-or-later OR LGPL-3.0-or-later`.
- `tools/fwprep/aea/`: MIT ([LICENSE](tools/fwprep/aea/LICENSE)).
