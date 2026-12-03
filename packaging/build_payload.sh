#!/usr/bin/env bash
# Assemble the builder app's payload (app/src/main/assets/payload.pkg + payload-stamp + manifest.json).
#
#   bash packaging/build_payload.sh
#
# Inputs (env overrides):
#   NX2A_CACHE   nx2android's payload cache (the nixport rootfs + the .NET runtime tarballs)
#   S2ARM_REPO   the S2Arm checkout the packaging tools come from (git archive of HEAD)
#   S2A_ENGINE   the prebuilt engine dir (engine_template.py output: engine.apk + identity.json + engine.json)
#   S2A_FONTS    the shared fonts dir (*.bfttf)
#   PAYLOAD_BIN  prebuilt guest binaries: s2a-rewrite, nx_unpack/ (publish dir), zstd, xxd
#
# The payload layout (unpacked into the app's files dir by Env.rebuild):
#   rootfs/                 the nixport payload (patched glibc, Python 3.13, coreutils)
#   tool/toolchain/dotnet/  the .NET runtime (nx_unpack runs on it)
#   tool/pylibs/            the pinned Python packages (capstone, lz4, numpy, Pillow, zstandard, fonttools, pathops)
#   tool/s2a/               the S2Arm source tree (pack/, runtime/, android/tools, ...; no compat/tree)
#   tool/s2a-rewrite        the C rewriter (linux-arm64, prebuilt)
#   tool/nx_unpack/         nx_unpack publish dir (linux-arm64, framework-dependent)
#   tool/bin/               zstd, xxd (the rootfs has neither; both run on the rootfs's libraries)
#   tool/tools/             patch_interp.py, fix_globalization.py
#   s2a-engine/             the prebuilt engine (engine.apk, identity.json, engine.json)
#   s2a-fonts/              the shared fonts (*.bfttf)
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
ROOT=$PWD

NX2A_CACHE=${NX2A_CACHE:-${HOME}/mygitworks/nx2android/packaging/android-apk/.cache}
S2ARM_REPO=${S2ARM_REPO:-${HOME}/mygitworks/S2Arm}
S2A_ENGINE=${S2A_ENGINE:-/tmp/s2a-engine}
S2A_FONTS=${S2A_FONTS:-/tmp/s2a-fonts}
PAYLOAD_BIN=${PAYLOAD_BIN:-/tmp/s2a-payload-bin}
ASSETS=$ROOT/app/src/main/assets

PY_DEPS="capstone==5.0.7 lz4==4.4.5 numpy==2.4.2 Pillow==12.3.0 zstandard==0.25.0 fonttools==4.67.0 skia-pathops==0.9.2"

for f in "$NX2A_CACHE/payload-arm64.tar.gz" "$NX2A_CACHE/dotnet-sdk-10.0.403-linux-arm64.tar.gz" \
         "$S2A_ENGINE/engine.apk" "$S2A_ENGINE/identity.json" "$S2A_ENGINE/engine.json" \
         "$PAYLOAD_BIN/s2a-rewrite" "$PAYLOAD_BIN/nx_unpack/nx_unpack" "$PAYLOAD_BIN/zstd" "$PAYLOAD_BIN/xxd" "$PAYLOAD_BIN/xz"; do
    [[ -e $f ]] || { echo "missing input: $f" >&2; exit 1; }
done

work=$(mktemp -d /tmp/s2a-payload-build.XXXXXX)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/rootfs" "$work/tool/toolchain/dotnet" "$work/tool/pylibs" "$work/tool/s2a" \
         "$work/tool/bin" "$work/tool/tools" "$work/s2a-engine" "$work/s2a-fonts"

echo ">> rootfs"
tar xzf "$NX2A_CACHE/payload-arm64.tar.gz" -C "$work" rootfs-arm64.tar
tar xf "$work/rootfs-arm64.tar" -C "$work/rootfs"
rm "$work/rootfs-arm64.tar"

echo ">> dotnet SDK (the packaging checks dotnet_sdk(): a runtime alone is not enough)"
tar xzf "$NX2A_CACHE/dotnet-sdk-10.0.403-linux-arm64.tar.gz" -C "$work/tool/toolchain/dotnet"

echo ">> python libs (aarch64 / cp313 wheels)"
# shellcheck disable=SC2086
python3 -m pip install -q --target "$work/tool/pylibs" \
    --platform manylinux_2_28_aarch64 --platform manylinux_2_27_aarch64 \
    --platform manylinux_2_17_aarch64 --platform manylinux2014_aarch64 \
    --python-version 3.13 --implementation cp --abi cp313 --only-binary=:all: \
    $PY_DEPS

echo ">> S2Arm source (no compat/tree, no build)"
git -C "$S2ARM_REPO" archive HEAD pack runtime android tools launchers graphics translator services \
    | tar -x -C "$work/tool/s2a"

# the guest needs these to survive package.py's env sanitizing (BUILD_ENV_ALLOWED): the rootfs python
# cannot even start without LD_LIBRARY_PATH, make_pack needs the rewriter (S2A_REWRITER_C) and the
# pylibs (PYTHONPATH), shasum needs PERL5LIB. Patch only the payload's copy, not the checkout.
python3 - "$work/tool/s2a/pack/targets/android/package.py" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
marker = "    'SYSTEMROOT', 'WINDIR', 'COMSPEC', 'PATHEXT', 'TEMP', 'TMP', 'USERPROFILE', 'LOCALAPPDATA', 'APPDATA',\n"
add = ("    # the builder app's guest (no chroot): the rootfs python needs these to start at all\n"
       "    'LD_LIBRARY_PATH', 'PERL5LIB', 'PYTHONPATH', 'S2A_PY', 'S2A_PYTHON',\n"
       "    'S2A_REWRITER_C', 'S2A_NX_UNPACK', 'S2A_ANDROID_ENGINE', 'S2A_MEM_TOTAL_GB', 'S2A_MEM_AVAIL_MB',\n"
       "    'S2A_ANDROID_DEBUG_BUILD',\n")
assert marker in s, 'BUILD_ENV_ALLOWED marker not found'
assert add not in s
open(p, 'w', encoding='utf-8').write(s.replace(marker, add + marker, 1))
print('patched BUILD_ENV_ALLOWED for the guest')
PY

echo ">> guest binaries + engine + fonts"
cp "$PAYLOAD_BIN/s2a-rewrite" "$work/tool/s2a-rewrite"
cp -r "$PAYLOAD_BIN/nx_unpack" "$work/tool/nx_unpack"
cp "$PAYLOAD_BIN/zstd" "$PAYLOAD_BIN/xxd" "$PAYLOAD_BIN/xz" "$PAYLOAD_BIN/shasum" "$work/tool/bin/"
chmod 755 "$work/tool/bin/"* "$work/tool/s2a-rewrite" "$work/tool/nx_unpack/nx_unpack"
# Digest::SHA for the rootfs perl (the nixport rootfs has no Digest::SHA; shasum needs it)
mkdir -p "$work/tool/perl5/Digest" "$work/tool/perl5/auto/Digest/SHA"
cp "$PAYLOAD_BIN/perl5/Digest/SHA.pm" "$work/tool/perl5/Digest/"
cp "$PAYLOAD_BIN/perl5/auto/Digest/SHA/SHA.so" "$work/tool/perl5/auto/Digest/SHA/"
cp packaging/payload-tools/patch_interp.py packaging/payload-tools/fix_globalization.py \
   packaging/payload-tools/guest_fix.py "$work/tool/tools/"
# the launcher's prebuilt tools + engine snapshot (no git / dotnet build / make in the guest):
#   Binaries/Prepare/Tzdata  make_tzdata.sh's BUNDLED path (no zic compile)
#   Binaries/Prepare/romfs   romfs_index.sh's S2A_PREBUILT_TOOLS path (NativeAOT, no dotnet build)
#   engine.json              engine_snap() reads the git-object keys from it (no .git in the payload)
mkdir -p "$work/tool/s2a/Binaries/Prepare"
rm -rf "$work/tool/s2a/Binaries/Prepare/Tzdata" "$work/tool/s2a/Binaries/Prepare/romfs"
cp -R /tmp/s2a-prebuilt/Tzdata /tmp/s2a-prebuilt/romfs "$work/tool/s2a/Binaries/Prepare/"
# engine.json for engine_snap(): the git-object keys, computed here with the Mac's git (the payload has no .git)
STAGE_KEYS=$(
    cd "$S2ARM_REPO"
    for t in pack/stage_inputs/*.tsv; do
        st=$(basename "$t" .tsv)
        [ "$st" = equiv ] && continue
        k=$(bash -c "source pack/stage_keyfiles.sh; stage_files_key $st" 2>/dev/null) && printf '%s %s\n' "$st" "$k"
    done
)
python3 - "$S2ARM_REPO" "$STAGE_KEYS" > "$work/tool/s2a/engine.json" <<'PY'
import json, subprocess, sys
repo, stage_keys = sys.argv[1], sys.argv[2]
def rev(*args):
    return subprocess.run(["git", "-C", repo, "rev-parse", *args],
                          check=True, capture_output=True, text=True).stdout.split()
sfk = {}
for line in stage_keys.strip().splitlines():
    st, k = line.split()
    sfk[st] = k
print(json.dumps({
    "commit": rev("HEAD")[0],
    "scanTree": rev("HEAD:graphics/widen/scan")[0],
    "romfsIndexOids": rev("HEAD:services/S2A.Services/RomFsIndex.cs", "HEAD:services/romfs_index",
                          "HEAD:services/romfs_index.sh", "HEAD:compat/tree/Directory.Packages.props"),
    "stageFilesKeys": sfk,
}, indent=2))
PY
cp "$S2A_ENGINE/engine.apk" "$S2A_ENGINE/identity.json" "$S2A_ENGINE/engine.json" "$work/s2a-engine/"
cp "$S2A_FONTS"/*.bfttf "$work/s2a-fonts/"

echo ">> payload.pkg"
mkdir -p "$ASSETS"
rm -f "$ASSETS/payload.pkg"
COPYFILE_DISABLE=1 tar czf "$ASSETS/payload.pkg" -C "$work" rootfs tool s2a-engine s2a-fonts
shasum -a 256 "$ASSETS/payload.pkg" | awk '{print $1}' > "$ASSETS/payload-stamp"
bytes=$(du -sk "$work" | awk '{print $1 * 1024}')
printf '{"payload_bytes": %s}\n' "$bytes" > "$ASSETS/manifest.json"
echo "payload: $(du -m "$ASSETS/payload.pkg" | cut -f1) MB, unpacked $((bytes / 1048576)) MB, stamp $(cat "$ASSETS/payload-stamp")"
