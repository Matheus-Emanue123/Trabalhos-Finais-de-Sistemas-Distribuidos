"""Converte os renders PNG (mestres) em WebP 640x896 para o jogo: web/img/cards/<deck>/<id>.webp"""
import os, sys, shutil
from PIL import Image
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
WEB = os.path.join(ROOT, 'web', 'img', 'cards')
MASTER = os.path.join(HERE, 'out', 'renders')
for deck in ('zodiac',):
    src = os.path.join(WEB, deck)
    os.makedirs(os.path.join(MASTER, deck), exist_ok=True)
    for f in sorted(os.listdir(src)):
        if not f.endswith('.png'):
            continue
        p = os.path.join(src, f)
        im = Image.open(p).convert('RGBA').resize((640, 896), Image.LANCZOS)
        im.save(os.path.join(src, f[:-4] + '.webp'), 'WEBP', quality=90, method=6)
        shutil.move(p, os.path.join(MASTER, deck, f))
print('ok')
