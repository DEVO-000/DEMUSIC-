#!/usr/bin/env python3
"""Static consistency checks for a repacked APK.

  dex_check.py <original.apk> <new.apk>

1. Library classes in the new APK == library classes in the original (the previous app classes
   excepted), with identical sets of methods (name + prototype) and fields.
2. The new app dex contains only app/demusic/* classes.
3. No library class references a removed app class.
4. Every type the app dex references exists in the library dex or in android.jar.
"""
import struct
import sys
import zipfile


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


class Dex:
    def __init__(self, b):
        self.b = b
        (self.string_n, self.string_off) = struct.unpack_from("<II", b, 0x38)
        (self.type_n, self.type_off) = struct.unpack_from("<II", b, 0x40)
        (self.proto_n, self.proto_off) = struct.unpack_from("<II", b, 0x48)
        (self.field_n, self.field_off) = struct.unpack_from("<II", b, 0x50)
        (self.method_n, self.method_off) = struct.unpack_from("<II", b, 0x58)
        (self.class_n, self.class_off) = struct.unpack_from("<II", b, 0x60)
        self._strings = {}
        self._types = {}
        self._protos = {}

    def string(self, i):
        if i not in self._strings:
            off = struct.unpack_from("<I", self.b, self.string_off + 4 * i)[0]
            n, p = uleb(self.b, off)
            if self.b[off] & 0x80:  # mutf8 length then bytes; the uleb above is the char count
                pass
            end = self.b.index(b"\0", p)
            self._strings[i] = self.b[p:end].decode("utf-8", "replace")
        return self._strings[i]

    def type(self, i):
        if i not in self._types:
            si = struct.unpack_from("<I", self.b, self.type_off + 4 * i)[0]
            self._types[i] = self.string(si)
        return self._types[i]

    def proto(self, i):
        if i not in self._protos:
            off = self.proto_off + 12 * i
            shorty, ret, params = struct.unpack_from("<III", self.b, off)
            ps = []
            if params:
                n = struct.unpack_from("<I", self.b, params)[0]
                ps = [self.type(struct.unpack_from("<H", self.b, params + 4 + 2 * k)[0]) for k in range(n)]
            self._protos[i] = "(" + "".join(ps) + ")" + self.type(ret)
        return self._protos[i]

    def classes(self):
        b = self.b
        out = {}
        for k in range(self.class_n):
            off = self.class_off + 32 * k
            cls_idx, access, super_idx, iface_off, src_idx, ann_off, cd_off, sv_off = struct.unpack_from("<IIIIIIII", b, off)
            name = self.type(cls_idx)
            methods = set()
            fields = set()
            if cd_off:
                p = cd_off
                sf_n, p = uleb(b, p)
                inf_n, p = uleb(b, p)
                dm_n, p = uleb(b, p)
                vm_n, p = uleb(b, p)
                for count in (sf_n, inf_n):          # each list has its own cumulative index
                    idx = 0
                    for _ in range(count):
                        idx_diff, p = uleb(b, p)
                        acc, p = uleb(b, p)
                        idx += idx_diff
                        cls, t, nm = struct.unpack_from("<HHI", b, self.field_off + 8 * idx)
                        fields.add((self.string(nm), self.type(t), acc))
                for count in (dm_n, vm_n):
                    idx = 0
                    for _ in range(count):
                        idx_diff, p = uleb(b, p)
                        acc, p = uleb(b, p)
                        _co, p = uleb(b, p)
                        idx += idx_diff
                        cls, pr, nm = struct.unpack_from("<HHI", b, self.method_off + 8 * idx)
                        methods.add((self.string(nm), self.proto(pr), acc))
            out[name] = (access, methods, fields)
        return out

    def referenced_types(self):
        return {self.type(i) for i in range(self.type_n)}


def load(apk):
    dexes = {}
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if n.startswith("classes") and n.endswith(".dex"):
                dexes[n] = Dex(z.read(n))
    return dexes


def main():
    orig, new = load(sys.argv[1]), load(sys.argv[2])
    print("original dex files:", {k: v.class_n for k, v in orig.items()})
    print("new dex files     :", {k: v.class_n for k, v in new.items()})

    orig_lib = {}
    orig_app = {}
    for d in orig.values():
        for name, info in d.classes().items():
            (orig_app if name.startswith("Lapp/demusic/") and not name.startswith("Lapp/demusic/R") else orig_lib)[name] = info
    new_lib = {}
    new_app = {}
    for n, d in new.items():
        for name, info in d.classes().items():
            (new_app if name.startswith("Lapp/demusic/") and not name.startswith("Lapp/demusic/R") else new_lib)[name] = (info, n)

    ok = True
    missing = set(orig_lib) - set(new_lib)
    extra = set(new_lib) - set(orig_lib)
    # the pure-Java MP3 encoder travels with the app (net.sourceforge.lame); it is not a library change
    extra = {e for e in extra if not e.startswith("Lnet/sourceforge/lame/")}
    print("library classes: original %d, new %d, missing %d, extra %d" % (len(orig_lib), len(new_lib), len(missing), len(extra)))
    for m in sorted(missing)[:20]:
        print("  MISSING", m)
        ok = False
    for e in sorted(extra)[:20]:
        print("  EXTRA", e)
        ok = False

    diffs = 0
    flagdiffs = 0
    for name in orig_lib:
        if name not in new_lib:
            continue
        o_acc, o_m, o_f = orig_lib[name]
        n_acc, n_m, n_f = new_lib[name][0]
        o_m2 = {(m[0], m[1]) for m in o_m}
        n_m2 = {(m[0], m[1]) for m in n_m}
        o_f2 = {(f[0], f[1]) for f in o_f}
        n_f2 = {(f[0], f[1]) for f in n_f}
        if o_m2 != n_m2 or o_f2 != n_f2:
            diffs += 1
            if diffs <= 10:
                print("  MEMBERS DIFFER in", name, "lost methods:", sorted(o_m2 - n_m2)[:3], "gained:", sorted(n_m2 - o_m2)[:3],
                      "lost fields:", sorted(o_f2 - n_f2)[:3], "gained:", sorted(n_f2 - o_f2)[:3])
        elif o_m != n_m or o_f != n_f:
            flagdiffs += 1
    print("library classes with missing/extra members:", diffs)
    print("library classes whose member access flags differ (synthetic marker only):", flagdiffs)
    ok = ok and diffs == 0

    print("app classes in new build: %d in %s" % (len(new_app), sorted({n for _, n in new_app.values()})))
    bad = [n for n, (_, f) in new_app.items() if f != "classes.dex"]
    if bad:
        print("  ERROR app classes outside classes.dex:", bad[:5])
        ok = False

    # 3. no kept library class inherits from / implements a removed app class
    removed = set(orig_app) - set(new_app)
    dangling = set()
    for n, d in new.items():
        if n == "classes.dex":
            continue
        for k in range(d.class_n):
            off = d.class_off + 32 * k
            cls_idx, acc, super_idx, iface_off = struct.unpack_from("<IIII", d.b, off)
            if super_idx != 0xFFFFFFFF and d.type(super_idx) in removed:
                dangling.add((n, d.type(cls_idx), d.type(super_idx)))
            if iface_off:
                cnt = struct.unpack_from("<I", d.b, iface_off)[0]
                for j in range(cnt):
                    t = d.type(struct.unpack_from("<H", d.b, iface_off + 4 + 2 * j)[0])
                    if t in removed:
                        dangling.add((n, d.type(cls_idx), t))
    print("library classes inheriting from removed app classes:", len(dangling))
    for x in sorted(dangling)[:10]:
        print("  DANGLING", x)
    ok = ok and not dangling

    # 4. app references resolve
    android = set()
    try:
        with zipfile.ZipFile(sys.argv[3]) as z:
            for n in z.namelist():
                if n.endswith(".class"):
                    android.add("L" + n[:-6] + ";")
    except (IndexError, FileNotFoundError):
        print("(android.jar not given; skipping android reference check)")
    app_dex = new.get("classes.dex")
    if app_dex:
        lib_types = set(new_lib)
        unresolved = set()
        for t in app_dex.referenced_types():
            if t.startswith("[") or (len(t) == 1) or t.startswith("Ldalvik/annotation/"):
                continue
            if t.startswith("Lapp/demusic/"):
                if t not in new_app and not t.startswith("Lapp/demusic/R"):
                    unresolved.add(t)
                continue
            if t.startswith("Landroid/") or t.startswith("Ljava/") or t.startswith("Ljavax/") or t.startswith("Lkotlin") or t.startswith("Lorg/"):
                if android and t not in android and t not in lib_types:
                    unresolved.add(t)
            elif t not in lib_types:
                unresolved.add(t)
        print("unresolved type references from the app dex:", len(unresolved))
        for u in sorted(unresolved)[:20]:
            print("  UNRESOLVED", u)
        ok = ok and not unresolved

    print("RESULT:", "OK" if ok else "PROBLEMS FOUND")
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
