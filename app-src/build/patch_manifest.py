#!/usr/bin/env python3
"""Patches versionCode / versionName inside a binary AndroidManifest.xml (AXML) in place.

The replacement version name must have the same number of characters as the old one, so the
string pool does not need to be rebuilt.  Usage:
    patch_manifest.py AndroidManifest.xml <oldVersion> <newVersion> <newVersionCode>
"""
import struct
import sys


def main():
    path, old_v, new_v, new_code = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4])
    if len(old_v) != len(new_v):
        raise SystemExit("version names must be the same length for an in-place patch")
    b = bytearray(open(path, "rb").read())

    # ---- locate chunks
    pos = 8
    string_pool = None
    while pos < len(b):
        ctype, hsize, csize = struct.unpack_from("<HHI", b, pos)
        if ctype == 0x0001:
            string_pool = (pos, hsize, csize)
        elif ctype == 0x0102:  # START_ELEMENT
            elem = pos
            break
        if csize == 0:
            break
        pos += csize
    if string_pool is None:
        raise SystemExit("no string pool")

    # ---- parse string pool
    sp, sh, ss = string_pool
    scount, style_count, flags, strings_start, styles_start = struct.unpack_from("<IIIII", b, sp + 8)
    utf8 = bool(flags & 0x100)
    offsets = struct.unpack_from("<%dI" % scount, b, sp + sh)

    def get_string(i):
        p = sp + strings_start + offsets[i]
        if utf8:
            # uleb utf16 length, uleb utf8 length, bytes, 0
            def uleb(p):
                r = 0
                s = 0
                while True:
                    c = b[p]
                    p += 1
                    r |= (c & 0x7F) << s
                    s += 7
                    if not c & 0x80:
                        return r, p
            _, p = uleb(p)
            n, p = uleb(p)
            return bytes(b[p:p + n]).decode("utf-8"), p, n
        else:
            # UTF-16: u16 length (high bit = long form), then UTF-16LE units, then a NUL unit
            n = struct.unpack_from("<H", b, p)[0]
            p += 2
            if n & 0x8000:
                n2 = struct.unpack_from("<H", b, p)[0]
                p += 2
                n = ((n & 0x7FFF) << 16) | n2
            raw = bytes(b[p:p + 2 * n])
            return raw.decode("utf-16le"), p, n

    strings = [get_string(i)[0] for i in range(scount)]
    name_code = strings.index("versionCode")
    name_name = strings.index("versionName")

    # ---- walk attributes of the first start element (<manifest>)
    ns, nm = struct.unpack_from("<II", b, elem + 16)
    attr_start, attr_size, attr_count = struct.unpack_from("<HHH", b, elem + 24)
    a = elem + 16 + attr_start
    patched_code = patched_name = False
    for i in range(attr_count):
        p = a + i * attr_size
        ans, aname, raw = struct.unpack_from("<III", b, p)
        vsize, res0, vtype = struct.unpack_from("<HBB", b, p + 12)
        data = struct.unpack_from("<I", b, p + 16)[0]
        if aname == name_code:
            struct.pack_into("<I", b, p + 16, new_code)
            patched_code = True
        elif aname == name_name:
            # rawValue indexes the string pool; overwrite that string's characters in place
            s, sdata, n = get_string(raw)
            if s != old_v:
                raise SystemExit("unexpected versionName %r (wanted %r)" % (s, old_v))
            if utf8:
                b[sdata:sdata + len(new_v)] = new_v.encode("utf-8")
            else:
                b[sdata:sdata + 2 * len(new_v)] = new_v.encode("utf-16le")
            patched_name = True
    if not (patched_code and patched_name):
        raise SystemExit("could not patch manifest (code=%s name=%s)" % (patched_code, patched_name))
    open(path, "wb").write(b)
    print("manifest patched: versionName %s -> %s, versionCode -> %d" % (old_v, new_v, new_code))


if __name__ == "__main__":
    main()
