#!/usr/bin/env python3
"""Losslessly removes class definitions from a .dex file.

What is rewritten:
  * the class_def entries of the removed classes are dropped (array compacted in place);
  * the class_data and annotations_directory items they referenced are removed from their
    sections (sections compacted, offsets in the kept class_defs fixed up, map counts updated),
    because ART's DexFileVerifier rejects orphaned non-empty class_data items.
Everything else — ids, code items, annotations, strings of the kept classes — stays byte-identical.
The header count, the map list entries and the SHA-1 / Adler-32 of the header are fixed up.
ART's verifier allows the zero-filled gaps this leaves between sections.

    strip_dex.py <in.dex> <out.dex> <dropPrefix> [<keepPrefix>...]

Verify the result with build-tools' dexdump, which uses the same verifier as the runtime.
"""
import hashlib
import struct
import sys
import zlib

TYPE_CLASS_DEF_ITEM = 0x0006
# This dex layout (R8 output) uses the 0x2000-range data item codes.
TYPE_CLASS_DATA_ITEM = 0x2000
TYPE_ANNOTATIONS_DIRECTORY_ITEM = 0x2006


def uleb(b, p):
    r = 0
    s = 0
    while True:
        c = b[p]
        p += 1
        r |= (c & 0x7F) << s
        s += 7
        if not c & 0x80:
            return r, p


def class_data_end(b, p):
    sizes = []
    for _ in range(4):
        v, p = uleb(b, p)
        sizes.append(v)
    for _ in range(sizes[0] + sizes[1]):
        _, p = uleb(b, p)
        _, p = uleb(b, p)
    for _ in range(sizes[2] + sizes[3]):
        _, p = uleb(b, p)
        _, p = uleb(b, p)
        _, p = uleb(b, p)
    return p


def annotations_dir_end(b, p):
    f, m, pa = struct.unpack_from("<III", b, p + 4)
    return p + 16 + 8 * (f + m + pa)


def main():
    src, dst = sys.argv[1], sys.argv[2]
    drop = sys.argv[3]
    keep = sys.argv[4:]
    b = bytearray(open(src, "rb").read())

    string_ids_off = struct.unpack_from("<I", b, 0x3C)[0]
    type_ids_off = struct.unpack_from("<I", b, 0x44)[0]
    class_defs_size, class_defs_off = struct.unpack_from("<II", b, 0x60)
    map_off = struct.unpack_from("<I", b, 0x34)[0]

    def type_name(type_idx):
        str_idx = struct.unpack_from("<I", b, type_ids_off + 4 * type_idx)[0]
        str_off = struct.unpack_from("<I", b, string_ids_off + 4 * str_idx)[0]
        _, p = uleb(b, str_off)
        end = b.index(0, p)
        return bytes(b[p:end]).decode("utf-8", "replace")

    # map entries: type -> (size_field_pos, size, offset)
    map_entries = {}
    n = struct.unpack_from("<I", b, map_off)[0]
    for i in range(n):
        pos = map_off + 4 + 12 * i
        t, _u, sz, off = struct.unpack_from("<HHII", b, pos)
        map_entries[t] = (pos + 4, sz, off)

    kept = []          # (class_def bytes,)
    dropped = 0
    for k in range(class_defs_size):
        off = class_defs_off + 32 * k
        name = type_name(struct.unpack_from("<I", b, off)[0])
        if name.startswith(drop) and not any(name.startswith(kp) for kp in keep):
            dropped += 1
        else:
            kept.append(bytearray(b[off:off + 32]))

    def compact(type_code, item_len, referenced):
        """Removes unreferenced items from a section; returns old offset -> new offset."""
        size_pos, size, off = map_entries[type_code]
        blob = bytearray()
        mapping = {}
        p = off
        for _ in range(size):
            ln = item_len(b, p) - p
            if p in referenced:
                mapping[p] = off + len(blob)
                blob += b[p:p + ln]
            p += ln
        total = p - off
        b[off:off + total] = blob + bytes(total - len(blob))
        struct.pack_into("<I", b, size_pos, len(mapping))
        return mapping

    cd_refs = {struct.unpack_from("<I", e, 24)[0] for e in kept}
    ad_refs = {struct.unpack_from("<I", e, 20)[0] for e in kept}
    cd_map = compact(TYPE_CLASS_DATA_ITEM, class_data_end, {x for x in cd_refs if x})
    ad_map = compact(TYPE_ANNOTATIONS_DIRECTORY_ITEM, annotations_dir_end, {x for x in ad_refs if x})
    for e in kept:
        cd = struct.unpack_from("<I", e, 24)[0]
        ad = struct.unpack_from("<I", e, 20)[0]
        if cd:
            struct.pack_into("<I", e, 24, cd_map[cd])
        if ad:
            struct.pack_into("<I", e, 20, ad_map[ad])

    new_count = len(kept)
    region = 32 * class_defs_size
    b[class_defs_off:class_defs_off + region] = b"".join(bytes(e) for e in kept) + bytes(region - 32 * new_count)
    struct.pack_into("<I", b, 0x60, new_count)
    struct.pack_into("<I", b, map_entries[TYPE_CLASS_DEF_ITEM][0], new_count)

    b[12:32] = hashlib.sha1(bytes(b[32:])).digest()
    struct.pack_into("<I", b, 8, zlib.adler32(bytes(b[12:])) & 0xFFFFFFFF)
    open(dst, "wb").write(b)
    print("%s -> %s: kept %d classes, dropped %d; class_data items %d, annotation dirs %d" % (
        src, dst, new_count, dropped, len(cd_map), len(ad_map)))


if __name__ == "__main__":
    main()
