#!/usr/bin/env python3
"""Removes the previous app classes from a jar produced by dex2jar (compile/dex input only).
Keeps app/demusic/R*.class because the AndroidX library code references the app's R class.

    strip_jar.py <in.jar> <out.jar>
"""
import sys
import zipfile

DROP = "app/demusic/"
KEEP = ("app/demusic/R.class", "app/demusic/R$")


def main():
    src, dst = sys.argv[1], sys.argv[2]
    kept = dropped = 0
    with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zout:
        for info in zin.infolist():
            n = info.filename
            if n.startswith(DROP) and not n.startswith(KEEP):
                dropped += 1
                continue
            zout.writestr(info, zin.read(n))
            kept += 1
    print("%s -> %s: kept %d, dropped %d" % (src, dst, kept, dropped))


if __name__ == "__main__":
    main()
