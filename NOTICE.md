# NOTICE: the phone app's license

The nx2android phone app (the APK) is a combination of this project's own
code and of third-party components. This notice says which, and what the
app's license is. The repository's [NOTICE.md](../NOTICE.md) has the full
statement: the copyright holders, what the license covers, and the upstream
code this project continues.

## The license: GPL-3.0-or-later

The app is distributed under GPL-3.0-or-later, because that is the license of
the project's own code (see the repository's [LICENSE](../LICENSE)).

The app's native host carries no copyleft component beyond this repository's
own code: the frame-generation pass is MIT-licensed, so the host is still
covered by the repository's license alone. The third-party components the host
does use are permissive, and each one is listed in
[THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) with its license text beside
it — the Qualcomm SGSR upscaler's BSD-3-Clause text is at
`nxnative/dm/android/shaders/sgsr1.LICENSE`, and the frame-generation pass's MIT
text at `nxnative/dm/android/gfx_vk_lsfg-LICENSE.txt`.

## What the app ships besides its own code

- **Third-party components and their licenses**: [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md),
  the index of everything the app redistributes. The MIT components shipped as
  binaries carry their license text next to them, in
  `nxnative/dm/gfx/tools/dmsh_xlate_bin/NOTICE.md` and its `LICENSES/` folder.
- **Python modules** (lz4, capstone, pillow, fonttools, pyyaml, pycryptodome,
  backports.zstd) and **the .NET runtime**, fetched at build time into the
  app's payload.
- **GPU 驱动**（gpu-driver-select，拍板 D2）：StevenMXZ/Adreno-Tools-Drivers 的两个 Turnip v39
  zip（`Turnip_Gen8_V39.zip`、`Turnip_v27.0.0-R2.zip`），构建期按固定 release URL 下载（sha256
  钉在 app/build.gradle.kts）打进 assets，玩家在设置里一键安装到通用 App。Turnip 是 Mesa 的
  freedreno（turnip）Vulkan 驱动，**MIT 许可**，zip 再分发合规；来源与清单见
  `openspec/changes/gpu-driver-select/design.md`。上游仓库
  https://github.com/StevenMXZ/Adreno-Tools-Drivers 。
- **No game content**: the app ships no game files, no keys, no firmware and
  nothing extracted from them. It ports the player's own game files, which the
  player supplies.

## Lossless Scaling's `Lossless.dll`

The frame generation is not in this build, so nothing reads that file at run
time. It was proprietary and is not in this repository, not in any bundle and
not in the APK.
