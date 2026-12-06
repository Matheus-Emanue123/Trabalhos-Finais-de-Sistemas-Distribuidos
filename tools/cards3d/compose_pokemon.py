"""
Monta o deck Pokémon: moldura renderizada no Blender + imagem fornecida pelo usuário.
Uso: python tools/cards3d/compose_pokemon.py <pasta com as imagens>
As imagens são procuradas pelo nome (gengar.png, Pikachu.png...; maiúsculas não importam).
Saída: web/img/cards/pokemon/NN.webp e back.webp
"""
import os, sys, shutil
from PIL import Image, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
FR = os.path.join(HERE, 'out', 'frames', 'pokemon')
OUT = os.path.join(ROOT, 'web', 'img', 'cards', 'pokemon')
KEYS = ['gengar', 'pikachu', 'gardevoir', 'greninja', 'lucario', 'eevee', 'mew', 'bulbasaur', 'charmander', 'squirtle',
        'dragonite', 'snorlax', 'charizard', 'blastoise', 'venusaur', 'lapras', 'butterfree', 'cubone', 'alakazam', 'ditto']
WIN = (46, 118, 408, 442)  # janela da arte, px na carta 500x700

if len(sys.argv) < 2:
    sys.exit('Uso: python tools/cards3d/compose_pokemon.py <pasta com as imagens>')
src = sys.argv[1]
files = {os.path.splitext(f)[0].lower().replace('é', 'e'): os.path.join(src, f) for f in os.listdir(src)
         if f.lower().endswith(('.png', '.webp', '.jpg', '.jpeg'))}
os.makedirs(OUT, exist_ok=True)
missing = []
for i, key in enumerate(KEYS):
    card = Image.open(os.path.join(FR, '%02d.png' % i)).convert('RGBA')
    S = card.width / 500
    if key in files:
        art = Image.open(files[key]).convert('RGBA')
        bb = art.getchannel('A').point(lambda a: 255 if a > 8 else 0).getbbox() or (0, 0, art.width, art.height)
        art = art.crop(bb)
        x, y, w, h = [v * S for v in WIN]
        pad = 28 * S
        k = min((w - 2 * pad) / art.width, (h - 2 * pad) / art.height)
        art = art.resize((int(art.width * k), int(art.height * k)), Image.LANCZOS)
        ox, oy = int(x + (w - art.width) / 2), int(y + (h - art.height) / 2)
        sh = Image.new('RGBA', card.size, (0, 0, 0, 0))
        a = art.getchannel('A').point(lambda v: int(v * .45))
        blk = Image.new('RGBA', art.size, (10, 20, 30, 255)); blk.putalpha(a)
        sh.paste(blk, (ox + int(10 * S), oy + int(14 * S)), blk)
        sh = sh.filter(ImageFilter.GaussianBlur(9 * S))
        card = Image.alpha_composite(card, sh)
        card.alpha_composite(art, (ox, oy))
    else:
        missing.append(key)
    card.resize((640, 896), Image.LANCZOS).save(os.path.join(OUT, '%02d.webp' % i), 'WEBP', quality=90, method=6)
back = Image.open(os.path.join(FR, 'back.png')).convert('RGBA')
ball = next((files[k] for k in ('pokebola', 'pokeball', 'pokébola', 'back', 'verso') if k in files), None)
if ball:  # verso: imagem do usuário no nicho circular (centro 250,315 px; raio ~175 px)
    S = back.width / 500
    art = Image.open(ball).convert('RGBA')
    art = art.crop(art.getchannel('A').point(lambda a: 255 if a > 8 else 0).getbbox())
    d = int(300 * S)
    art = art.resize((d, int(d * art.height / art.width)), Image.LANCZOS)
    ox, oy = int(250 * S - art.width / 2), int(315 * S - art.height / 2)
    sh = Image.new('RGBA', back.size, (0, 0, 0, 0))
    blk = Image.new('RGBA', art.size, (20, 5, 8, 255)); blk.putalpha(art.getchannel('A').point(lambda v: int(v * .5)))
    sh.paste(blk, (ox + int(10 * S), oy + int(14 * S)), blk)
    back = Image.alpha_composite(back, sh.filter(ImageFilter.GaussianBlur(9 * S)))
    back.alpha_composite(art, (ox, oy))
else:
    missing.append('pokebola (verso)')
back.resize((640, 896), Image.LANCZOS).save(os.path.join(OUT, 'back.webp'), 'WEBP', quality=90, method=6)
print('verso:', 'pokebola' if ball else 'sem imagem')
print('ok; faltando:', missing or 'nenhuma')
