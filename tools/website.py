#!/usr/bin/env python3
"""Fills docs/index.html, the website, from the app: its tools, icons, font, color looks and screens.
Run it after adding or renaming a tool. It also refreshes the README. Needs fontTools, brotli and Pillow."""
import re
import shutil

from fontTools.ttLib import TTFont
from PIL import Image

import tool_list as kit

OUT = "docs/site/"
SCREENS = "equalizer volume-tricks app-lock way-out".split()
RED, GREEN, BLUE = 0.2126, 0.7152, 0.0722


def duo(dark, light):
    """From one color to another by brightness, like Looks.duo in the app."""
    return [[k * (b - a) for k in (RED, GREEN, BLUE)] + [a] for a, b in zip(dark, light)]


# The numbers are the app's own, from Looks in Sheets.kt. Red lamp is Held.ink.
LOOKS = [
    ("red", "Red lamp", "bedtime", duo((0, 0, 0), (1, 0, 0))),
    ("ink", "E-ink", "menu_book", duo((0.015, 0.015, 0.013), (0.76, 0.74, 0.67))),
    ("blue", "Blueprint", "architecture", duo((0.86, 0.94, 1), (0.006, 0.045, 0.27))),
    ("green", "Green terminal", "terminal", duo((0.10, 1, 0.16), (0.002, 0.012, 0.003))),
    ("sepia", "Old photo", "photo_camera", duo((0.02, 0.01, 0.004), (1, 0.80, 0.52))),
    ("pocket", "Pocket console", "sports_esports", duo((0.005, 0.040, 0.005), (0.33, 0.50, 0.006))),
    ("dots", "Pixel dots", "grid_on", None),
]


def filters():
    """Blueprint and Green terminal turn light into dark, and would light up a dark page. So the page
    has each of them a second time, the other way round, for when it's dark already."""
    out = ['<svg class="looks" width="0" height="0" aria-hidden="true">']
    for name, _, _, rows in LOOKS:
        if not rows:
            continue
        kinds = [(name, rows)]
        if sum(sum(r[:3]) for r in rows) < 0:
            kinds.append((name + "-dark", duo([sum(r) for r in rows], [r[3] for r in rows])))
        for id, rows in kinds:
            values = " ".join(" ".join(f"{v:.4g}" for v in (*r[:3], 0, r[3])) for r in rows)
            out.append(f'<filter id="look-{id}" color-interpolation-filters="linearRGB" x="-.5" y="-.5" width="2" height="2"><feColorMatrix values="{values} 0 0 0 1 0"/></filter>')
    return "\n".join(out + ["</svg>"])


def outlet():
    out = []
    for i, (name, title, icon, _) in enumerate(LOOKS):
        side = 1 if i % 2 == 0 else -1
        cable = f"M47 0C47 40 {47 + side * 30} 80 {47 + side * 14} 190"
        out.append(
            f'<button class="socket" type="button" aria-pressed="false" data-look="{name}"><span>{title}</span>'
            f'<svg class="hole" viewBox="0 0 74 58"><use href="site/icons.svg#hexagon"/><use class="face" href="site/icons.svg#face"/></svg>'
            f'<span class="plug"><svg class="cable" viewBox="0 0 94 190"><path d="{cable}"/></svg>'
            f'<svg class="body" viewBox="0 0 74 58"><use href="site/icons.svg#hexagon"/><use class="glyph" href="site/icons.svg#{icon}" x="24" y="16" width="26" height="26"/></svg></span></button>'
        )
    empty = '<span class="socket empty"><svg class="hole" viewBox="0 0 74 58"><use href="site/icons.svg#hexagon"/><use class="face" href="site/icons.svg#face"/></svg></span>'
    return "\n".join(out + [empty] * 12)


# What the tiles do is in script.js. The screens under them are real ones.
TILES = "dark red dim mono dots grid cross guide cover texture font density rotate shrink meter fakebat".split()


def tiles():
    out = []
    for i in TILES:
        tool, _, icon = kit.tools[i]
        out.append(f'<button class="tile" type="button" aria-pressed="false" data-tile="{i}"><svg><use href="site/icons.svg#{icon[3:]}"/></svg>{tool}</button>')
    half = len(out) // 2
    return "\n".join(['<div class="side">', *out[:half], "</div>", '<div class="side">', *out[half:], "</div>"])


def groups():
    out = []
    for n, (key, title, own) in enumerate(kit.groups):
        mine = [(name, ids) for g, name, ids in kit.shelves if g == key]
        count = sum(len(ids) for _, ids in mine)
        place = f'style="--h:{kit.HUES[key]};--row:{n // 2 * 2 + 1}"'
        side = "second" if n % 2 else "first"
        out.append(
            f'<h3 class="tab {side}" {place}><button type="button" aria-expanded="false" aria-controls="group-{key}"><svg class="plug-icon" viewBox="0 0 74 58"><use href="site/icons.svg#hexagon"/>'
            f'<use class="glyph" href="site/icons.svg#{own[3:]}" x="22" y="14" width="30" height="30"/></svg><b>{title}</b><i>{count}</i>'
            f'<svg class="more"><use href="site/icons.svg#keyboard_arrow_down"/></svg></button></h3>'
        )
        out.append(f'<div class="panel {side}" id="group-{key}" {place} hidden>')
        for name, ids in mine:
            out.append(f"<h4>{name}</h4><ul>")
            for i in ids:
                tool, line, icon = kit.tools[i]
                out.append(f'<li><svg><use href="site/icons.svg#{icon[3:]}"/></svg><p><b>{tool}</b>{line}</p></li>')
            out.append("</ul>")
        out.append("</div>")
    return "\n".join(out)


def symbol(name, icon):
    xml = open(f"{kit.APP}res/drawable/{icon}.xml").read()
    box = float(re.search(r'viewportWidth="([\d.]+)"', xml)[1])
    down = float((re.search(r'translateY="([\d.]+)"', xml) or [0, 0])[1])
    path = " ".join(re.findall(r'pathData="([^"]+)"', xml))
    move = f' transform="translate(0 {down:g})"' if down else ""
    return f'<symbol id="{name}" viewBox="0 0 {box:g} {box:g}"><path fill-rule="evenodd"{move} d="{path}"/></symbol>'


def fill(page, name, text):
    start, end = f"<!-- {name} -->", f"<!-- /{name} -->"
    return page[: page.index(start) + len(start)] + "\n" + text + "\n" + page[page.index(end) :]


page = open("docs/index.html").read()
for name, text in (("looks", filters()), ("outlet", outlet()), ("tiles", tiles()), ("tools", groups())):
    page = fill(page, name, text)
open("docs/index.html", "w").write(page)

own = {"hexagon", "face", "cookie", "clover", "pause"}
used = sorted(set(re.findall(r"icons\.svg#([\w-]+)", page + open(OUT + "toys.js").read())) - own)
with open(OUT + "icons.svg", "w") as sheet:
    sheet.write('<svg xmlns="http://www.w3.org/2000/svg">\n')
    sheet.write(f'<symbol id="hexagon" viewBox="0 0 74 58"><path d="{kit.socket(37, 29, 74, 58, 10)}"/></symbol>\n')
    sheet.write('<symbol id="face" viewBox="0 0 74 58"><circle cx="25" cy="24" r="4.6"/><circle cx="49" cy="24" r="4.6"/><circle cx="37" cy="35" r="4.6"/></symbol>\n')
    sheet.write(f'<symbol id="cookie" viewBox="0 0 100 100"><path d="{kit.cookie(50, 50, 100, 9, 0.05)}"/></symbol>\n')
    sheet.write(f'<symbol id="clover" viewBox="0 0 100 100"><path d="{kit.cookie(50, 50, 100, 4, 0.09)}"/></symbol>\n')
    sheet.write('<symbol id="pause" viewBox="0 0 24 24"><rect x="6" y="5" width="4.5" height="14" rx="1.5"/><rect x="13.5" y="5" width="4.5" height="14" rx="1.5"/></symbol>\n')
    sheet.write("\n".join(symbol(n, "ic_" + n) for n in used) + "\n</svg>\n")

font = TTFont(kit.APP + "assets/fonts/gabarito.ttf", recalcTimestamp=False)
font.flavor = "woff2"
font.save(OUT + "gabarito.woff2")
shutil.copy(kit.APP + "assets/licenses/gabarito-OFL.txt", OUT + "gabarito-OFL.txt")
for name in SCREENS:
    Image.open(f"docs/{name}.png").convert("RGB").save(f"{OUT}{name}.webp", quality=86, method=6)
print(len(used), "icons on the website")
