"""make_icons.py <A|B|C> <app res dir>: writes adaptive icon layers (PNG per density) + status-bar icon."""
import sys, json, os, io, cairosvg
from PIL import Image
k, res = sys.argv[1], sys.argv[2]
icons = json.load(open(os.path.join(os.path.dirname(__file__), 'icons.json')))
body = icons[k]
bg_rect, fg = body.split('/>', 1)
bg_color = bg_rect.split('fill="')[1].split('"')[0]
def png(svg_inner, px):
    s = f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" width="{px}" height="{px}">{svg_inner}</svg>'
    return Image.open(io.BytesIO(cairosvg.svg2png(bytestring=s.encode()))).convert('RGBA')
dens = {'mdpi':1, 'hdpi':1.5, 'xhdpi':2, 'xxhdpi':3, 'xxxhdpi':4}
for d, f in dens.items():
    p = os.path.join(res, f'mipmap-{d}'); os.makedirs(p, exist_ok=True)
    png(fg, int(108*f)).save(os.path.join(p, 'ic_launcher_fg.png'))
    # legacy full icon (48dp, rounded square) for anything that asks for a plain bitmap
    full = png(body, int(48*f)); full.save(os.path.join(p, 'ic_launcher_full.png'))
    # status-bar icon: white silhouette of the foreground, 24dp
    sil = png(fg, int(24*f*108/74)).crop(None)
    w = sil.size[0]; c = (w - int(24*f))//2
    sil = sil.crop((c, c, c+int(24*f), c+int(24*f)))
    a = sil.split()[3]; white = Image.new('RGBA', sil.size, (255,255,255,0)); white.putalpha(a)
    q = os.path.join(res, f'drawable-{d}'); os.makedirs(q, exist_ok=True)
    white.save(os.path.join(q, 'ic_stat_app.png'))
os.makedirs(os.path.join(res, 'mipmap-anydpi-v26'), exist_ok=True)
xml = f'''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_bg"/>
    <foreground android:drawable="@mipmap/ic_launcher_fg"/>
    <monochrome android:drawable="@mipmap/ic_launcher_fg"/>
</adaptive-icon>
'''
for n in ('ic_launcher', 'ic_launcher_round'):
    open(os.path.join(res, 'mipmap-anydpi-v26', n + '.xml'), 'w').write(xml)
open(os.path.join(res, 'values', 'icon_colors.xml'), 'w').write(
    f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_bg">{bg_color}</color>\n</resources>\n')
print('ok', k, bg_color)
