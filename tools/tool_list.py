#!/usr/bin/env python3
"""Writes the tool list in the README and draws its pictures, the Download button too, from the app's own names, icons, plugs and font.
Run it after adding, moving or renaming a tool. Needs fontTools."""
import html
import math
import os
import re
import shutil

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

os.chdir(os.path.dirname(os.path.abspath(__file__)) + "/..")
APP = "app/src/main/"
OUT = "docs/tools/"
W, H = 1640, 128
HUES = dict(SCREEN=25, LOOK=305, APPS=0, POWER=145, NETWORK=250, SOUND=60, TRICKS=100, TINKER=195)


def color(light, strength, hue):
    """OKLCH to hex."""
    a, b = strength * math.cos(math.radians(hue)), strength * math.sin(math.radians(hue))
    l = (light + 0.3963377774 * a + 0.2158037573 * b) ** 3
    m = (light - 0.1055613458 * a - 0.0638541728 * b) ** 3
    s = (light - 0.0894841775 * a - 1.2914855480 * b) ** 3
    rgb = (
        4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
        -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
        -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
    )
    curve = lambda x: 12.92 * x if x <= 0.0031308 else 1.055 * x ** (1 / 2.4) - 0.055
    return "#" + "".join(f"{round(255 * min(1, max(0, curve(max(0, x))))):02x}" for x in rgb)


def words(font, text, x, y, size, spacing=0.0):
    """Text as shapes, because GitHub doesn't have the font. Also says where it ends."""
    glyphs, names, scale = font.getGlyphSet(), font.getBestCmap(), size / font["head"].unitsPerEm
    out = []
    for letter in text:
        glyph = glyphs[names[ord(letter)]]
        pen = SVGPathPen(glyphs, lambda v: f"{v:.0f}")
        glyph.draw(pen)
        out.append(f'<path transform="translate({x:.1f} {y}) scale({scale:.4f} {-scale:.4f})" d="{pen.getCommands()}"/>')
        x += glyph.width * scale + spacing * size
    return "".join(out), x


def socket(x, y, w, h, corner):
    """The app's six sided socket, with round corners."""
    nose = min(h * 0.30, w * 0.24)
    left, right, top, bottom = x - w / 2, x + w / 2, y - h / 2, y + h / 2
    points = [(left, y), (left + nose, top), (right - nose, top), (right, y), (right - nose, bottom), (left + nose, bottom)]
    path = ""
    for i, (px, py) in enumerate(points):
        (ax, ay), (bx, by) = points[i - 1], points[(i + 1) % 6]
        da, db = math.hypot(ax - px, ay - py), math.hypot(bx - px, by - py)
        start = px + (ax - px) * corner / da, py + (ay - py) * corner / da
        end = px + (bx - px) * corner / db, py + (by - py) * corner / db
        path += f"{'L' if path else 'M'}{start[0]:.1f} {start[1]:.1f}Q{px:.1f} {py:.1f} {end[0]:.1f} {end[1]:.1f}"
    return path + "Z"


def icon(name, x, y, size, fill, extra=""):
    xml = open(f"{APP}res/drawable/{name}.xml").read()
    box = float(re.search(r'viewportWidth="([\d.]+)"', xml)[1])
    down = float((re.search(r'translateY="([\d.]+)"', xml) or [0, 0])[1])
    path = " ".join(re.findall(r'pathData="([^"]+)"', xml))
    k = size / box
    return f'<path fill="{fill}"{extra} transform="translate({x - size / 2:.1f} {y - size / 2 + down * k:.1f}) scale({k:.4f})" d="{path}"/>'


def cookie(x, y, size, bumps, deep):
    """A round shape with soft bumps, like the app's own nine sided one."""
    points = []
    for i in range(180):
        turn = math.tau * i / 180
        far = size / 2 * (1 - deep + deep * math.cos(bumps * turn))
        points.append(f"{x + far * math.sin(turn):.1f} {y - far * math.cos(turn):.1f}")
    return "M" + "L".join(points) + "Z"


def start(bold):
    """The Download button, and the numbers of the steps under it. Yellow, like the app's icon."""
    yellow, ink = "#ffc21a", "#261a00"
    os.makedirs("docs/start", exist_ok=True)

    def save(name, w, h, parts):
        body = "\n".join(parts)
        open(f"docs/start/{name}.svg", "w").write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}">\n{body}\n</svg>\n')

    text, end = words(bold, "Download", 164, 100, 68, -0.015)
    w = round(end) + 60
    save("download", w, 152, [
        f'<rect width="{w}" height="152" rx="76" fill="{yellow}"/>',
        f'<path fill="{ink}" d="{cookie(78, 76, 112, 9, 0.05)}"/>',
        icon("ic_download", 78, 75, 72, yellow),
        f'<g fill="{ink}">{text}</g>',
    ])
    shapes = [cookie(48, 48, 94, 9, 0.05), cookie(48, 48, 96, 4, 0.09), socket(48, 48, 96, 84, 16)]
    for n, shape in enumerate(shapes, 1):
        _, wide = words(bold, str(n), 0, 0, 50)
        number, _ = words(bold, str(n), 48 - wide / 2, 65, 50)
        save(n, 96, 96, [f'<path fill="{yellow}" d="{shape}"/>', f'<g fill="{ink}">{number}</g>'])


def paints(hue, dark):
    """Lightness and strength of every part, in GitHub's light and dark look."""
    parts = dict(
        back=(0.90, 0.062, 0.275, 0.045),
        cable=(0.62, 0.115, 0.60, 0.10),
        plug=(0.46, 0.135, 0.83, 0.095),
        sign=(1, 0, 0.25, 0.06),
        title=(0.27, 0.07, 0.95, 0.025),
        count=(0.46, 0.135, 0.80, 0.095),
        cell=(0.845, 0.085, 0.345, 0.06),
        tool=(0.56, 0.12, 0.70, 0.10),
    )
    return {k: color(*(v[2:] if dark else v[:2]), hue) for k, v in parts.items()}


def banner(key, title, own, icons, bold, medium, dark):
    c = paints(HUES[key], dark)
    name, end = words(bold, title, 218, H / 2 + 21, 60, -0.02)
    count, end = words(medium, f"{len(icons)} tools", end + 26, H / 2 + 21, 44)
    mid, x = H / 2, 122
    out = [
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}">',
        f'<clipPath id="c"><rect width="{W}" height="{H}" rx="40"/></clipPath><g clip-path="url(#c)">',
        f'<rect width="{W}" height="{H}" fill="{c["back"]}"/>',
    ]
    # The tools of the group as small sockets, like on the app's own card. They fade toward the name.
    w, h, gap = 84, 74, 8
    n = 0
    for col in range(10):
        for row in range(-1, 3):
            cx = W - 56 - col * (w * 0.75 + gap * 0.87)
            cy = mid + (row - (0.5 if col % 2 else 0)) * (h + gap)
            if cx - w / 2 < end + 30 or not -h / 2 < cy < H + h / 2:
                continue
            see = min(1, 1.2 - col * 0.115)
            out.append(f'<path fill="{c["cell"]}" opacity="{see:.2f}" d="{socket(cx, cy, w, h, 14)}"/>')
            out.append(icon(icons[n % len(icons)], cx, cy, 38, c["tool"], f' opacity="{see:.2f}"'))
            n += 1
    # The plug, with the cable that comes in from the edge.
    out += [
        f'<path d="M-20 {H * 0.92}C40 {H * 0.95} 24 {mid} {x - 40} {mid}" fill="none" stroke="{c["cable"]}" stroke-width="13"/>',
        f'<path fill="{c["plug"]}" d="{socket(x, mid, 112, 94, 18)}"/>',
        icon(own, x, mid, 54, c["sign"]),
        f'<g fill="{c["title"]}">{name}</g><g fill="{c["count"]}">{count}</g>',
        "</g></svg>",
    ]
    file = title.split()[0].lower() + ("-dark" if dark else "")
    open(f"{OUT}{file}.svg", "w").write("\n".join(out) + "\n")


def badge(key, name):
    """The icon of a tool in a socket."""
    file = f"icons/{key.lower()}-{name[3:]}.svg"
    if not os.path.exists(OUT + file):
        shape = f'<path fill="{color(0.55, 0.13, HUES[key])}" d="{socket(42, 38, 84, 74, 14)}"/>'
        with open(OUT + file, "w") as out:
            out.write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 84 76">{shape}{icon(name, 42, 38, 44, "#fff")}</svg>\n')
    return OUT + file


def image(src, width, alt="", more=""):
    """In a <picture>, because GitHub makes a link of any other image."""
    return f'<picture>{more}<img src="{src}" width="{width}" align="middle" alt="{alt}"></picture>'


def listing(key, title, shelves, tools):
    """One group of the README: a picture to click on, and a table with its tools."""
    file = OUT + title.split()[0].lower()
    count = sum(len(ids) for _, ids in shelves)
    dark = f'<source media="(prefers-color-scheme: dark)" srcset="{file}-dark.svg">'
    out = ["<details>", f"<summary>{image(file + '.svg', '95%', f'{title}, {count} tools', dark)}</summary>", "<br>", "<table>"]
    for name, ids in shelves:
        # The line is as wide as the page, so the table is too, and it still fits a phone.
        out.append(f'<tr><th colspan="4" align="left"><picture><img src="{OUT}icons/{key.lower()}.svg" width="800" alt=""></picture><br>{name}</th></tr>')
        cells = [f'<td width="62">{image(badge(key, tools[i][2]), 36)}</td><td><b>{tools[i][0]}</b><br><sub>{tools[i][1]}</sub></td>' for i in ids]
        for i in range(0, len(cells), 2):
            out.append("<tr>" + "".join(cells[i : i + 2]) + "<td></td><td></td>" * (len(cells[i : i + 2]) % 2) + "</tr>")
    with open(f"{OUT}icons/{key.lower()}.svg", "w") as line:
        line.write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 800 4"><rect width="800" height="4" rx="2" fill="{color(0.55, 0.13, HUES[key])}"/></svg>\n')
    return "\n".join(out + ["</table>", "</details>"]) + "\n\n"


source = open(APP + "kotlin/io/github/adrielggmotion/toolbox/Toolbox.kt").read()
quoted = r'"((?:[^"\\]|\\.)*)"'
found = re.findall(rf'Tool\(\s*"(\w+)",\s*Group\.\w+,\s*{quoted},\s*{quoted},\s*R\.drawable\.(\w+)', source)
tools = {i: (html.escape(name, False), html.escape(line, False), icon) for i, name, line, icon in found}
groups = re.findall(r'^    (\w+)\("([^"]+)", R\.drawable\.(\w+)\)', source, re.M)[: len(HUES)]
shelves = [(g, name, ids.split()) for g, name, ids in re.findall(rf'Shelf\(\s*Group\.(\w+),\s*{quoted},\s*{quoted}', source)]
fonts = [instantiateVariableFont(TTFont(APP + "assets/fonts/gabarito.ttf"), {"wght": w}) for w in (800, 600)]
shutil.rmtree(OUT, ignore_errors=True)
os.makedirs(OUT + "icons")
start(fonts[0])
text = ""
for key, title, own in groups:
    mine = [(name, ids) for g, name, ids in shelves if g == key]
    icons = [tools[i][2] for _, ids in mine for i in ids]
    for dark in (False, True):
        banner(key, title, own, icons, *fonts, dark)
    text += listing(key, title, mine, tools)
    print(f"{title}: {len(icons)} tools")
readme = open("README.md").read()
top, end = readme.index("<details>"), readme.index("## Good to know")
open("README.md", "w").write(readme[:top] + text + readme[end:])
