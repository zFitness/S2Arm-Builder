# s2a-builder

**English** | [简体中文](README.zh.md)

[![build](https://github.com/zFitness/S2Arm-Builder/actions/workflows/build.yml/badge.svg)](https://github.com/zFitness/S2Arm-Builder/actions/workflows/build.yml)
![License](https://img.shields.io/badge/license-GPL--3.0--or--later-blue.svg)
![Platform](https://img.shields.io/badge/platform-Android%208.0%2B%20ARM64-green.svg)
![upstream](https://img.shields.io/badge/upstream%20pinned-S2Arm%20v0.7.1-orange.svg)
![BYOG](https://img.shields.io/badge/BYOG-bring%20your%20own%20games-ff69b4.svg)

**s2a-builder** (`com.s2arm.builder`) is a single-page Android app that carries the
[S2Arm](https://github.com/jhaizhou-ops/S2Arm) porting pipeline inside a `payload.pkg`,
so your phone or tablet can build and run Switch game ports **without a PC**.

- **Porting, not emulating**: game code is rewritten to ARM64 at build time and graphics go
  straight to Vulkan — there is no instruction-translation layer in the hot path at runtime.
- **No PC required**: extraction, rewriting, packaging and installing all happen on the device,
  inside a guest Linux environment the app unpacks and drives itself.
- **BYOG** (Bring Your Own Games): the app ships no game files, no keys, no firmware —
  it ports the player's own game files, which the player supplies.
- **Upstream read-only**: this repository continues S2Arm's Android line; the upstream engine
  repo is consumed read-only, pinned at v0.7.1, with all adaptation applied on the payload
  copy / this repo's packaging.

---

## Contents

- [📸 Screenshots](#-screenshots)
- [✨ Features](#-features)
- [🔧 How It Works](#-how-it-works)
- [📦 Building from Source](#-building-from-source)
- [📲 Install & Verify](#-install--verify)
- [📱 Device Requirements](#-device-requirements)
- [📚 Documentation](#-documentation)
- [⚖️ License & Boundaries](#️-license--boundaries)

## 📸 Screenshots

| Build — live log of an on-device one-click build (52s Android packaging, two-piece delivery) | Library — the universal app's cover wall, one card per game, tap to play |
|---|---|
| ![Build page](docs/images/screenshot-build.jpg) | ![Game library](docs/images/screenshot-library.jpg) |

## ✨ Features

| Feature | Description |
|---|---|
| 🎮 Game library wall | One card per game (cover / name / titleId / size); tap a card to launch |
| 📱 On-device one-click build | The oneclick pipeline runs in the guest environment, with live progress and visible logs; builds run in the background |
| 📦 Two-piece delivery | Universal app + `android-delivery/<program-id>/` (upstream 4b0f4c42 contract); builds don't export a player-visible APK by default |
| 🎛️ Bundled GPU drivers | Two Turnip v39 zips ship in assets (Gen8 mandatory + non-Gen8 Adreno coverage); one-tap install from settings |
| 🔌 Fully PC-less | Unpack → extract → rewrite → package → install, all on the device; `payload.pkg` carries the entire pipeline |

## 🔧 How It Works

The app itself is just a shell: at build time the whole porting pipeline is assembled into
`payload.pkg` (not committed), which is unpacked into the app's `files/` directory on first
cold start; from then on the app drives the S2Arm pipeline as guest processes.

```
payload.pkg (assembled by packaging/build_payload.sh, gitignored by convention)
  ├─ rootfs/                  nixport rootfs (patched glibc + Python 3.13 + coreutils;
  │                           desktop/GPU/codecs trimmed)
  ├─ tool/toolchain/dotnet/   .NET runtime (nx_unpack runs on it)
  ├─ tool/s2a/                S2Arm source tree (pack/ runtime/ android/tools …, pinned v0.7.1)
  ├─ tool/s2a/Binaries/…      prebuilt universal engine app + C rewriter + dsh_vklib +
  │                           extraction tool host
  ├─ tool/nx_unpack/          unpacker (linux-arm64)
  └─ s2a-fonts/               shared fonts (*.bfttf)
        │   first cold start · Env.rebuild unpacks
        ▼
app files/ dir ──► guest processes run the oneclick pipeline (live --events progress)
                       │
                       ▼
                 game enters the library · tap the card to play
```

Two deliberate details:

- **Pinned payload**: S2ARM_REF is pinned to a fixed commit (currently v0.7.1). The payload is
  a deterministic artifact of "one upstream snapshot + this repo's patches" — it never drifts
  with the working tree's HEAD.
- **targetSdk = 28 is deliberate**: SDK 29 and later enforce W^X for app data, which would
  block the guest's native programs; `minSdk = 26` (Android 8.0+).

## 📦 Building from Source

The build chain is three steps, in order (conventions detailed in [AGENTS.md](AGENTS.md)):

**1. Build the engine** (upstream S2Arm repo, read-only output):

```bash
cd ~/mygitworks/S2Arm && \
JAVA_HOME=~/Library/Java/JavaVirtualMachines/jbr-17.0.14/Contents/Home \
/tmp/s2a-venv/bin/python android/tools/engine_template.py --out /tmp/s2a-engine
```

> ⚠️ **Two environment pitfalls**
> - The JDK must be Android Studio's JBR 17 (the `JAVA_HOME` above); sdkman's Graal JDK 17
>   hangs at `JdkImageTransform` during jlink.
> - Python must be the Pillow-equipped `/tmp/s2a-venv/bin/python`; system python3 has no PIL,
>   and PEP 668 blocks installing into it.

**2. Assemble the payload** (this repo):

```bash
cd ~/mygitworks/s2a-builder && \
PATH=/tmp/s2a-venv/bin:$PATH bash packaging/build_payload.sh
```

Input cache locations can be overridden via environment variables (`NX2A_CACHE` / `S2ARM_REPO`
/ `S2A_ENGINE` / `S2A_FONTS` / `PAYLOAD_BIN` etc. — see the
[script header comments](packaging/build_payload.sh)).

**3. Build the builder APK**:

```bash
JAVA_HOME=<JBR-17> ./gradlew assembleDebug
```

There is also a five-stage cloud CI pipeline (provision → engine → payload → app → publish),
triggered manually: see [build.yml](.github/workflows/build.yml).

## 📲 Install & Verify

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

- **Cold start once** after installing, so the payload re-unpacks.
- Under `adb shell run-as com.s2arm.builder`, check that the commit recorded in
  `files/tool/s2a/engine.json` matches the pinned commit.
- **Package rename**: applicationId migrated from `com.s2a.builder` to `com.s2arm.builder`
  on 2026-12-05 (old package data is not migrated; the two packages are mutually exclusive).
  On upgraded devices, `adb uninstall com.s2a.builder` before installing the new package.
  The internal legacy package name `com.nx.android` is unaffected.

## 📱 Device Requirements

| Item | Requirement |
|---|---|
| OS | Android 8.0+ (minSdk 26), ARM64 |
| GPU | Adreno (bundled Turnip drivers cover Gen8 and non-Gen8) |
| Storage | Payload unpack + game itself; 20 GB+ recommended |
| Tested on | Redmi manet (SM8650, MIUI Android 16) · Lenovo Y700 (SM8750, root/KernelSU available) |

> On MIUI devices, adb installs require turning off `verifier_verify_adb_installs`
> (MIUI's adb install verification).

## 📚 Documentation

| Document | Contents |
|---|---|
| [docs/踩坑记录.md](docs/踩坑记录.md) | The full troubleshooting log — tablet bring-up, CI bring-up (twelve first-run iterations), and on-device app iterations; each entry follows symptom → root cause → fix |
| [docs/发布.md](docs/发布.md) | How to cut a release: signing identity (machine debug key), key backup, local signed build, GitHub Release |
| [NOTICE.md](NOTICE.md) | License statement and the third-party component list (including the bundled Turnip GPU drivers' source and license) |
| [AGENTS.md](AGENTS.md) | Build chain quick reference and hard constraints |

## ⚖️ License & Boundaries

- **License**: GPL-3.0-or-later, statement in [NOTICE.md](NOTICE.md); the bundled GPU driver
  (Turnip, Mesa freedreno) is MIT, and the zip redistribution is compliant.
- **No game content**: the app ships no game files, keys, firmware, or anything extracted
  from them — it ports only the player's own game files (BYOG).
- **Upstream read-only**: the S2Arm engine repo is consumed read-only; all adaptation lands
  on the payload copy / this repo's packaging, never touching any upstream file.
- **Player boundaries respected**: game packages (`org.s2arm.game.*`) and user source files
  (.nsp/.xci) are never touched; unimplemented engine services always report red,
  never silently fall back.
