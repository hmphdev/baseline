# Generates the Baseline logo SVGs ("Speed"): a heavy italic B with speed
# streaks, standing on a slanted violet baseline. Geometry lives here so
# every variant (client icon, Discord server and bot, wordmarks) matches.
# Text is converted to outlines, so the SVGs render without the font.
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.boundsPen import BoundsPen

INK = "#ECEEF2"      # off-white letters
NIGHT = "#0E1014"    # near-black field
ACCENT = "#8B7CFF"   # violet: the baseline and the streaks
ACCENT_LIGHT = "#BDB4FF"
FONT = "/usr/share/fonts/opentype/inter/InterDisplay-Black.otf"
SKEW = -14           # italic slant, degrees
SLANT = 0.249        # tan(14 deg): horizontal shift per unit of height

def outline(text, size, tracking=0):
    """Path of `text` at the origin (baseline y=0), its bounds and advance."""
    tt = TTFont(FONT)
    gs, cmap = tt.getGlyphSet(), tt.getBestCmap()
    s = size / tt["head"].unitsPerEm
    parts, x, bp = [], 0, BoundsPen(gs)
    for ch in text:
        g = gs[cmap[ord(ch)]]
        pen = SVGPathPen(gs)
        g.draw(TransformPen(pen, (s, 0, 0, -s, x, 0)))
        g.draw(TransformPen(bp, (s, 0, 0, -s, x, 0)))
        parts.append(pen.getCommands())
        x += g.width * s + tracking
    return " ".join(parts), bp.bounds, x - tracking

def svg(body, w=512, h=512, defs=""):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" '
            f'viewBox="0 0 {w} {h}"><defs>{defs}</defs>{body}\n</svg>\n')

def gradient(id_):
    return (f'<linearGradient id="{id_}" x1="0" x2="1"><stop offset="0" stop-color="{ACCENT}"/>'
            f'<stop offset="1" stop-color="{ACCENT_LIGHT}"/></linearGradient>')

def slab(x, y, w, h, fill, opacity=1):
    """Parallelogram leaning with the italics, top-left corner at (x, y)."""
    d = h * SLANT
    return (f'<polygon points="{x:.1f},{y:.1f} {x + w:.1f},{y:.1f} {x + w - d:.1f},{y + h:.1f} '
            f'{x - d:.1f},{y + h:.1f}" fill="{fill}" opacity="{opacity}"/>')

def glyph(ink):
    """The icon mark on the 512 grid: italic B, streaks, baseline."""
    d, (x0, y0, x1, y1), _ = outline("B", 330)
    base = 360
    # optical center of the slanted letter plus the streaks on its left
    bx = 256 - (x1 - x0) / 2 - x0 + 28
    b = f'<g transform="translate({bx:.1f} {base}) skewX({SKEW})"><path d="{d}" fill="{ink}"/></g>'
    streaks = (slab(78, 236, 82, 14, ACCENT, 0.95)
               + slab(58, 276, 78, 14, ACCENT, 0.65)
               + slab(74, 316, 70, 14, ACCENT, 0.4))
    line = slab(104, base + 26, 318, 24, "url(#v)")
    return streaks + b + line

TILE_EDGE = ('<rect x="1.5" y="1.5" width="509" height="509" rx="114.5" fill="none" '
             'stroke="#FFFFFF" stroke-opacity="0.07" stroke-width="3"/>')
TILE_BG = ('<radialGradient id="bg" cx="0.3" cy="0.2" r="1.1"><stop offset="0" stop-color="#1A1D27"/>'
           '<stop offset="1" stop-color="#0B0D11"/></radialGradient>')

variants = {
    # Mod icon / app icon: rounded tile, soft gradient, hairline edge
    "icon-client.svg": svg('<rect width="512" height="512" rx="116" fill="url(#bg)"/>'
                           + TILE_EDGE + glyph(INK), defs=gradient("v") + TILE_BG),
    # Discord server icon: full bleed (Discord crops to a circle)
    "icon-discord-server.svg": svg('<rect width="512" height="512" fill="url(#bg)"/>' + glyph(INK),
                                   defs=gradient("v") + TILE_BG),
    # Discord bot avatar: inverted so it's told apart from the server in lists
    "icon-discord-bot.svg": svg(f'<rect width="512" height="512" fill="{INK}"/>' + glyph(NIGHT),
                                defs=gradient("v")),
    # Bare mark on transparent, for overlays
    "mark.svg": svg(glyph(INK), defs=gradient("v")),
}

def wordmark(background):
    d, (x0, y0, x1, y1), adv = outline("BASELINE", 200, 4)
    base = 330
    streak_w = 150
    sx = (1600 - adv - streak_w) / 2 + streak_w
    word = f'<g transform="translate({sx:.1f} {base}) skewX({SKEW})"><path d="{d}" fill="{INK}"/></g>'
    streaks = (slab(sx - 150, 206, 92, 12, ACCENT, 0.95)
               + slab(sx - 176, 246, 88, 12, ACCENT, 0.65)
               + slab(sx - 158, 286, 80, 12, ACCENT, 0.4))
    line = slab(sx - 18, base + 22, adv + 40, 20, "url(#v)")
    bg = f'<rect width="1600" height="512" fill="{NIGHT}"/>' if background else ""
    return svg(bg + streaks + word + line, 1600, 512, gradient("v"))

variants["wordmark.svg"] = wordmark(True)
# Transparent version for backgrounds that aren't ours
variants["wordmark-transparent.svg"] = wordmark(False)

for name, data in variants.items():
    open(name, "w").write(data)
print("\n".join(variants))
