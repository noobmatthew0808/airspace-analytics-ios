#!/usr/bin/env python3
"""
Generates sky-app's aircraft icons: simple top-down silhouettes, nose up, in a
64x64 viewBox. Each shape is drawn as the RIGHT half of its outline (from the nose, clockwise,
to the tail on the centre line); the script mirrors it so every icon is exactly symmetric.
Extra parts (engines, props, rotors) are separate sub-shapes, also mirrored where needed.

Output: tools/icons/svg/<name>.svg, tools/icons/preview.html and the app's vector drawables
app/src/main/res/drawable/ac_<name>.xml (white, 64x64; the map tints them per aircraft).
Run: python3 tools/icons/make_icons.py
"""
from pathlib import Path

CX = 32.0  # centre line


def mirror_outline(right):
    """Right half (nose → tail, x >= CX) → closed path of the whole outline."""
    left = [(2 * CX - x, y) for x, y in reversed(right)]
    pts = right + left
    return "M" + " L".join(f"{x:.2f},{y:.2f}" for x, y in pts) + " Z"


def rect(x0, y0, x1, y1, r=0.0):
    """A rounded rectangle as a path."""
    if r <= 0:
        return f"M{x0},{y0} H{x1} V{y1} H{x0} Z"
    return (f"M{x0 + r},{y0} H{x1 - r} A{r},{r} 0 0 1 {x1},{y0 + r} V{y1 - r} "
            f"A{r},{r} 0 0 1 {x1 - r},{y1} H{x0 + r} A{r},{r} 0 0 1 {x0},{y1 - r} "
            f"V{y0 + r} A{r},{r} 0 0 1 {x0 + r},{y0} Z")


def both(x0, y0, x1, y1, r=0.0):
    """A rectangle on the right and its mirror on the left."""
    return rect(x0, y0, x1, y1, r) + " " + rect(2 * CX - x1, y0, 2 * CX - x0, y1, r)


def circle(cx, cy, r):
    return f"M{cx - r},{cy} A{r},{r} 0 1 0 {cx + r},{cy} A{r},{r} 0 1 0 {cx - r},{cy} Z"


def bar(x0, y0, x1, y1, w):
    """A straight bar of width w from (x0,y0) to (x1,y1) (rotor blades)."""
    import math
    dx, dy = x1 - x0, y1 - y0
    n = math.hypot(dx, dy)
    ox, oy = -dy / n * w / 2, dx / n * w / 2
    return (f"M{x0 + ox:.2f},{y0 + oy:.2f} L{x1 + ox:.2f},{y1 + oy:.2f} "
            f"L{x1 - ox:.2f},{y1 - oy:.2f} L{x0 - ox:.2f},{y0 - oy:.2f} Z")


ICONS = {}

# Narrow-body twin jet (A320, B737): swept wings, two engines under the wings.
ICONS["jet_narrow"] = " ".join([
    mirror_outline([
        (32, 3), (33.6, 4.2), (34.6, 7), (35, 11),          # nose
        (35, 25),                                            # fuselage to wing root
        (58, 37.5), (59.5, 39.5), (58.5, 40.5),              # swept leading edge, tip
        (35, 34),                                            # trailing edge back to root
        (35, 48),                                            # rear fuselage
        (44.5, 54.5), (44.8, 57), (34.2, 55.5),              # tailplane
        (33, 60.5), (32, 61.5),                              # tail cone
    ]),
    both(41.2, 27.5, 45.2, 35.5, 1.6),                       # engines
])

# Wide-body twin jet (A330, B777, A350): bigger, wider fuselage, big engines.
ICONS["jet_wide"] = " ".join([
    mirror_outline([
        (32, 1.5), (34.2, 2.8), (35.6, 6), (36, 10),
        (36, 24),
        (61, 38), (62.5, 40.5), (61.2, 41.5),
        (36, 34.5),
        (36, 49),
        (47, 55.5), (47.3, 58.5), (35, 57),
        (33.4, 61.8), (32, 62.8),
    ]),
    both(42.5, 27, 47.5, 37, 2.2),
])

# Four-engine jet (A380, B747, A400M-ish): engines at two stations.
ICONS["jet_quad"] = " ".join([
    mirror_outline([
        (32, 1.5), (34.4, 2.8), (35.8, 6), (36.2, 10),
        (36.2, 24),
        (61, 38.5), (62.5, 41), (61.2, 42),
        (36.2, 34.5),
        (36.2, 49),
        (47, 55.5), (47.3, 58.5), (35.2, 57),
        (33.4, 61.8), (32, 62.8),
    ]),
    both(40.8, 27, 44.6, 34.5, 1.8),
    both(49.5, 31.5, 53.3, 39, 1.8),
])

# Regional jet (CRJ, ERJ-145): slim, engines on the rear fuselage, T-tail.
ICONS["jet_regional"] = " ".join([
    mirror_outline([
        (32, 4), (33.3, 5), (34.3, 8), (34.6, 12),
        (34.6, 27),
        (55, 37), (56.2, 39), (55, 39.8),
        (34.6, 34.5),
        (34.6, 55),
        (42.5, 57.5), (42.7, 60), (33.6, 59.5),
        (32.6, 62), (32, 62.5),
    ]),
    both(35.2, 42, 38.6, 51.5, 1.6),
])

# Business jet: like the regional jet but small and stubby.
ICONS["bizjet"] = " ".join([
    mirror_outline([
        (32, 10), (33.2, 11), (34, 13.5), (34.3, 17),
        (34.3, 29),
        (51, 37.5), (52, 39.2), (51, 39.8),
        (34.3, 35.5),
        (34.3, 50),
        (40.5, 52.5), (40.7, 54.5), (33.5, 54.2),
        (32.6, 56.5), (32, 57),
    ]),
    both(34.8, 40, 37.8, 47.5, 1.4),
])

# Turboprop (ATR, Dash 8): straight high wing, engine nacelles with propellers, T-tail.
ICONS["turboprop"] = " ".join([
    mirror_outline([
        (32, 4), (33.5, 5), (34.5, 8), (34.8, 12),
        (34.8, 22),
        (60.5, 23), (61, 24.5), (60.5, 28),
        (34.8, 29),
        (34.8, 52),
        (45, 55), (45.2, 58), (33.8, 58),
        (32.8, 61.5), (32, 62),
    ]),
    both(41.5, 18, 45.5, 33, 1.8),                           # nacelles
    both(37.5, 16.2, 49.5, 17.6, 0.7),                       # propeller discs (edge on)
])

# Light single-engine (Cessna, Piper): straight wing, propeller on the nose.
ICONS["light"] = " ".join([
    mirror_outline([
        (32, 8), (33.6, 8.5), (34.2, 12),
        (34.2, 20),
        (58, 20.5), (58.5, 22), (58, 27),
        (34.2, 27.5),
        (33.4, 50),
        (42, 51.5), (42.2, 55.5), (33, 55.5),
        (32.4, 58), (32, 58.2),
    ]),
    rect(25, 5.2, 39, 6.8, 0.8),                              # propeller
])

# Helicopter: a solid body and tail boom with a two-blade main rotor across it. The rotor is
# kept short and thin so the body still reads as the main shape at map size.
ICONS["helicopter"] = " ".join([
    mirror_outline([
        (32, 13), (35.5, 14), (38.5, 18), (39.5, 25), (38.5, 33), (35.5, 38), (33.6, 40),
        (33.6, 54), (39.5, 54.5), (39.5, 58.5), (33.6, 58.5), (32.8, 62), (32, 62.2),
    ]),
    bar(15, 9, 49, 43, 2.2),
    bar(49, 9, 15, 43, 2.2),
])

# Glider: very long straight wings (thick enough to stay visible small), slim body, T-tail.
ICONS["glider"] = " ".join([
    mirror_outline([
        (32, 8), (33.4, 9), (34.2, 12.5),
        (34.2, 21),
        (62.5, 22.5), (63, 24.2), (62.5, 26),
        (34.2, 27.5),
        (33.4, 54),
        (43, 55), (43.2, 58.8), (33, 58.8),
        (32.4, 61), (32, 61.2),
    ]),
])

# Balloon / airship seen from above: envelope and basket.
ICONS["balloon"] = " ".join([
    circle(32, 28, 15),
    rect(28.5, 47, 35.5, 53, 1.2),
    bar(26, 40, 29.5, 47.5, 1.2),
    bar(38, 40, 34.5, 47.5, 1.2),
])

# Drone (quadcopter): four rotors on an X frame.
ICONS["drone"] = " ".join([
    bar(17, 17, 47, 47, 3.2),
    bar(47, 17, 17, 47, 3.2),
    circle(17, 17, 8), circle(47, 17, 8), circle(17, 47, 8), circle(47, 47, 8),
    rect(27, 25, 37, 39, 2.5),
])

# Military jet: the SAAB JAS 39 Gripen (built in Linköping): close-coupled canards right in front of a cranked
# delta wing, side intakes, single engine. Drawn from the general planform, not from a drawing.
ICONS["fighter"] = " ".join([
    mirror_outline([
        (32, 2), (32.9, 5), (33.6, 9), (34.2, 14),          # long pointed nose
        (35.2, 17),                                          # canopy/intake shoulder
        (36.4, 19.5),                                        # intake
        (45.5, 27.2), (45.8, 29.4), (36.6, 27.6),            # canard (small delta)
        (36.6, 31.8),                                        # notch, then wing root

        (49, 42.5),                                          # inner leading edge
        (55.8, 50.5), (56.4, 50.5), (56.4, 54),              # crank, wingtip rail
        (37.5, 54),                                          # straight trailing edge
        (36.2, 56.5), (34.6, 60.5), (32, 60.8),              # engine nozzle
    ]),
])

# Generic: the app's original plane, for anything unknown.
ICONS["generic"] = (
    "M32,4 C34.4,4 35.5,6.9 35.5,10.7 L35.5,24 L58.7,37.3 L58.7,42.7 L35.5,35.7 "
    "L35.5,49.6 L42.7,54.9 L42.7,58.7 L32,56 L21.3,58.7 L21.3,54.9 L28.5,49.6 L28.5,35.7 "
    "L5.3,42.7 L5.3,37.3 L28.5,24 L28.5,10.7 C28.5,6.9 29.6,4 32,4 Z"
)

LABELS = {
    "jet_narrow": "Narrow-body (A320, B737)",
    "jet_wide": "Wide-body (A330, B777)",
    "jet_quad": "Four engines (A380, B747)",
    "jet_regional": "Regional jet (CRJ, ERJ)",
    "bizjet": "Business jet",
    "turboprop": "Turboprop (ATR, Dash 8)",
    "light": "Light single (C172)",
    "helicopter": "Helicopter",
    "glider": "Glider",
    "balloon": "Balloon",
    "drone": "Drone",
    "fighter": "Military jet (SAAB Gripen)",
    "generic": "Generic (current)",
}


def svg(path, fill="#ffffff", stroke=None, stroke_w=0.0):
    s = f' stroke="{stroke}" stroke-width="{stroke_w}" stroke-linejoin="round" paint-order="stroke"' if stroke else ""
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">'
            f'<path fill="{fill}" fill-rule="nonzero"{s} d="{path}"/></svg>')


def main():
    here = Path(__file__).parent
    out = here / "svg"
    out.mkdir(exist_ok=True)
    for name, path in ICONS.items():
        (out / f"{name}.svg").write_text(svg(path) + "\n")

    # Preview: each icon large, plus map-sized copies in altitude colours on the dark and
    # light map backgrounds, with the thin dark border the app draws.
    colours = ["#F2A33A", "#E9D62C", "#2BEE2B", "#2BD8EE", "#2B6BEE", "#A52BEE"]
    cards = []
    for name, path in ICONS.items():
        big = svg(path, "#E4E6EB")
        def small(bg, i):
            c = colours[i % len(colours)]
            return (f'<span style="display:inline-block;width:30px;height:30px;transform:rotate({i * 37}deg)">'
                    f'{svg(path, c, "rgba(10,12,16,0.9)", 2.4)}</span>')
        dark = "".join(small("#0C0C0C", i) for i in range(6))
        light = "".join(small("#F2F3F0", i) for i in range(6))
        cards.append(f'''<div class="card"><div class="big">{big}</div>
<div class="name">{LABELS[name]}<br><code>{name}</code></div>
<div class="row dark">{dark}</div><div class="row light">{light}</div></div>''')
    html = f'''<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Sky App icons</title>
<style>
body{{background:#0F1117;color:#E4E6EB;font:14px system-ui,sans-serif;margin:16px}}
.grid{{display:grid;grid-template-columns:repeat(auto-fill,minmax(230px,1fr));gap:12px}}
.card{{background:#1A1D27;border-radius:14px;padding:12px}}
.big{{width:96px;height:96px;margin:4px auto}} .big svg{{width:100%;height:100%}}
.name{{text-align:center;margin:6px 0 10px;color:#8B8FA3}} code{{color:#4F8FF7}}
.row{{display:flex;justify-content:space-around;padding:8px;border-radius:8px;margin-top:6px}}
.row svg{{width:100%;height:100%}} .dark{{background:#0C0C0C}} .light{{background:#F2F3F0}}
</style></head><body><h2>Sky App aircraft icons (draft)</h2>
<p style="color:#8B8FA3">Large: shape. Small rows: about map size (30 px), rotated, altitude colours and the thin border, on the dark and light map.</p>
<div class="grid">{"".join(cards)}</div></body></html>'''
    (here / "preview.html").write_text(html)

    # Android vector drawables for the app (VectorDrawable pathData accepts SVG path syntax).
    res = here.parent.parent / "app/src/main/res/drawable"
    for name, path in ICONS.items():
        (res / f"ac_{name}.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            "<!-- Generated by tools/icons/make_icons.py, do not edit. -->\n"
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="48dp" android:height="48dp"\n'
            '    android:viewportWidth="64" android:viewportHeight="64">\n'
            f'    <path android:fillColor="#FFFFFFFF" android:pathData="{path}" />\n'
            "</vector>\n"
        )
    print(f"wrote {len(ICONS)} icons and preview.html")


if __name__ == "__main__":
    main()
