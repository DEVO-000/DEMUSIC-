#!/usr/bin/env python3
"""Assembles the new APK from the base APK: every entry is copied byte-for-byte with its original
compression, except the dex files, the manifest and the page scripts, which are replaced/added.

    pack_apk.py <base.apk> <out-unsigned.apk> <workdir> <app classes.dex> <lib dex files...> -- <assets.dir>
"""
import os
import sys
import zipfile


def main():
    base, out, workdir = sys.argv[1], sys.argv[2], sys.argv[3]
    rest = sys.argv[4:]
    sep = rest.index("--")
    dex_files, assets_dir = rest[:sep], rest[sep + 1]
    manifest = open(os.path.join(workdir, "AndroidManifest.xml"), "rb").read()
    # dex files in order: classes.dex, classes2.dex, ...
    dex = {}
    for i, path in enumerate(dex_files):
        name = "classes.dex" if i == 0 else "classes%d.dex" % (i + 1)
        dex[name] = open(path, "rb").read()
    dex_comp = None
    with zipfile.ZipFile(base) as zin, zipfile.ZipFile(out, "w") as zout:
        for info in zin.infolist():
            n = info.filename
            if n.startswith("META-INF/") and n.rsplit(".", 1)[-1].upper() in ("SF", "RSA", "DSA", "MF", "EC"):
                continue
            if n.startswith("classes") and n.endswith(".dex"):
                if n in dex:
                    dex_comp = info.compress_type
                    data = dex.pop(n)
                else:
                    continue   # old classesN.dex beyond what we ship now
            elif n == "AndroidManifest.xml":
                data = manifest
            else:
                data = zin.read(n)
            zi = zipfile.ZipInfo(n, date_time=(2026, 12, 30, 12, 0, 0))
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            zout.writestr(zi, data)
        for name, data in sorted(dex.items(), key=lambda kv: int(kv[0][8:-4] or 1)):
            zi = zipfile.ZipInfo(name, date_time=(2026, 12, 30, 12, 0, 0))
            zi.compress_type = dex_comp if dex_comp is not None else zipfile.ZIP_DEFLATED
            zout.writestr(zi, data)
        for name in sorted(os.listdir(assets_dir)):
            zi = zipfile.ZipInfo("assets/" + name, date_time=(2026, 12, 30, 12, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zout.writestr(zi, open(os.path.join(assets_dir, name), "rb").read())
    print("packed", out, os.path.getsize(out), "bytes")


if __name__ == "__main__":
    main()
