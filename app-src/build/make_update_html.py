#!/usr/bin/env python3
"""Builds assets/dm_update.html from the update window the designer attached (DeTube+ card).

Changes applied to the original (all marked with "DEMUSIC" comments in the output):
  * title / logo: DETUBE+ -> DEMUSIC+ wordmark drawn as SVG paths from the rounded font
  * page background transparent, so the card floats over the app
  * Google Fonts <link> replaced by two embedded subsets (700 / 800) -> works offline
  * "Обновить" calls window.DmUpdate.install() instead of navigating to the APK
  * closing the card notifies the app (window.DmUpdate.closed())
  * the demo showUpdate(...) call at the end is removed; the app passes version / notes / url

Usage: make_update_html.py <original.html> <out.html> [--font-dir DIR] [--font-extra TTF] [--font-bold TTF]
"""
import base64
import json
import re
import sys


def subset_woff2(font_path, text, out_path):
    from fontTools import subset
    opts = subset.Options()
    opts.flavor = "woff2"
    opts.layout_features = ["*"]
    opts.name_IDs = ["*"]
    opts.notdef_outline = True
    font = subset.load_font(font_path, opts)
    subsetter = subset.Subsetter(options=opts)
    subsetter.populate(text=text)
    subsetter.subset(font)
    subset.save_font(font, out_path, opts)
    return open(out_path, "rb").read()


def glyph_paths(font_path, text):
    """SVG path 'd' strings with x offsets for each character of text (no kerning)."""
    from fontTools.ttLib import TTFont
    from fontTools.pens.svgPathPen import SVGPathPen
    font = TTFont(font_path)
    glyphs = font.getGlyphSet()
    cmap = font.getBestCmap()
    hmtx = font["hmtx"]
    upm = font["head"].unitsPerEm
    x = 0
    out = []
    for ch in text:
        name = cmap.get(ord(ch))
        if name is None:
            x += upm // 3
            continue
        pen = SVGPathPen(glyphs)
        glyphs[name].draw(pen)
        d = pen.getCommands()
        adv = hmtx[name][0]
        if d:
            out.append((x, d))
        x += adv
    return out, x, upm


def wordmark_svg(font_path, text):
    from fontTools.ttLib import TTFont
    from fontTools.pens.boundsPen import BoundsPen
    font = TTFont(font_path)
    glyphs = font.getGlyphSet()
    cmap = font.getBestCmap()
    top = bottom = None
    for ch in text:
        g = glyphs[cmap[ord(ch)]]
        bp = BoundsPen(glyphs)
        g.draw(bp)
        if bp.bounds:
            top = bp.bounds[3] if top is None else max(top, bp.bounds[3])
            bottom = bp.bounds[1] if bottom is None else min(bottom, bp.bounds[1])
    items, width, upm = glyph_paths(font_path, text)
    top = (top or int(upm * 0.73)) + 4
    bottom = (bottom or 0) - 4
    parts = []
    for x, d in items:
        parts.append('<path transform="translate(%d,0)" d="%s"/>' % (x, d))
    return ('<svg viewBox="0 %d %d %d" role="img" aria-label="DEMUSIC+"><g class="ink" fill-rule="evenodd" transform="scale(1,-1)">%s</g></svg>'
            % (-top, width, top - bottom, "".join(parts)))


def main():
    args = sys.argv[1:]
    if len(args) < 2:
        print(__doc__)
        sys.exit(1)
    src, dst = args[0], args[1]
    font_dir = None
    extra = bold = None
    i = 2
    while i < len(args):
        if args[i] == "--font-dir":
            font_dir = args[i + 1]
            i += 2
        elif args[i] == "--font-extra":
            extra = args[i + 1]
            i += 2
        elif args[i] == "--font-bold":
            bold = args[i + 1]
            i += 2
        else:
            i += 1
    s = open(src, encoding="utf-8", errors="replace").read()

    def must(old, new, count=1):
        nonlocal s
        if old not in s:
            raise SystemExit("pattern not found: " + old[:60])
        s = s.replace(old, new, count)

    # 1. branding
    must("<title>Обновление DETUBE+</title>", "<title>Обновление DEMUSIC+</title>")
    m = re.search(r'<svg viewBox="258 556 762 130" role="img" aria-label="DETUBE\+">.*?</svg>', s, re.S)
    if not m:
        raise SystemExit("logo svg not found")
    logo = wordmark_svg(extra, "DEMUSIC+") if extra else '<div class="logo">DEMUSIC+</div>'
    s = s[:m.start()] + "<!-- DEMUSIC: wordmark -->" + logo + s[m.end():]

    # 2. transparent page: the card floats over the app
    must("html,body{height:100%;margin:0;background:radial-gradient(circle at 50% 35%,#0b1020 0%,#03050a 100%)}",
         "html,body{height:100%;margin:0;background:transparent}")  # DEMUSIC

    # 3. font: embedded subsets instead of Google Fonts
    link = '<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=M+PLUS+Rounded+1c:wght@700;800&display=swap">'
    chars = "".join(chr(c) for c in list(range(0x20, 0x250)) + list(range(0x400, 0x460)) + [0x2010, 0x2013, 0x2014, 0x2018, 0x2019, 0x201C, 0x201D, 0x2026, 0x00AB, 0x00BB, 0x2122, 0x20BD, 0x2192, 0x2713])
    if extra and bold and font_dir:
        import os
        faces = []
        for weight, path in ((800, extra), (700, bold)):
            data = subset_woff2(path, chars, os.path.join(font_dir, "sub%d.woff2" % weight))
            faces.append("@font-face{font-family:'M PLUS Rounded 1c';font-weight:%d;font-style:normal;src:url(data:font/woff2;base64,%s) format('woff2')}" % (weight, base64.b64encode(data).decode()))
        must(link, "<style>" + "".join(faces) + "</style>")
    else:
        must(link, "")

    # 4. hooks to the app
    must("var start=function(){if(APK_URL)location.href=APK_URL};",
         "var start=function(){if(window.DmUpdate){DmUpdate.install()}else if(APK_URL)location.href=APK_URL};")  # DEMUSIC
    must("function hideUpdate(){document.getElementById('veil').classList.remove('open')}",
         "function hideUpdate(){document.getElementById('veil').classList.remove('open');if(window.DmUpdate)DmUpdate.closed()}")  # DEMUSIC

    # 5. remove the demo call (from its comment to the closing "]);")
    d = s.find("// пример для просмотра")
    if d < 0:
        d = s.find("showUpdate('2.0'")
    if d >= 0:
        e = s.find("]);", d)
        if e < 0:
            raise SystemExit("demo call end not found")
        s = s[:d] + "// DEMUSIC: the app calls showUpdate(version, notes, url) itself" + s[e + 3:]
    open(dst, "w", encoding="utf-8").write(s)
    print("written", dst, len(s), "bytes")


if __name__ == "__main__":
    main()
