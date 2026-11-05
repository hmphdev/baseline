# Generates the Baseline logo SVGs. Geometry lives here so every variant
# (client icon, Discord server, Discord bot, wordmark) stays identical.
INK = "#ECEEF2"      # off-white mark
NIGHT = "#0E1014"    # near-black field
ACCENT = "#8B7CFF"   # the one color: the baseline itself
S = 40               # stroke weight on the 512 grid

def glyph(ink, accent, dx=0, dy=0, run=300):
    """Monoline B standing on an extended baseline. 512x512 grid."""
    x = 150 + dx          # stem centerline
    top = 132 + dy
    mid = 254 + dy
    base = 372 + dy       # baseline centerline
    r1 = (mid - top) / 2  # upper bowl radius
    r2 = (base - mid) / 2 # lower bowl radius (larger = classic B)
    u = x + 112           # upper bowl straight run end
    l = x + 124           # lower bowl straight run end
    return f'''
  <g fill="none" stroke="{ink}" stroke-width="{S}" stroke-linejoin="miter" stroke-linecap="butt">
    <path d="M{x} {base} V{top} H{u} A{r1} {r1} 0 0 1 {u} {mid} H{x}"/>
    <path d="M{x} {mid} H{l} A{r2} {r2} 0 0 1 {l} {base}"/>
  </g>
  <rect x="{x - S/2}" y="{base - S/2}" width="{run + S/2}" height="{S}" fill="{accent}"/>'''

def svg(body, w=512, h=512):
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">{body}\n</svg>\n'

DX = -34  # centers the mark incl. its baseline run (x-20 .. x+300)

variants = {
    # Mod icon / app icon: rounded square, dark
    "icon-client.svg": svg(f'<rect width="512" height="512" rx="112" fill="{NIGHT}"/>' + glyph(INK, ACCENT, DX)),
    # Discord server icon: full bleed (Discord crops to a circle)
    "icon-discord-server.svg": svg(f'<rect width="512" height="512" fill="{NIGHT}"/>' + glyph(INK, ACCENT, DX)),
    # Discord bot avatar: inverted so it's told apart from the server in lists
    "icon-discord-bot.svg": svg(f'<rect width="512" height="512" fill="{INK}"/>' + glyph(NIGHT, ACCENT, DX)),
    # Bare mark on transparent, for overlays
    "mark.svg": svg(glyph(INK, ACCENT, DX)),
}
# Horizontal wordmark: the name sits on the baseline, which overshoots the
# last letter the same way it overshoots the B in the icon. Text is converted
# to outlines so the SVG renders identically without the font installed.
def text_path(text, x, y, size, tracking, font="/usr/share/fonts/opentype/inter/Inter-Bold.otf"):
    from fontTools.ttLib import TTFont
    from fontTools.pens.svgPathPen import SVGPathPen
    from fontTools.pens.transformPen import TransformPen
    tt = TTFont(font)
    gs, cmap = tt.getGlyphSet(), tt.getBestCmap()
    scale = size / tt["head"].unitsPerEm
    paths, pen_x = [], x
    for ch in text:
        name = cmap[ord(ch)]
        pen = SVGPathPen(gs)
        gs[name].draw(TransformPen(pen, (scale, 0, 0, -scale, pen_x, y)))
        paths.append(pen.getCommands())
        pen_x += gs[name].width * scale + tracking
    return " ".join(paths), pen_x - tracking

TRACK = 14
_, end = text_path("BASELINE", 0, 0, 200, TRACK)
start = (1600 - (end + 120)) / 2
d, end = text_path("BASELINE", start, 352, 200, TRACK)
word = (f'<rect width="1600" height="512" fill="{NIGHT}"/>'
        f'<path d="{d}" fill="{INK}"/>'
        f'<rect x="{start:.1f}" y="352" width="{end - start + 120:.1f}" height="{S}" fill="{ACCENT}"/>')
variants["wordmark.svg"] = svg(word, 1600, 512)
# Transparent version for light/dark backgrounds that aren't ours
variants["wordmark-transparent.svg"] = svg(
    f'<path d="{d}" fill="{INK}"/>'
    f'<rect x="{start:.1f}" y="352" width="{end - start + 120:.1f}" height="{S}" fill="{ACCENT}"/>', 1600, 512)

for name, data in variants.items():
    open(name, "w").write(data)
print("\n".join(variants))
