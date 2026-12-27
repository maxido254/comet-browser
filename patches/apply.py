#!/usr/bin/env python3
"""Turns Comet's blue colours and its logo/icon images purple. Run by the Apply patch workflow."""
import colorsys, importlib, pathlib, re, site, subprocess, sys

HUE = 262 / 360
ROOTS = ['app', 'desktop', 'tv', 'klite', 'branding']
SKIP = {'.git', 'node_modules', 'test', 'dist', 'libs'}
TEXT = {'.js', '.html', '.css', '.svg', '.json', '.xml', '.kt', '.java'}
IMAGES = {'.png', '.ico', '.webp', '.jpg', '.jpeg'}


def shift(r, g, b):
    h, l, s = colorsys.rgb_to_hls(r / 255, g / 255, b / 255)
    blue = 170 / 360 <= h <= 250 / 360 and s > 0.08
    amber = (r, g, b) == (255, 201, 138)
    if not (blue or amber):
        return r, g, b
    return tuple(round(c * 255) for c in colorsys.hls_to_rgb(HUE, l, s))


def hexed(value, alpha_first):
    if len(value) == 8:
        head, rgb, tail = (value[:2], value[2:], '') if alpha_first else ('', value[:6], value[6:])
    else:
        head, rgb, tail = '', value, ''
    new = shift(*(int(rgb[i:i + 2], 16) for i in (0, 2, 4)))
    return head + '%02X%02X%02X' % new + tail


def recolour_text(path):
    old = path.read_text(encoding='utf-8')
    argb = path.suffix in {'.xml', '.kt', '.java'}
    new = re.sub(r'#([0-9a-fA-F]{8}|[0-9a-fA-F]{6})\b', lambda m: '#' + hexed(m[1], argb), old)
    new = re.sub(r'\b0x([0-9a-fA-F]{8})\b(?=L?\)|\.toInt)', lambda m: '0x' + hexed(m[1], True), new)
    new = re.sub(r'(rgba?\(\s*|Color\.rgb\(\s*)(\d{1,3})\s*,\s*(\d{1,3})\s*,\s*(\d{1,3})',
                 lambda m: m[1] + ','.join(map(str, shift(int(m[2]), int(m[3]), int(m[4])))), new)
    if path.name == 'colors.xml':
        new = re.sub(r'(name="ic_launcher_background">)#\w+', r'\g<1>#2A1D47', new)
    if new != old:
        path.write_text(new, encoding='utf-8')
        print('recoloured', path)


def recolour_image(path, Image):
    img = Image.open(path)
    fmt = img.format
    sizes = sorted(img.info.get('sizes', [])) if fmt == 'ICO' else []
    if sizes:
        img.size = sizes[-1]
    rgba = img.convert('RGBA')
    hsv = rgba.convert('RGB').convert('HSV')
    h, s, v = hsv.split()
    h = h.point(lambda _: round(HUE * 255))
    out = Image.merge('HSV', (h, s, v)).convert('RGBA')
    out.putalpha(rgba.getchannel('A'))
    if fmt == 'ICO':
        out.save(path, format='ICO', sizes=sizes)
    elif fmt == 'JPEG':
        out.convert('RGB').save(path, format='JPEG', quality=92)
    else:
        out.save(path, format=fmt)
    print('recoloured', path)


def main():
    subprocess.check_call([sys.executable, '-m', 'pip', 'install', '-q', '--user', '--break-system-packages', 'pillow'])
    sys.path.append(site.getusersitepackages())
    importlib.invalidate_caches()
    from PIL import Image
    for root in ROOTS:
        for path in pathlib.Path(root).rglob('*'):
            if not path.is_file() or SKIP & set(path.parts):
                continue
            ext = path.suffix.lower()
            if ext in TEXT and path.name not in {'package-lock.json'}:
                recolour_text(path)
            elif ext in IMAGES:
                recolour_image(path, Image)


if __name__ == '__main__':
    main()
