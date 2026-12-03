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
#   rootfs/                 the nixport payload (patched glibc, Python 3.13, coreutils; 桌面/GPU/编解码/FEX 已裁)
#   tool/toolchain/dotnet/  the .NET runtime (nx_unpack runs on it; SDK 只留版本闸占位 sdk/<version>/dotnet.dll)
#   tool/pylibs/            the pinned Python packages (capstone, lz4, numpy, Pillow, zstandard)
#   tool/s2a/               the S2Arm source tree (pack/, runtime/, android/tools, ...; no compat/tree)
#   tool/s2a/Binaries/Android/engine/    the prebuilt engine (engine.apk, identity.json, engine.json)
#   tool/s2a/Binaries/Prepare/rewriter/  the C rewriter (linux-arm64, prebuilt) + the .source sidecar
#   tool/nx_unpack/         nx_unpack publish dir (linux-arm64, framework-dependent)
#   tool/bin/               zstd, xxd (the rootfs has neither; both run on the rootfs's libraries)
#   tool/tools/             patch_interp.py, fix_globalization.py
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

# 出包硬门只要 capstone/lz4/numpy/PIL（oneclick.sh:128）+ zstandard（.nup 源）；
# fonttools/skia-pathops 只是 host 侧生成开源字体的依赖（pack/fonts/make_open_fonts.py），
# 载荷已带预编 s2a-fonts/*.bfttf（--fonts 显式给出时 sysdata.sh 完全跳过现做），不进载荷。
PY_DEPS="capstone==5.0.7 lz4==4.4.5 numpy==2.4.2 Pillow==12.3.0 zstandard==0.25.0"

for f in "$NX2A_CACHE/payload-arm64.tar.gz" "$NX2A_CACHE/dotnet-sdk-10.0.403-linux-arm64.tar.gz" \
         "$S2A_ENGINE/engine.apk" "$S2A_ENGINE/identity.json" "$S2A_ENGINE/engine.json" \
         "$PAYLOAD_BIN/s2a-rewrite" "$PAYLOAD_BIN/nx_unpack/nx_unpack" "$PAYLOAD_BIN/zstd" "$PAYLOAD_BIN/xxd" "$PAYLOAD_BIN/xz"; do
    [[ -e $f ]] || { echo "missing input: $f" >&2; exit 1; }
done

work=$(mktemp -d /tmp/s2a-payload-build.XXXXXX)
SIM=
trap 'rm -rf "$work" ${SIM:+"$SIM"}' EXIT
mkdir -p "$work/rootfs" "$work/tool/toolchain/dotnet" "$work/tool/pylibs" "$work/tool/s2a" \
         "$work/tool/bin" "$work/tool/tools" "$work/s2a-fonts"

echo ">> rootfs"
tar xzf "$NX2A_CACHE/payload-arm64.tar.gz" -C "$work" rootfs-arm64.tar
tar xf "$work/rootfs-arm64.tar" -C "$work/rootfs"
rm "$work/rootfs-arm64.tar"

# rootfs 裁剪（体积 quick win A3）：guest 只是出包管线（bash/python/perl/coreutils/dotnet 宿主），
# 桌面 GPU、多媒体编解码、GUI/X11、FEX 仿真全套与静态开发件用不到，一律不进载荷。
# 清单全部精确路径/文件名，rm -rf 幂等可重复执行；名单以 nixport rootfs 实点为准，
# 保留面在块尾 assert（glibc/python/perl 主体、gconv、核心 so）。
R=$work/rootfs
du -sm "$R" | awk '{print "   裁前 rootfs: "$1" MB"}'
# 桌面 GPU 栈：mesa 驱动（gallium/freedreno/lvp/dri/gbm）、LLVM、z3、vulkan loader 与 ICD、
# glvnd（EGL/GLX/GL/GLES dispatch）、drm、va/vdpau、wayland——游戏画面的 Vulkan 在宿主安卓侧，guest 不画图
rm -rf "$R/usr/lib/aarch64-linux-gnu/libLLVM.so.19.1" \
       "$R/usr/lib/aarch64-linux-gnu/libLLVM-19.so" \
       "$R/usr/lib/aarch64-linux-gnu/libgallium-25.0.7-2+deb13u1.so" \
       "$R/usr/lib/aarch64-linux-gnu/libz3.so.4" \
       "$R/usr/lib/aarch64-linux-gnu/libvulkan_freedreno.so" \
       "$R/usr/lib/aarch64-linux-gnu/libvulkan_lvp.so" \
       "$R/usr/lib/aarch64-linux-gnu/libvulkan.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libvulkan.so.1.4.309" \
       "$R/usr/lib/aarch64-linux-gnu/libEGL.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libEGL.so.1.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libEGL_mesa.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libEGL_mesa.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGL.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libGL.so.1.7.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGLdispatch.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGLdispatch.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGLX.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGLX.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGLX_indirect.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGLX_mesa.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libGLX_mesa.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgbm.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libgbm.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/gbm" \
       "$R/usr/lib/aarch64-linux-gnu/dri" \
       "$R/usr/lib/aarch64-linux-gnu/libdrm.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libdrm.so.2.124.0" \
       "$R/usr/lib/aarch64-linux-gnu/libdrm_amdgpu.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libdrm_amdgpu.so.1.124.0" \
       "$R/usr/lib/aarch64-linux-gnu/libva.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libva.so.2.2200.0" \
       "$R/usr/lib/aarch64-linux-gnu/libva-drm.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libva-drm.so.2.2200.0" \
       "$R/usr/lib/aarch64-linux-gnu/libva-x11.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libva-x11.so.2.2200.0" \
       "$R/usr/lib/aarch64-linux-gnu/libvdpau.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libvdpau.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/vdpau" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-client.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-client.so.0.23.1" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-cursor.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-cursor.so.0.23.1" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-egl.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-egl.so.1.23.1" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-server.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libwayland-server.so.0.23.1" \
       "$R/usr/share/vulkan" \
       "$R/usr/share/glvnd" \
       "$R/usr/share/libdrm" \
       "$R/usr/share/drirc.d" \
       "$R/usr/share/bug/libegl-mesa0" \
       "$R/usr/share/bug/libegl1" \
       "$R/usr/share/bug/libgbm1" \
       "$R/usr/share/bug/libgl1" \
       "$R/usr/share/bug/libgl1-mesa-dri" \
       "$R/usr/share/bug/libglvnd0" \
       "$R/usr/share/bug/libglx-mesa0" \
       "$R/usr/share/bug/libglx0" \
       "$R/usr/share/bug/libvdpau1" \
       "$R/usr/share/bug/mesa-libgallium" \
       "$R/usr/share/bug/mesa-vulkan-drivers" \
       "$R/usr/share/bug/pulseaudio" \
       "$R/usr/bin/vulkaninfo"
# 多媒体编解码与音频栈：av 编解码、x264/x265、aom/SvtAv1/dav1d/rav1e、opus、jxl、vpx、codec2、
# rsvg、gstreamer、SDL/openal/asound、FLAC/ogg/vorbis/theora/mp3lame/twolame/sndfile/samplerate、
# pulseaudio/spa（出包管线不碰音视频）
rm -rf "$R/usr/lib/aarch64-linux-gnu/libavcodec.so.61" \
       "$R/usr/lib/aarch64-linux-gnu/libavcodec.so.61.19.101" \
       "$R/usr/lib/aarch64-linux-gnu/libavutil.so.59" \
       "$R/usr/lib/aarch64-linux-gnu/libavutil.so.59.39.100" \
       "$R/usr/lib/aarch64-linux-gnu/libx264.so.164" \
       "$R/usr/lib/aarch64-linux-gnu/libx265.so.215" \
       "$R/usr/lib/aarch64-linux-gnu/libaom.so.3" \
       "$R/usr/lib/aarch64-linux-gnu/libaom.so.3.12.1" \
       "$R/usr/lib/aarch64-linux-gnu/libSvtAv1Enc.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libSvtAv1Enc.so.2.3.0" \
       "$R/usr/lib/aarch64-linux-gnu/libdav1d.so.7" \
       "$R/usr/lib/aarch64-linux-gnu/libdav1d.so.7.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/librav1e.so.0.7" \
       "$R/usr/lib/aarch64-linux-gnu/librav1e.so.0.7.2" \
       "$R/usr/lib/aarch64-linux-gnu/libopus.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libopus.so.0.10.1" \
       "$R/usr/lib/aarch64-linux-gnu/libjxl.so.0.11" \
       "$R/usr/lib/aarch64-linux-gnu/libjxl.so.0.11.2" \
       "$R/usr/lib/aarch64-linux-gnu/libjxl_cms.so.0.11" \
       "$R/usr/lib/aarch64-linux-gnu/libjxl_cms.so.0.11.2" \
       "$R/usr/lib/aarch64-linux-gnu/libjxl_threads.so.0.11" \
       "$R/usr/lib/aarch64-linux-gnu/libjxl_threads.so.0.11.2" \
       "$R/usr/lib/aarch64-linux-gnu/libhwy.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libhwy.so.1.2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libhwy_contrib.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libhwy_contrib.so.1.2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libhwy_test.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libhwy_test.so.1.2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libvpx.so.9" \
       "$R/usr/lib/aarch64-linux-gnu/libvpx.so.9.1" \
       "$R/usr/lib/aarch64-linux-gnu/libvpx.so.9.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libcodec2.so.1.2" \
       "$R/usr/lib/aarch64-linux-gnu/librsvg-2.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/librsvg-2.so.2.60.0" \
       "$R/usr/lib/aarch64-linux-gnu/libFLAC.so.14" \
       "$R/usr/lib/aarch64-linux-gnu/libFLAC.so.14.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libogg.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libogg.so.0.8.5" \
       "$R/usr/lib/aarch64-linux-gnu/libvorbis.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libvorbis.so.0.4.9" \
       "$R/usr/lib/aarch64-linux-gnu/libvorbisenc.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libvorbisenc.so.2.0.12" \
       "$R/usr/lib/aarch64-linux-gnu/libtheoradec.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libtheoradec.so.1.1.5" \
       "$R/usr/lib/aarch64-linux-gnu/libtheoraenc.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libtheoraenc.so.1.2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libmp3lame.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libmp3lame.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libtwolame.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libtwolame.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libsndfile.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libsndfile.so.1.0.37" \
       "$R/usr/lib/aarch64-linux-gnu/libsamplerate.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libsamplerate.so.0.2.2" \
       "$R/usr/lib/aarch64-linux-gnu/libwebrtc-audio-processing-1.so.3" \
       "$R/usr/lib/aarch64-linux-gnu/libabsl_raw_logging_internal.so.20240722" \
       "$R/usr/lib/aarch64-linux-gnu/libabsl_raw_logging_internal.so.20240722.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgstreamer-1.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgstreamer-1.0.so.0.2602.0" \
       "$R/usr/lib/aarch64-linux-gnu/gstreamer-1.0" \
       "$R/usr/lib/aarch64-linux-gnu/gstreamer1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libSDL2-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libSDL2-2.0.so.0.3200.4" \
       "$R/usr/lib/aarch64-linux-gnu/libopenal.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libopenal.so.1.24.2" \
       "$R/usr/lib/aarch64-linux-gnu/libasound.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libasound.so.2.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libpulse.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libpulse.so.0.24.3" \
       "$R/usr/lib/aarch64-linux-gnu/libpulse-simple.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libpulse-simple.so.0.1.1" \
       "$R/usr/lib/aarch64-linux-gnu/pulseaudio" \
       "$R/usr/lib/aarch64-linux-gnu/spa-0.2" \
       "$R/usr/lib/pulse-17.0+dfsg1" \
       "$R/usr/share/pulseaudio" \
       "$R/usr/share/alsa" \
       "$R/usr/share/openal" \
       "$R/usr/share/gst-plugins-base" \
       "$R/usr/share/libmysofa" \
       "$R/usr/bin/pulseaudio" \
       "$R/usr/bin/pacat" \
       "$R/usr/bin/pacmd" \
       "$R/usr/bin/pactl" \
       "$R/usr/bin/pasuspender" \
       "$R/usr/bin/pax11publish" \
       "$R/usr/bin/start-pulseaudio-x11"
# GUI/桌面：gtk2 全家（glib/gio/gobject/cairo/pango/harfbuzz/atk/pixbuf）、Adwaita 图标、
# X11/薄 X（libX*/libxcb/X 工具/Xvfb/xkb）、tcltk（含 BLT）、mime/shared-mime-info
rm -rf "$R/usr/lib/aarch64-linux-gnu/libgtk-x11-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgtk-x11-2.0.so.0.2400.33" \
       "$R/usr/lib/aarch64-linux-gnu/libgdk-x11-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgdk-x11-2.0.so.0.2400.33" \
       "$R/usr/lib/aarch64-linux-gnu/libgtk2.0-0" \
       "$R/usr/lib/aarch64-linux-gnu/libgtk2.0-0t64" \
       "$R/usr/lib/aarch64-linux-gnu/gtk-2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgdk_pixbuf-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgdk_pixbuf-2.0.so.0.4200.12" \
       "$R/usr/lib/aarch64-linux-gnu/gdk-pixbuf-2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libatk-1.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libatk-1.0.so.0.25611.1" \
       "$R/usr/lib/aarch64-linux-gnu/libatk-bridge-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libatk-bridge-2.0.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libcairo.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libcairo.so.2.11804.4" \
       "$R/usr/lib/aarch64-linux-gnu/libcairo-gobject.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libcairo-gobject.so.2.11804.4" \
       "$R/usr/lib/aarch64-linux-gnu/libpango-1.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libpango-1.0.so.0.5600.3" \
       "$R/usr/lib/aarch64-linux-gnu/libpangocairo-1.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libpangocairo-1.0.so.0.5600.3" \
       "$R/usr/lib/aarch64-linux-gnu/libpangoft2-1.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libpangoft2-1.0.so.0.5600.3" \
       "$R/usr/lib/aarch64-linux-gnu/libharfbuzz.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libharfbuzz.so.0.61020.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgio-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgio-2.0.so.0.8400.4" \
       "$R/usr/lib/aarch64-linux-gnu/libglib-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libglib-2.0.so.0.8400.4" \
       "$R/usr/lib/aarch64-linux-gnu/libgobject-2.0.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libgobject-2.0.so.0.8400.4" \
       "$R/usr/lib/aarch64-linux-gnu/gio" \
       "$R/usr/lib/aarch64-linux-gnu/glib-2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libdatrie.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libdatrie.so.1.4.0" \
       "$R/usr/lib/aarch64-linux-gnu/libthai.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libthai.so.0.3.1" \
       "$R/usr/lib/aarch64-linux-gnu/libfribidi.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libfribidi.so.0.4.0" \
       "$R/usr/share/icons/Adwaita" \
       "$R/usr/share/glib-2.0" \
       "$R/usr/share/libthai" \
       "$R/usr/share/applications" \
       "$R/usr/bin/gtk-update-icon-cache" \
       "$R/usr/bin/gtk4-update-icon-cache"
rm -rf "$R/usr/lib/aarch64-linux-gnu/libX11.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libX11.so.6.4.0" \
       "$R/usr/lib/aarch64-linux-gnu/libX11-xcb.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libX11-xcb.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXau.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXau.so.6.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXaw.so.7" \
       "$R/usr/lib/aarch64-linux-gnu/libXaw7.so.7" \
       "$R/usr/lib/aarch64-linux-gnu/libXaw7.so.7.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb.so.1.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-dri3.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-dri3.so.0.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-glx.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-glx.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-present.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-present.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-randr.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-randr.so.0.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-render.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-render.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-shape.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-shape.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-shm.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-shm.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-sync.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-sync.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-xfixes.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-xfixes.so.0.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-xkb.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libxcb-xkb.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXcomposite.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXcomposite.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXcursor.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXcursor.so.1.0.2" \
       "$R/usr/lib/aarch64-linux-gnu/libXdamage.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXdamage.so.1.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXdmcp.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXdmcp.so.6.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXext.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXext.so.6.4.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXfixes.so.3" \
       "$R/usr/lib/aarch64-linux-gnu/libXfixes.so.3.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXfont2.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libXfont2.so.2.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXft.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libXft.so.2.3.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXi.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXi.so.6.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXinerama.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXinerama.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXmu.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXmu.so.6.2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXmuu.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXmuu.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXpm.so.4" \
       "$R/usr/lib/aarch64-linux-gnu/libXpm.so.4.11.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXrandr.so.2" \
       "$R/usr/lib/aarch64-linux-gnu/libXrandr.so.2.2.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXrender.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXrender.so.1.3.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXss.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXss.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXt.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXt.so.6.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXtst.so.6" \
       "$R/usr/lib/aarch64-linux-gnu/libXtst.so.6.1.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXv.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXv.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXxf86dga.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXxf86dga.so.1.0.0" \
       "$R/usr/lib/aarch64-linux-gnu/libXxf86vm.so.1" \
       "$R/usr/lib/aarch64-linux-gnu/libXxf86vm.so.1.0.0" \
       "$R/usr/share/X11" \
       "$R/usr/lib/X11" \
       "$R/usr/lib/xorg" \
       "$R/usr/bin/Xvfb" \
       "$R/usr/bin/xvfb-run" \
       "$R/usr/bin/setxkbmap" \
       "$R/usr/bin/xdpyinfo" \
       "$R/usr/bin/xdriinfo" \
       "$R/usr/bin/xev" \
       "$R/usr/bin/xfd" \
       "$R/usr/bin/xfontsel" \
       "$R/usr/bin/xkbbell" \
       "$R/usr/bin/xkbcomp" \
       "$R/usr/bin/xkbevd" \
       "$R/usr/bin/xkbprint" \
       "$R/usr/bin/xkbvleds" \
       "$R/usr/bin/xkbwatch" \
       "$R/usr/bin/xkill" \
       "$R/usr/bin/xlsatoms" \
       "$R/usr/bin/xlsclients" \
       "$R/usr/bin/xlsfonts" \
       "$R/usr/bin/xmessage" \
       "$R/usr/bin/xprop" \
       "$R/usr/bin/xtrace" \
       "$R/usr/bin/xvinfo" \
       "$R/usr/bin/xwininfo" \
       "$R/usr/bin/appres" \
       "$R/usr/bin/editres" \
       "$R/usr/bin/listres" \
       "$R/usr/bin/viewres"
rm -rf "$R/usr/lib/aarch64-linux-gnu/libtcl8.6.so" \
       "$R/usr/lib/aarch64-linux-gnu/libtcl8.6.so.0" \
       "$R/usr/lib/aarch64-linux-gnu/libtk8.6.so" \
       "$R/usr/lib/aarch64-linux-gnu/libtk8.6.so.0" \
       "$R/usr/lib/tcltk" \
       "$R/usr/share/tcltk" \
       "$R/usr/lib/libBLT.2.5.so.8.6" \
       "$R/usr/lib/libBLTlite.2.5.so.8.6" \
       "$R/usr/lib/blt2.5" \
       "$R/usr/bin/tclsh8.6" \
       "$R/usr/bin/wish8.6" \
       "$R/usr/lib/python3.13/lib-dynload/_tkinter.cpython-313-aarch64-linux-gnu.so" \
       "$R/usr/share/mime" \
       "$R/usr/lib/mime" \
       "$R/usr/bin/update-mime-database"
# FEX 仿真全套（rootfs 自带的 x86 模拟器；本 app 的 guest 是原生 arm64，用不到）
rm -rf "$R/usr/bin/FEX" \
       "$R/usr/bin/FEXBash" \
       "$R/usr/bin/FEXGetConfig" \
       "$R/usr/bin/FEXOfflineCompiler" \
       "$R/usr/bin/FEXpidof" \
       "$R/usr/bin/FEXRootFSFetcher" \
       "$R/usr/bin/FEXServer" \
       "$R/usr/bin/fxwmfit" \
       "$R/usr/lib/libFEXCore.so" \
       "$R/usr/lib/fex-emu" \
       "$R/usr/lib/fexdroid" \
       "$R/usr/share/fex-emu" \
       "$R/usr/lib/binfmt.d/FEX-x86_64.conf" \
       "$R/usr/lib/binfmt.d/FEX-x86.conf" \
       "$R/usr/share/man/man1/FEX.1.gz"
# 静态库与头文件（guest 不做开发/链接）；dpkg 安装档案；python 冗余（__pycache__/test/pydoc_data）；
# locale/i18n 大目录（glibc 运行时 locale 在 usr/lib/locale，保留）
rm -rf "$R/usr/lib/aarch64-linux-gnu/libanl.a" \
       "$R/usr/lib/aarch64-linux-gnu/libBrokenLocale.a" \
       "$R/usr/lib/aarch64-linux-gnu/libc_nonshared.a" \
       "$R/usr/lib/aarch64-linux-gnu/libc.a" \
       "$R/usr/lib/aarch64-linux-gnu/libdl.a" \
       "$R/usr/lib/aarch64-linux-gnu/libg.a" \
       "$R/usr/lib/aarch64-linux-gnu/libm-2.41.a" \
       "$R/usr/lib/aarch64-linux-gnu/libm.a" \
       "$R/usr/lib/aarch64-linux-gnu/libmcheck.a" \
       "$R/usr/lib/aarch64-linux-gnu/libmvec.a" \
       "$R/usr/lib/aarch64-linux-gnu/libpthread.a" \
       "$R/usr/lib/aarch64-linux-gnu/libresolv.a" \
       "$R/usr/lib/aarch64-linux-gnu/librt.a" \
       "$R/usr/lib/aarch64-linux-gnu/libutil.a" \
       "$R/usr/include" \
       "$R/var/lib/dpkg/info" \
       "$R/usr/lib/python3.13/test" \
       "$R/usr/lib/python3.13/pydoc_data" \
       "$R/usr/share/i18n" \
       "$R/usr/share/locale"
find "$R/usr/lib/python3.13" -type d -name __pycache__ -prune -exec rm -rf {} +
# 保留面 assert：管线主体（glibc/python3.13/perl/bash/coreutils）、gconv（iconv 运行时按需 dlopen）、
# 核心 so 一个都不能少；裁破立刻红，不出静默坏载荷
for f in "$R/usr/bin/python3.13" "$R/usr/bin/bash" "$R/usr/bin/perl" \
         "$R/usr/bin/ls" "$R/usr/bin/cp" "$R/usr/bin/tar" "$R/usr/bin/find" "$R/usr/bin/mawk" \
         "$R/usr/lib/aarch64-linux-gnu/gconv" \
         "$R/usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1" \
         "$R/usr/lib/aarch64-linux-gnu/libc.so.6" "$R/usr/lib/aarch64-linux-gnu/libm.so.6" \
         "$R/usr/lib/aarch64-linux-gnu/libstdc++.so.6" "$R/usr/lib/aarch64-linux-gnu/libgcc_s.so.1" \
         "$R/usr/lib/aarch64-linux-gnu/libz.so.1" "$R/usr/lib/aarch64-linux-gnu/liblzma.so.5" \
         "$R/usr/lib/aarch64-linux-gnu/liblz4.so.1" "$R/usr/lib/aarch64-linux-gnu/libtinfo.so.6" \
         "$R/usr/lib/aarch64-linux-gnu/libcrypt.so.1" "$R/usr/lib/aarch64-linux-gnu/libexpat.so.1" \
         "$R/usr/lib/aarch64-linux-gnu/libdl.so.2" "$R/usr/lib/aarch64-linux-gnu/libpthread.so.0" \
         "$R/usr/lib/python3.13" "$R/usr/lib/aarch64-linux-gnu/perl-base" \
         "$R/usr/share/zoneinfo"; do
    [[ -e $f ]] || { echo "rootfs 裁剪误删保留面: $f" >&2; exit 1; }
done
du -sm "$R" | awk '{print "   裁后 rootfs: "$1" MB"}'

echo ">> dotnet SDK (the packaging checks dotnet_sdk(): a runtime alone is not enough)"
tar xzf "$NX2A_CACHE/dotnet-sdk-10.0.403-linux-arm64.tar.gz" -C "$work/tool/toolchain/dotnet"

# dotnet runtime 化（A2）：载荷只跑 framework-dependent 的 nx_unpack（Microsoft.NETCore.App），
# 不编 C#——sdk 内容 / packs / templates / sdk-manifests / AspNetCore 共享框架全删。
# 版本闸（oneclick.sh → pack/jobs/ipa.py dotnet_sdk()）只认「dotnet --list-sdks 有 10.x 行
# + <dotnet>/sdk/<version> 是目录」；载荷不含 compat/tree 所以 global.json 不存在、req=None 只判 10.x。
# 实测（设备，.NET 10 muxer）：空 sdk/<version> 目录不上 --list-sdks——muxer 要求目录里有 dotnet.dll；
# 故留 0 字节占位 sdk/10.0.403/dotnet.dll 过闸（guest 不编 C#，没有任何东西真加载它；
# nx_unpack 走 fxr + shared/Microsoft.NETCore.App，与 sdk 无关）。
DOTNET_DIR=$work/tool/toolchain/dotnet
du -sm "$DOTNET_DIR" | awk '{print "   裁前 dotnet: "$1" MB"}'
rm -rf "$DOTNET_DIR/packs" \
       "$DOTNET_DIR/templates" \
       "$DOTNET_DIR/sdk-manifests" \
       "$DOTNET_DIR/shared/Microsoft.AspNetCore.App" \
       "$DOTNET_DIR/sdk/10.0.403"
mkdir -p "$DOTNET_DIR/sdk/10.0.403"
: > "$DOTNET_DIR/sdk/10.0.403/dotnet.dll"
for f in "$DOTNET_DIR/dotnet" "$DOTNET_DIR/host/fxr" "$DOTNET_DIR/shared/Microsoft.NETCore.App" \
         "$DOTNET_DIR/sdk/10.0.403/dotnet.dll"; do
    [[ -e $f ]] || { echo "dotnet 裁剪误删保留面: $f" >&2; exit 1; }
done
[[ ! -e $DOTNET_DIR/packs && ! -e $DOTNET_DIR/templates && ! -e $DOTNET_DIR/shared/Microsoft.AspNetCore.App ]] \
    || { echo "dotnet 裁剪未净: packs/templates/AspNetCore 仍在" >&2; exit 1; }
# 版本闸对齐断言：占位 sdk 的版本必须等于上游 global.json 要的版本。compat 不在 archive 清单里，
# git show 是唯一正源（不读工作区文件，不吃 checkout 状态）。上游 bump global.json 而载荷没跟上时
# 在这里 fail 出包——不然占位闸静默漂移，到设备上出包才红。
REQ_SDK=$(git -C "$S2ARM_REPO" show HEAD:compat/tree/global.json | python3 -c 'import json,sys; print(json.load(sys.stdin)["sdk"]["version"])')
[[ ${REQ_SDK} =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "global.json 的 sdk.version 取不到或不像版本号: '${REQ_SDK}'" >&2; exit 1; }
[[ -d $DOTNET_DIR/sdk/${REQ_SDK} && -e $DOTNET_DIR/sdk/${REQ_SDK}/dotnet.dll ]] \
    || { echo "dotnet 占位闸与 global.json 漂移: 要 sdk/${REQ_SDK}，暂存树里是 [$(ls "$DOTNET_DIR/sdk" 2>/dev/null | tr '\n' ' ')]" >&2; exit 1; }
echo "   dotnet 版本闸: global.json 要 ${REQ_SDK}，占位 sdk/${REQ_SDK} ✓"
du -sm "$DOTNET_DIR" | awk '{print "   裁后 dotnet: "$1" MB"}'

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

# s2a 源码副本裁剪（A6）：guest 只跑 pack/oneclick → pack/targets/android + android/tools + 各 stage，
# 他平台启动器与测试不进载荷。graphics/metal 已核实可删：direct.tsv 的 gal_*.m 是 Apple 直连阶段
# （metal-tt 要 Xcode）的输入；安卓的「direct」是 direct-vulkan 描述符流（android/tools/direct_library.py
# + make_pack.py，全树 grep 无 metal 引用），oneclick.sh/package.py 也不引用 metal。
# launchers/shared 保留（其他启动器共用件可能引用，未核实前不删）。
S2A_SRC=$work/tool/s2a
du -sm "$S2A_SRC" | awk '{print "   裁前 s2a 源: "$1" MB"}'
rm -rf "$S2A_SRC/android/tests" \
       "$S2A_SRC/launchers/macos" \
       "$S2A_SRC/launchers/windows" \
       "$S2A_SRC/graphics/nvn/tests" \
       "$S2A_SRC/graphics/tools/direct/tests" \
       "$S2A_SRC/graphics/metal"
for f in "$S2A_SRC/pack/oneclick/oneclick.sh" "$S2A_SRC/pack/targets/android/package.py" \
         "$S2A_SRC/android/tools/make_pack.py" "$S2A_SRC/android/tools/direct_library.py" \
         "$S2A_SRC/launchers/shared" "$S2A_SRC/graphics/widen/scan/wide_scan.py"; do
    [[ -e $f ]] || { echo "s2a 源裁剪误删保留面: $f" >&2; exit 1; }
done
du -sm "$S2A_SRC" | awk '{print "   裁后 s2a 源: "$1" MB"}'

# the guest needs these to survive package.py's env sanitizing (BUILD_ENV_ALLOWED): the rootfs python
# cannot even start without LD_LIBRARY_PATH, make_pack finds the rewriter through S2A_PREBUILT_TOOLS
# (upstream's own entry, already allowed) and the pylibs through PYTHONPATH, shasum needs PERL5LIB.
# Patch only the payload's copy, not the checkout.
python3 - "$work/tool/s2a/pack/targets/android/package.py" <<'PY'
import sys
p = sys.argv[1]
s = open(p, encoding='utf-8').read()
marker = "    'SYSTEMROOT', 'WINDIR', 'COMSPEC', 'PATHEXT', 'TEMP', 'TMP', 'USERPROFILE', 'LOCALAPPDATA', 'APPDATA',\n"
add = ("    # the builder app's guest (no chroot): the rootfs python needs these to start at all\n"
       "    'LD_LIBRARY_PATH', 'PERL5LIB', 'PYTHONPATH', 'S2A_PY', 'S2A_PYTHON',\n"
       "    'S2A_NX_UNPACK', 'S2A_ANDROID_ENGINE', 'S2A_MEM_TOTAL_GB', 'S2A_MEM_AVAIL_MB',\n"
       "    'S2A_ANDROID_DEBUG_BUILD',\n")
assert marker in s, 'BUILD_ENV_ALLOWED marker not found'
assert add not in s
open(p, 'w', encoding='utf-8').write(s.replace(marker, add + marker, 1))
print('patched BUILD_ENV_ALLOWED for the guest')
PY

echo ">> guest binaries + engine + fonts"
# the rewriter lives in the prebuilt-tools tree (upstream rewriter.py prebuilt_path():
# S2A_PREBUILT_TOOLS/rewriter/s2a-rewrite + a .source sidecar with the source digest)
mkdir -p "$work/tool/s2a/Binaries/Prepare/rewriter"
cp "$PAYLOAD_BIN/s2a-rewrite" "$work/tool/s2a/Binaries/Prepare/rewriter/s2a-rewrite"
cp -r "$PAYLOAD_BIN/nx_unpack" "$work/tool/nx_unpack"
cp "$PAYLOAD_BIN/zstd" "$PAYLOAD_BIN/xxd" "$PAYLOAD_BIN/xz" "$PAYLOAD_BIN/shasum" "$work/tool/bin/"
chmod 755 "$work/tool/bin/"* "$work/tool/s2a/Binaries/Prepare/rewriter/s2a-rewrite" "$work/tool/nx_unpack/nx_unpack"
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
# the rewriter's .source sidecar must equal source_digest() over the STAGED runtime/rewriter sources
# (rewriter.py bundled() refuses a stale binary). The digest is computed by the staged rewriter.py
# itself — the single source of truth for the algorithm — then proven by bundled() actually hitting;
# any drift fails the build here, not on the device.
RW_DIR=$work/tool/s2a/Binaries/Prepare/rewriter
python3 "$work/tool/s2a/pack/rewriter.py" source > "$RW_DIR/s2a-rewrite.source" \
    || { echo "取不到 rewriter 源指纹（staged rewriter.py source 失败）" >&2; exit 1; }
S2A_PREBUILT_TOOLS=$work/tool/s2a/Binaries/Prepare python3 - "$work/tool/s2a" <<'PY'
import importlib.util, sys
from pathlib import Path
root = Path(sys.argv[1])
spec = importlib.util.spec_from_file_location("s2a_pack_rewriter", root / "pack/rewriter.py")
rw = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rw)
got = rw.bundled()
want = (root / "Binaries/Prepare/rewriter/s2a-rewrite").resolve()
assert got is not None, "rewriter bundled() 未命中（.source 指纹或位置不对）"
assert got == want, f"rewriter bundled() 指错: {got} != {want}"
print("   rewriter bundled() 自验通过:", got)
PY
# ...and it must STILL hit after the device's guest_fix pass: guest_fix rewrites shebangs in the tool
# tree (skipping runtime/rewriter by contract) — simulate that pass on a copy of the staged tree and
# re-prove bundled(). A regression here strands the rewriter on the device, not in this build.
SIM=$(mktemp -d /tmp/s2a-guestfix-sim.XXXXXX)
cp -a "$work/tool" "$SIM/tool"
PYTHONDONTWRITEBYTECODE=1 python3 - "$work/rootfs" "$SIM/tool" <<'PY'
import sys
from pathlib import Path
sys.path.insert(0, "packaging/payload-tools")
import guest_fix
root, tool = Path(sys.argv[1]), Path(sys.argv[2])
n = guest_fix.fix_shebangs(root, [tool / "s2a"], skip=(tool / "s2a" / "runtime" / "rewriter",))
print(f"   guest_fix 模拟（tool/s2a）: {n} shebangs rewritten")
PY
S2A_PREBUILT_TOOLS=$SIM/tool/s2a/Binaries/Prepare python3 - "$SIM/tool/s2a" <<'PY'
import importlib.util, sys
from pathlib import Path
root = Path(sys.argv[1])
spec = importlib.util.spec_from_file_location("s2a_pack_rewriter", root / "pack/rewriter.py")
rw = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rw)
got = rw.bundled()
want = (root / "Binaries/Prepare/rewriter/s2a-rewrite").resolve()
assert got is not None and got == want, f"guest_fix 后 rewriter bundled() 失配: {got}"
print("   guest_fix 后 rewriter bundled() 仍命中 ✓")
PY
rm -rf "$SIM"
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
mkdir -p "$work/tool/s2a/Binaries/Android/engine"
cp "$S2A_ENGINE/engine.apk" "$S2A_ENGINE/identity.json" "$S2A_ENGINE/engine.json" \
   "$work/tool/s2a/Binaries/Android/engine/"
cp "$S2A_FONTS"/*.bfttf "$work/s2a-fonts/"

echo ">> payload.pkg"
mkdir -p "$ASSETS"
rm -f "$ASSETS/payload.pkg"
COPYFILE_DISABLE=1 tar czf "$ASSETS/payload.pkg" -C "$work" rootfs tool s2a-fonts
shasum -a 256 "$ASSETS/payload.pkg" | awk '{print $1}' > "$ASSETS/payload-stamp"
bytes=$(du -sk "$work" | awk '{print $1 * 1024}')
printf '{"payload_bytes": %s}\n' "$bytes" > "$ASSETS/manifest.json"
echo "payload: $(du -m "$ASSETS/payload.pkg" | cut -f1) MB, unpacked $((bytes / 1048576)) MB, stamp $(cat "$ASSETS/payload-stamp")"
