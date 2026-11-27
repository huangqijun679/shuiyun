"""三张合集封面：和 App 图标同一套画法（2000×2000 画布，地平线约 62%，渐变天空 + 水面倒影 + 光晕 + 星星 + 远岛）。"""
import math
import random
import sys

OUT = sys.argv[1]
H = 1240  # 地平线


def stars(seed, n, avoid, color="#FFFFFF", ymax=1080):
    random.seed(seed)
    out = []
    for _ in range(n):
        x, y = random.uniform(80, 1920), random.uniform(80, ymax)
        if any((x - ax) ** 2 + (y - ay) ** 2 < ar ** 2 for ax, ay, ar in avoid):
            continue
        r = random.choice([4, 5, 6, 7, 9, 11])
        out.append(f'<circle cx="{x:.0f}" cy="{y:.0f}" r="{r}" fill="{color}" fill-opacity="{random.uniform(.25, .85):.2f}"/>')
    return "".join(out)


def sparkle(x, y, s, o=.9, color="#FFFFFF"):
    k = s * .22
    return (f'<path d="M{x},{y-s}L{x+k:.1f},{y-k:.1f}L{x+s},{y}L{x+k:.1f},{y+k:.1f}L{x},{y+s}'
            f'L{x-k:.1f},{y+k:.1f}L{x-s},{y}L{x-k:.1f},{y-k:.1f}Z" fill="{color}" fill-opacity="{o}"/>')


def reflection(seed, cx, w0, color, o0=.75, y0=1290, y1=1850):
    random.seed(seed)
    out, y, w, o = [], y0, w0, o0
    while y < y1:
        j = random.uniform(-22, 22)
        out.append(f'<rect x="{cx-w/2+j:.0f}" y="{y:.0f}" width="{w:.0f}" height="14" rx="7" fill="{color}" fill-opacity="{o:.2f}"/>')
        y += random.uniform(34, 52); w *= random.uniform(.80, 1.02); o *= .88
    return f'<g clip-path="url(#seaclip)">{"".join(out)}</g>'


def ripples(cx, cy, color):
    return (f'<g fill="none" stroke="{color}" stroke-linecap="round">'
            f'<ellipse cx="{cx}" cy="{cy}" rx="470" ry="58" stroke-opacity=".22" stroke-width="10"/>'
            f'<ellipse cx="{cx}" cy="{cy+18}" rx="640" ry="92" stroke-opacity=".12" stroke-width="9"/></g>')


def waves(color, o=.18):
    return (f'<path d="M260,1520H520M340,1600H480M1240,1700H1580M1360,1780H1520M820,1460H980M180,1720H360" '
            f'fill="none" stroke="{color}" stroke-opacity="{o}" stroke-width="12" stroke-linecap="round"/>')


def frame(sky, sea, halo, horizon, body):
    """sky/sea: [(offset, color)]；halo: (cx, cy, r, color, opacity)；horizon: (color, opacity)"""
    def stops(lst):
        return "".join(f'<stop offset="{o}" stop-color="{c}"/>' for o, c in lst)
    hx, hy, hr, hc, ho = halo
    return f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 2000 2000" width="2000" height="2000">
<defs>
 <linearGradient id="sky" x1="0" y1="0" x2="0" y2="1">{stops(sky)}</linearGradient>
 <linearGradient id="sea" x1="0" y1="0" x2="0" y2="1">{stops(sea)}</linearGradient>
 <radialGradient id="halo" cx="{hx}" cy="{hy}" r="{hr}" gradientUnits="userSpaceOnUse">
  <stop offset="0" stop-color="{hc}" stop-opacity="{ho}"/><stop offset=".35" stop-color="{hc}" stop-opacity="{ho/3:.2f}"/>
  <stop offset="1" stop-color="{hc}" stop-opacity="0"/></radialGradient>
 <radialGradient id="horizon" cx="1000" cy="{H}" r="900" gradientUnits="userSpaceOnUse"
   gradientTransform="translate(0 {H}) scale(1 .28) translate(0 -{H})">
  <stop offset="0" stop-color="{horizon[0]}" stop-opacity="{horizon[1]}"/><stop offset="1" stop-color="{horizon[0]}" stop-opacity="0"/></radialGradient>
 <filter id="glow" x="-60%" y="-60%" width="220%" height="220%"><feGaussianBlur stdDeviation="38"/></filter>
 <filter id="glow2" x="-60%" y="-60%" width="220%" height="220%"><feGaussianBlur stdDeviation="80"/></filter>
 <filter id="soft" x="-20%" y="-50%" width="140%" height="200%"><feGaussianBlur stdDeviation="14"/></filter>
 <clipPath id="seaclip"><rect x="0" y="{H}" width="2000" height="{2000-H}"/></clipPath>
 <clipPath id="skyclip"><rect x="0" y="0" width="2000" height="{H}"/></clipPath>
</defs>
<rect width="2000" height="2000" fill="url(#sky)"/>
<rect width="2000" height="2000" fill="url(#halo)"/>
{body["sky"]}
<rect y="{H}" width="2000" height="{2000-H}" fill="url(#sea)"/>
<rect width="2000" height="2000" fill="url(#horizon)"/>
{body["sea"]}
</svg>'''


def far_islands(c1, c2):
    return (f'<path d="M0,{H}V1196C120,1170 230,1150 330,1162C420,1172 470,1200 560,1214C640,1226 700,1232 760,{H}Z" fill="{c1}" fill-opacity=".85"/>'
            f'<path d="M1500,{H}C1600,1210 1700,1194 1790,1198C1880,1202 1950,1218 2000,1228V{H}Z" fill="{c2}" fill-opacity=".8"/>')


def clouds(color, items):
    return f'<g filter="url(#soft)" fill="{color}">' + "".join(
        f'<ellipse cx="{x}" cy="{y}" rx="{rx}" ry="{ry}" fill-opacity="{o}"/>' for x, y, rx, ry, o in items) + "</g>"


# ---------------- 我喜欢：粉紫暮色里升起的心形月亮 ----------------
HEART = "M0,-260C-60,-420 -330,-400 -330,-180C-330,-20 -150,120 0,250C150,120 330,-20 330,-180C330,-400 60,-420 0,-260Z"


def love():
    cx, cy = 1000, 700
    sky = (f'{stars(11, 40, [(cx, cy, 480)])}{sparkle(1600, 330, 26)}{sparkle(380, 420, 20)}{sparkle(1700, 900, 16, .7)}'
           + clouds("#FFD3E4", [(640, 980, 420, 28, .22), (1420, 1030, 340, 22, .18), (1200, 520, 260, 16, .12)])
           + f'<g transform="translate({cx} {cy})">'
           f'<path d="{HEART}" transform="scale(1.25)" fill="#FF9EC4" fill-opacity=".55" filter="url(#glow2)"/>'
           f'<path d="{HEART}" fill="url(#heartfill)"/>'
           f'<path d="M-250,-200C-250,-300 -170,-350 -90,-330" fill="none" stroke="#FFFFFF" stroke-opacity=".85" stroke-width="22" stroke-linecap="round"/>'
           f'<path d="{HEART}" fill="none" stroke="#FFFFFF" stroke-opacity=".5" stroke-width="8"/></g>'
           + far_islands("#7A2C6E", "#6A2462"))
    sea = (reflection(12, cx, 300, "#FFC2DA", .8) + ripples(cx, 1352, "#FFC9E0") + waves("#FFD0E4")
           + '<g fill="#FFE3EE"><rect x="560" y="1500" width="70" height="12" rx="6" fill-opacity=".3"/>'
             '<rect x="1360" y="1560" width="90" height="12" rx="6" fill-opacity=".25"/></g>')
    svg = frame([(0, "#140821"), (.35, "#3A1550"), (.55, "#8A2F78"), (.62, "#F07AA6")],
                [(0, "#B8487F"), (.35, "#5E1F5A"), (1, "#1E0A2A")],
                (cx, cy, 760, "#FFB3D1", .45), ("#FFC0D8", .6), {"sky": sky, "sea": sea})
    return svg.replace("</defs>", '<radialGradient id="heartfill" cx="-80" cy="-200" r="520" gradientUnits="userSpaceOnUse">'
                       '<stop offset="0" stop-color="#FFFFFF"/><stop offset=".55" stop-color="#FFE1EC"/><stop offset="1" stop-color="#FFB0CD"/></radialGradient></defs>')


# ---------------- 已下载：光柱带着箭头落到亮着灯的小岛 ----------------
def downloaded():
    cx = 1000
    beam = ('<path d="M880,200L1120,200L1240,1250L760,1250Z" fill="url(#beam)"/>'
            '<path d="M960,200L1040,200L1080,1250L920,1250Z" fill="url(#beam)" fill-opacity=".8"/>')
    arrow = ('<g filter="url(#glow)" fill="#BFD6FF" fill-opacity=".7"><circle cx="1000" cy="560" r="230"/></g>'
             '<circle cx="1000" cy="560" r="210" fill="url(#orb)"/>'
             '<path d="M960,420H1040V580H1120L1000,720L880,580H960Z" fill="#2C4EB2"/>'
             '<path d="M800,520C810,440 870,385 940,370" fill="none" stroke="#FFFFFF" stroke-opacity=".9" stroke-width="18" stroke-linecap="round"/>')
    sky = (f'{stars(21, 46, [(cx, 560, 330)])}{sparkle(1560, 320, 26)}{sparkle(420, 380, 20)}{sparkle(1720, 820, 16, .7)}'
           + clouds("#C7D7FF", [(560, 900, 380, 26, .2), (1460, 960, 320, 22, .15)])
           + f'<g clip-path="url(#skyclip)">{beam}</g>' + arrow + far_islands("#2E4A9C", "#2A4596"))
    isle = ('<ellipse cx="1000" cy="1356" rx="380" ry="34" fill="#0A1440" fill-opacity=".55"/>'
            '<path d="M640,1352C740,1250 860,1200 1000,1192C1140,1200 1260,1250 1360,1352Z" fill="url(#isle)"/>'
            '<path d="M668,1330C760,1252 870,1210 1000,1204C1060,1202 1110,1208 1150,1218" fill="none" stroke="#D6E3FF" stroke-opacity=".7" stroke-width="12" stroke-linecap="round"/>'
            # 小木屋，窗户亮着暖光
            '<g filter="url(#glow)" fill="#FFC56B" fill-opacity=".55"><rect x="1050" y="1130" width="110" height="80"/></g>'
            '<path d="M1030,1218V1140L1105,1080L1180,1140V1218Z" fill="#0E1C55"/>'
            '<path d="M1018,1146L1105,1074L1192,1146" fill="none" stroke="#D6E3FF" stroke-opacity=".6" stroke-width="10" stroke-linecap="round" stroke-linejoin="round"/>'
            '<rect x="1078" y="1150" width="54" height="44" rx="6" fill="#FFD27A"/>'
            '<path d="M1105,1150V1194M1078,1172H1132" stroke="#0E1C55" stroke-width="6"/>')
    sea = (reflection(22, cx, 260, "#DCE7FF", .7) + ripples(cx, 1352, "#BFD3FF") + waves("#BFD3FF") + isle
           + '<g fill="#FFD27A"><rect x="1080" y="1390" width="50" height="10" rx="5" fill-opacity=".35"/>'
             '<rect x="1070" y="1424" width="70" height="9" rx="4.5" fill-opacity=".2"/></g>')
    svg = frame([(0, "#050820"), (.35, "#0F1C55"), (.55, "#26418F"), (.62, "#5677C9")],
                [(0, "#2C4CA0"), (.35, "#16296B"), (1, "#070E33")],
                (cx, 560, 700, "#CFE0FF", .42), ("#A9C4FF", .55), {"sky": sky, "sea": sea})
    return svg.replace("</defs>", '<linearGradient id="beam" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#CFE0FF" stop-opacity="0"/>'
                       '<stop offset=".45" stop-color="#CFE0FF" stop-opacity=".16"/><stop offset="1" stop-color="#CFE0FF" stop-opacity=".32"/></linearGradient>'
                       '<radialGradient id="orb" cx="940" cy="480" r="300" gradientUnits="userSpaceOnUse"><stop offset="0" stop-color="#FFFFFF"/>'
                       '<stop offset=".7" stop-color="#EEF3FF"/><stop offset="1" stop-color="#C3D4FF"/></radialGradient>'
                       '<linearGradient id="isle" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#1A2D6E"/><stop offset="1" stop-color="#0A1440"/></linearGradient></defs>')


# ---------------- 最近播放：落日钟面，半沉在海平线上 ----------------
def recent():
    cx, cy, r = 1000, H, 470
    ticks = []
    for i in range(12):
        a = math.radians(i * 30)
        r1, r2 = (r - 40, r - 92) if i % 3 == 0 else (r - 44, r - 74)
        w = 18 if i % 3 == 0 else 10
        ticks.append(f'<path d="M{cx+r1*math.sin(a):.0f},{cy-r1*math.cos(a):.0f}L{cx+r2*math.sin(a):.0f},{cy-r2*math.cos(a):.0f}" '
                     f'stroke="#C2410C" stroke-opacity=".55" stroke-width="{w}" stroke-linecap="round"/>')
    sun = (f'<g filter="url(#glow2)" fill="#FFD08A" fill-opacity=".7"><circle cx="{cx}" cy="{cy}" r="{r+90}"/></g>'
           f'<g clip-path="url(#skyclip)"><circle cx="{cx}" cy="{cy}" r="{r}" fill="url(#sun)"/>{"".join(ticks)}<circle cx="{cx}" cy="{cy-6}" r="26" fill="#9A3412" fill-opacity=".8"/>'
           f'<path d="M{cx},{cy}L{cx-200},{cy-230}" stroke="#9A3412" stroke-opacity=".8" stroke-width="34" stroke-linecap="round"/>'
           f'<path d="M{cx},{cy}L{cx+60},{cy-360}" stroke="#9A3412" stroke-opacity=".8" stroke-width="22" stroke-linecap="round"/>'
           f'<path d="M{cx-r+70},{cy-120}C{cx-r+100},{cy-250} {cx-190},{cy-r+60} {cx-60},{cy-r+40}" fill="none" stroke="#FFFFFF" stroke-opacity=".7" stroke-width="18" stroke-linecap="round"/></g>')
    birds = "".join(f'<path d="M{x-s},{y}q{s/2},{-s*.55} {s},0q{s/2},{-s*.55} {s},0" fill="none" stroke="#5B1E3A" stroke-opacity=".75" stroke-width="{max(6, s/7):.0f}" stroke-linecap="round"/>'
                    for x, y, s in [(1420, 520, 60), (1540, 600, 44), (1340, 640, 36)])
    sky = (stars(31, 18, [(cx, cy, 700)], ymax=520) + sparkle(420, 300, 22, .8)
           + clouds("#FFE2C4", [(560, 820, 420, 30, .35), (1460, 900, 360, 26, .3), (1300, 420, 300, 18, .18)])
           + sun + birds + far_islands("#7C2D4F", "#6E2747"))
    sea = (reflection(32, cx, 520, "#FFD6A3", .85) + waves("#FFD7B0", .25)
           + f'<g fill="#FFE4C4"><rect x="380" y="1480" width="90" height="12" rx="6" fill-opacity=".3"/>'
             f'<rect x="1500" y="1540" width="110" height="12" rx="6" fill-opacity=".25"/></g>')
    svg = frame([(0, "#2A1140"), (.3, "#7A2D5E"), (.5, "#E06A5A"), (.62, "#FFB46B")],
                [(0, "#E07A5F"), (.35, "#8C3557"), (1, "#2A0F2E")],
                (cx, cy, 900, "#FFC98A", .5), ("#FFD39A", .7), {"sky": sky, "sea": sea})
    return svg.replace("</defs>", f'<radialGradient id="sun" cx="{cx-120}" cy="{cy-200}" r="640" gradientUnits="userSpaceOnUse">'
                       '<stop offset="0" stop-color="#FFF6E0"/><stop offset=".6" stop-color="#FFD58A"/><stop offset="1" stop-color="#FF9A4D"/></radialGradient></defs>')


for name, fn in (("cover_love", love), ("cover_downloaded", downloaded), ("cover_recent", recent)):
    open(f"{OUT}/{name}.svg", "w").write(fn())
