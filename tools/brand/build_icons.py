#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 Mika authors
"""Generate all Claire logo assets from a single geometric definition.

Logo: two rounded squares, the gap between them closes with a full-circle U shape, a bridge below connects the two, and the bottom edge of the bridge has small rounded corners at both ends.
To change the logo, only edit the constants here and rerun this script; everything updates together:

  app/src/main/res/drawable/mika_launcher_foreground.xml   launcher icon foreground (adaptive icon, also used as the monochrome layer of the themed icon)
  app/src/main/res/values/colors_launcher.xml              launcher icon background color
  app/src/main/res/drawable/ic_notification.xml            notification bar small icon
  app/src/main/res/drawable-nodpi/mika_launcher_art.png    in-app logo (capsule, sidebar, welcome page, about page)
  docs/media/logo.svg / logo.png                           rounded-square logo for README
  companions/mika/scripts/mika_desk/mika-logo.png          icon for the desktop page

PNG requires Pillow; vector files do not. Usage: python3 tools/brand/build_icons.py
"""

import math
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

BACKGROUND = "#131317"
MARK = "#F6F4EF"

# Proportions of the mark itself (with total mark width as 1)
BLOCK_W = 0.426      # Single block width
BLOCK_H = 0.680      # Block height
RADIUS = 0.102       # Block corner radius
BRIDGE = 0.22        # Bridge thickness, as a fraction of block height
FILLET = 0.05        # Corner radius at both ends of the bridge's lower edge, as a fraction of block height

# Fraction of canvas width the mark occupies in each context
LAUNCHER_LAYER = 0.41   # Adaptive icon 108dp layer; launcher shows only the middle 72dp, equivalent to 61.5% of the visible area
VISIBLE = 0.615         # In-app, README, desktop: the canvas is the visible area
NOTIFICATION = 0.75     # Notification icon 24dp canvas


def mark_paths(canvas, width_frac):
    """Outline of the mark centered on a canvas×canvas canvas: each subpath is a sequence of ("L", point) / ("A", center, radius, start angle, end angle).
     Angles are measured in screen coordinates (y down), increasing clockwise; all subpaths are clockwise, and the nonzero rule takes their union."""
    w = canvas * width_frac
    bw, bh, r = BLOCK_W * w, BLOCK_H * w, RADIUS * w
    x0, y0 = (canvas - w) / 2, (canvas - bh) / 2
    lx1, rx0, x1, y1 = x0 + bw, x0 + w - bw, x0 + w, y0 + bh
    hg = (rx0 - lx1) / 2
    cx = (lx1 + rx0) / 2
    yb = y1 - r                      # Bridge bottom edge aligns with the start of the block's corner rounding
    yt = yb - BRIDGE * bh
    f = FILLET * bh
    e = min(r, hg) / 2               # Bridge sides extend slightly into the block to avoid seams

    def rounded(ax, ay, bx, by):
        return [("L", (ax + r, ay)), ("L", (bx - r, ay)), ("A", (bx - r, ay + r), r, -90, 0),
                ("L", (bx, by - r)), ("A", (bx - r, by - r), r, 0, 90),
                ("L", (ax + r, by)), ("A", (ax + r, by - r), r, 90, 180),
                ("L", (ax, ay + r)), ("A", (ax + r, ay + r), r, 180, 270)]

    # Fillets at both ends of the bridge's bottom edge: tangent to both the bridge bottom edge and the block's rounded corner
    reach = math.sqrt(r * r + 2 * r * f)
    rc, lc = (rx0 + r, yb), (lx1 - r, yb)              # Centers of the two inner bottom corners
    rf, lf = (rx0 + r - reach, yb + f), (lx1 - r + reach, yb + f)
    ra = math.degrees(math.atan2(rc[1] - rf[1], rc[0] - rf[0]))
    la = math.degrees(math.atan2(lc[1] - lf[1], lc[0] - lf[0]))
    bridge = [("L", (lx1 - e, yt - hg)), ("L", (lx1, yt - hg)),
              ("A", (cx, yt - hg), hg, 180, 0),
              ("L", (rx0 + e, yt - hg)), ("L", (rx0 + e, yb)),
              ("L", _pt(rf, f, ra)), ("A", rf, f, ra, -90),
              ("L", (lf[0], yb)),
              ("A", lf, f, -90, la - 360 if la > 0 else la),
              ("L", (lx1 - e, yb))]
    return [rounded(x0, y0, lx1, y1), rounded(rx0, y0, x1, y1), bridge]


def _pt(c, rad, a):
    return c[0] + rad * math.cos(math.radians(a)), c[1] + rad * math.sin(math.radians(a))


def _n(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def path_data(paths):
    """pathData shared by SVG / Android vector drawables."""
    out = []
    for sub in paths:
        first = True
        for seg in sub:
            if seg[0] == "L":
                out.append(("M" if first else "L") + f"{_n(seg[1][0])},{_n(seg[1][1])}")
            else:
                _, c, rad, a0, a1 = seg
                if first:
                    x, y = _pt(c, rad, a0)
                    out.append(f"M{_n(x)},{_n(y)}")
                x, y = _pt(c, rad, a1)
                out.append(f"A{_n(rad)},{_n(rad)} 0 0,{1 if a1 > a0 else 0} {_n(x)},{_n(y)}")
            first = False
        out.append("Z")
    return "".join(out)


def polygons(paths, scale=1.0, steps=24):
    """For rasterization: sample arcs into small segments."""
    polys = []
    for sub in paths:
        pts = []
        for seg in sub:
            if seg[0] == "L":
                pts.append(seg[1])
            else:
                _, c, rad, a0, a1 = seg
                for i in range(steps + 1):
                    pts.append(_pt(c, rad, a0 + (a1 - a0) * i / steps))
        polys.append([(x * scale, y * scale) for x, y in pts])
    return polys


def vector_xml(comment, size_dp, viewport, data, color):
    return (f'<?xml version="1.0" encoding="utf-8"?>\n<!-- {comment}Generated by tools/brand/build_icons.py; do not edit by hand -->\n'
            f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{size_dp}dp"\n    android:height="{size_dp}dp"\n'
            f'    android:viewportWidth="{viewport}"\n    android:viewportHeight="{viewport}">\n'
            f'    <path\n        android:fillColor="{color}"\n        android:pathData="{data}" />\n</vector>\n')


def rgb(h):
    return tuple(int(h[i:i + 2], 16) for i in (1, 3, 5))


def raster(px, width_frac, rounded_corner=None, ss=4):
    from PIL import Image, ImageDraw
    n = px * ss
    mask = Image.new("L", (n, n), 0)
    d = ImageDraw.Draw(mask)
    for poly in polygons(mark_paths(px, width_frac), scale=ss):
        d.polygon(poly, fill=255)
    im = Image.new("RGBA", (n, n), rgb(BACKGROUND) + (255,))
    im.paste(Image.new("RGBA", (n, n), rgb(MARK) + (255,)), (0, 0), mask)
    if rounded_corner is not None:
        shape = Image.new("L", (n, n), 0)
        ImageDraw.Draw(shape).rounded_rectangle((0, 0, n - 1, n - 1), rounded_corner * n, fill=255)
        im.putalpha(shape)
    im = im.resize((px, px), Image.LANCZOS)
    return im if rounded_corner is not None else im.convert("RGB")


def write(rel, text):
    p = ROOT / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    print("wrote", rel)


def main():
    write("app/src/main/res/drawable/mika_launcher_foreground.xml",
          vector_xml("Launcher icon foreground (108dp adaptive layer), also the monochrome layer for Android 13+ themed icons.", 108, 108,
                     path_data(mark_paths(108, LAUNCHER_LAYER)), MARK.replace("#", "#FF")))
    write("app/src/main/res/values/colors_launcher.xml",
          '<?xml version="1.0" encoding="utf-8"?>\n<!-- Launcher icon background color; generated by tools/brand/build_icons.py -->\n'
          f'<resources>\n    <color name="mika_launcher_background">{BACKGROUND}</color>\n</resources>\n')
    write("app/src/main/res/drawable/ic_notification.xml",
          vector_xml("Notification small icon: Claire mark; the status bar shows only the shape and picks the color.", 24, 24,
                     path_data(mark_paths(24, NOTIFICATION)), "#FFFFFFFF"))
    corner = 0.225
    write("docs/media/logo.svg",
          '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">\n'
          f'  <rect width="512" height="512" rx="{_n(512 * corner)}" fill="{BACKGROUND}"/>\n'
          f'  <path fill="{MARK}" d="{path_data(mark_paths(512, VISIBLE))}"/>\n</svg>\n')
    try:
        import PIL  # noqa: F401
    except ImportError:
        print("Pillow is not installed; skipping PNG")
        return
    for rel, im in [("app/src/main/res/drawable-nodpi/mika_launcher_art.png", raster(512, VISIBLE)),
                    ("docs/media/logo.png", raster(512, VISIBLE, rounded_corner=corner)),
                    ("companions/mika/scripts/mika_desk/mika-logo.png", raster(108, VISIBLE))]:
        im.save(ROOT / rel, optimize=True)
        print("wrote", rel)


if __name__ == "__main__":
    main()
