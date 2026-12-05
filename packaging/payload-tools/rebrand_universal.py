#!/usr/bin/env python3
"""Rebrand the universal launcher app's icons inside universal-unsigned.apk (rebrand-s2arm-builder).

The universal APK is an upstream artifact (org.s2arm.android, read-only upstream): instead of
rebuilding it, this patch swaps the icon resource entries in place —

  1. Parse resources.arsc and resolve drawable/ic_launcher + drawable/ic_s2arm to their file
     entries (aapt2-obfuscated names like res/rn.xml; upstream builds produce no density buckets).
  2. Point those resources at new entries (same path, extension .xml -> .png — the in-place
     same-length string swap keeps every arsc offset intact).
  3. Add the PNG entries (the brand icon resized with Pillow), remove the now-unreferenced
     vector XML entries, and rewrite the ZIP byte-for-byte otherwise (per-entry compression
     method, order and metadata preserved — resources.arsc stays STORED).

Label and package name are upstream's (untouched here); the patched APK is NOT signed —
build_payload.sh re-aligns (zipalign -f -P 16 4096) and re-signs (apk_sign.py) afterwards, and
its double gate (zipalign -c + apksigner verify) decides whether the payload goes red.

Usage:
    python3 rebrand_universal.py <universal-unsigned.apk> --icon <logo.png> [--size 432]

Fails loudly (exit != 0) on any structural surprise — the payload build treats that as red.
"""
import argparse
import io
import os
import struct
import sys
import zipfile

ICONS = ("ic_launcher", "ic_s2arm")  # the resource names the rebrand replaces


def _u16(b, o):
    return struct.unpack_from("<H", b, o)[0]


def _u32(b, o):
    return struct.unpack_from("<I", b, o)[0]


def _pool_len(b, p, wide):
    """Read one var-length integer (string pool length prefix); return (value, next offset)."""
    if wide:
        n = _u16(b, p)
        p += 2
        if n & 0x8000:
            n = ((n & 0x7FFF) << 16) | _u16(b, p)
            p += 2
    else:
        n = b[p]
        p += 1
        if n & 0x80:
            n = ((n & 0x7F) << 8) | b[p]
            p += 1
    return n, p


def read_string_pool(b, off):
    """Parse one RES_STRING_POOL_TYPE chunk; return ({index: str}, chunk_end_offset)."""
    ctype, hsize, size = _u16(b, off), _u16(b, off + 2), _u32(b, off + 4)
    if ctype != 0x0001:
        raise AssertionError(f"期待字符串池块(0x0001)，得到 {ctype:#06x} @{off:#x}")
    string_count = _u32(b, off + 8)
    flags = _u32(b, off + 16)
    strings_start = _u32(b, off + 20)
    utf8 = bool(flags & 0x100)
    wide = not utf8
    base = off + strings_start
    strings = {}
    for i in range(string_count):
        soff = _u32(b, off + hsize + 4 * i)
        p = base + soff
        if utf8:
            _, p = _pool_len(b, p, False)  # char count (ignored, may be UTF-8 aware)
            n, p = _pool_len(b, p, False)  # byte count
            strings[i] = b[p:p + n].decode("utf-8")
        else:
            n, p = _pool_len(b, p, True)
            strings[i] = b[p:p + 2 * n].decode("utf-16-le")
    return strings, off + size


def icon_paths(arsc):
    """Resolve the file path of every drawable file-resource in one default config.

    Returns {resource_name: (path_string, byte_offset_of_the_path_in_arsc)}. Structured walk:
    global string pool -> package -> type/key pools -> type chunks -> entries. Anything the
    walk does not expect raises (the caller turns that into a red build).
    """
    table_hsize = _u16(arsc, 2)
    table_size = _u32(arsc, 4)
    if _u16(arsc, 0) != 0x0002:
        raise AssertionError("resources.arsc 头不是 RES_TABLE_TYPE")
    global_strings, off = read_string_pool(arsc, table_hsize)

    found = {}
    while off < table_size:
        ctype, _hsize, size = _u16(arsc, off), _u16(arsc, off + 2), _u32(arsc, off + 4)
        if ctype != 0x0200:
            raise AssertionError(f"全局池后期待包块(0x0200)，得到 {ctype:#06x} @{off:#x}")
        type_strings, walk = read_string_pool(arsc, off + _u32(arsc, off + 268))
        key_strings, _ = read_string_pool(arsc, off + _u32(arsc, off + 276))
        pkg_end = off + size
        walk = off + _u16(arsc, off + 2)  # first chunk after the package header
        while walk < pkg_end:
            ct, hs, cs = _u16(arsc, walk), _u16(arsc, walk + 2), _u32(arsc, walk + 4)
            if ct == 0x0001:  # a nested string pool (type or key pool already read; skip it)
                walk += cs
                continue
            if ct == 0x0202:  # RES_TABLE_TYPE_SPEC
                walk += cs
                continue
            if ct != 0x0201:  # RES_TABLE_TYPE
                raise AssertionError(f"包内意外块 {ct:#06x} @{walk:#x}（结构变了，先勘察再改脚本）")
            tid = arsc[walk + 8]
            tflags = arsc[walk + 9]
            entry_count = _u32(arsc, walk + 12)
            entries_start = _u32(arsc, walk + 16)
            if tflags & 0x02:
                raise AssertionError("arcs 用了 OFFSET16 紧凑条目编码（脚本未覆盖，先勘察再改）")
            type_name = type_strings.get(tid - 1)
            offsets_base = walk + hs
            for i in range(entry_count):
                if tflags & 0x01:  # sparse encoding: (index, offset/4) u16 pairs
                    idx, off4 = struct.unpack_from("<HH", arsc, offsets_base + 4 * i)
                    entoff = off4 * 4
                else:
                    idx, entoff = i, _u32(arsc, offsets_base + 4 * i)
                if entoff == 0xFFFFFFFF:  # NO_ENTRY
                    continue
                ep = walk + entries_start + entoff
                eflags = _u16(arsc, ep + 2)
                if eflags & 0x0001:  # COMPLEX entries carry no file path
                    continue
                dtype = arsc[ep + 11]
                dval = _u32(arsc, ep + 12)
                if dtype != 0x03:  # TYPE_STRING = a file-based resource
                    continue
                path = global_strings[dval]
                if type_name != "drawable" or key_strings.get(_u32(arsc, ep + 4)) not in ICONS:
                    continue
                # locate the path's exact byte span inside the global string pool's data area
                pool_data_start = table_hsize + _u32(arsc, table_hsize + 20)
                name = key_strings[_u32(arsc, ep + 4)]
                found[name] = (path, _find_string_span(arsc, pool_data_start, path, name))
            walk += cs
        off = pkg_end
    return found


def _find_string_span(arsc, start, path, name):
    """Exact byte span (UTF-8 or UTF-16LE) of `path` in the pool data; the path must be unique."""
    for enc in ("utf-8", "utf-16-le"):
        needle = path.encode(enc)
        at = 0
        hits = []
        while True:
            at = arsc.find(needle, at)
            if at < 0:
                break
            hits.append((at, len(needle)))
            at += 1
        if hits:
            if len(hits) != 1:
                raise AssertionError(f"{name} 的路径串 {path!r} 在 arsc 出现 {len(hits)} 次（期待恰好 1 次）")
            return hits[0]
    raise AssertionError(f"arsc 里找不到 {name} 的路径串 {path!r}（池编码不是 UTF-8/UTF-16LE？）")


def swap_extension(span_bytes):
    """'res/rn.xml' -> 'res/rn.png' (same length, in-place safe)."""
    if not span_bytes.endswith(b".xml"):
        raise AssertionError(f"图标条目不是 .xml 结尾: {span_bytes!r}")
    return span_bytes[:-4] + b".png"


def brand_png(source, size):
    try:
        from PIL import Image
    except ImportError:
        raise SystemExit("需要 Pillow 缩图标（PATH 前置 /tmp/s2a-venv/bin，见 AGENTS.md 构建链）")
    im = Image.open(source).convert("RGBA")
    if im.width != im.height:
        raise AssertionError(f"图标素材不是正方形: {source} {im.size}")
    if im.width != size:
        im = im.resize((size, size), Image.LANCZOS)
    out = io.BytesIO()
    im.save(out, "PNG", optimize=True)
    return out.getvalue()


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("apk")
    ap.add_argument("--icon", required=True, help="brand icon source (square PNG, e.g. design/logo-universal.png)")
    ap.add_argument("--size", type=int, default=432, help="entry PNG edge (default 432 = 108dp @xxxhdpi)")
    args = ap.parse_args()

    png = brand_png(args.icon, args.size)
    with zipfile.ZipFile(args.apk) as zin:
        infos = zin.infolist()
        contents = {i.filename: zin.read(i.filename) for i in infos}
        compress_by_name = {i.filename: i.compress_type for i in infos}

    arsc = contents["resources.arsc"]
    icons = icon_paths(arsc)
    missing = [n for n in ICONS if n not in icons]
    if missing:
        raise AssertionError(f"APK 缺图标资源 {missing}（上游图标结构变了，先勘察再改脚本）")
    for name, (path, _span) in sorted(icons.items()):
        if path not in contents:
            raise AssertionError(f"arsc 指向的条目不在 APK 里: {name} -> {path}")
        print(f"   {name}: {path}")

    patched = bytearray(arsc)
    new_entries = {}
    for name, (path, (at, length)) in icons.items():
        new_path = swap_extension(bytes(patched[at:at + length]))
        patched[at:at + length] = new_path
        new_path = new_path.decode()
        if new_path in contents:
            raise AssertionError(f"目标条目已存在，不覆盖: {new_path}")
        new_entries[new_path] = png
        old = path
        del contents[old]  # the vector XML is unreferenced after the swap
        compress_by_name.pop(old, None)

    # rewrite the zip: same entries, same order, same per-entry compression
    with zipfile.ZipFile(args.apk, "w") as zout:
        for info in infos:
            fn = info.filename
            if fn == "resources.arsc":
                zout.writestr(info, patched, compress_type=info.compress_type)
                continue
            if fn in contents:
                zout.writestr(info, contents[fn], compress_type=info.compress_type)
        for new_path, data in new_entries.items():
            zi = zipfile.ZipInfo(new_path, date_time=(2026, 1, 1, 0, 0, 0))
            zi.compress_type = zipfile.ZIP_STORED  # PNG is already deflated internally
            zi.external_attr = 0o600 << 16
            zout.writestr(zi, data)

    # read back and re-resolve: the arsc must point at entries that exist
    with zipfile.ZipFile(args.apk) as zchk:
        back = icon_paths(zchk.read("resources.arsc"))
        for name, (path, _span) in back.items():
            if path not in zchk.namelist():
                raise AssertionError(f"回读失败: {name} -> {path} 不在 APK 条目里")
        for name in ICONS:
            path = back[name][0]
            data = zchk.read(path)
            if not data.startswith(b"\x89PNG"):
                raise AssertionError(f"回读失败: {path} 不是 PNG")
            print(f"   回读 {name} -> {path} ({len(data)} bytes PNG) ✓")
    print(f"   通用 App 图标已换品牌标（{args.icon}，{args.size}px；label/包名未动，待重对齐重签）")


if __name__ == "__main__":
    main()
