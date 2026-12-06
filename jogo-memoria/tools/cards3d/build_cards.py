"""
Modela e renderiza as cartas do Jogo da Memória no Blender (Cycles).

Cada carta é uma peça 3D:
  * Zodíaco: chapa de esmalte com nebulosa procedural e estrelas, moldura em tubo
    de ouro, medalhão com o glifo em relevo, o "ser" do signo em ouro repuxado
    (formas fechadas viram relevo, traços viram filetes), faixa dourada com o nome
    em letras extrudadas.
  * Pokémon: moldura creme acetinada, painel na cor do tipo, placa do nome e nº,
    janela octogonal e selos de tipo; a arte (imagem fornecida pelo usuário)
    entra depois, no compose_pokemon.py.

Uso (na pasta do projeto):
  node tools/cards3d/prep.js
  blender --background --python tools/cards3d/build_cards.py -- [zodiac|pokemon|all] [ids...]
Saída: web/img/cards/zodiac/<id>.png e tools/cards3d/out/frames/pokemon/<id>.png
"""
import bpy, json, math, os, sys, random
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import beings

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
OUT_SVG = os.path.join(HERE, 'out', 'svg')
SPEC = json.load(open(os.path.join(HERE, 'out', 'spec.json'), encoding='utf-8'))
IMG = os.path.join(ROOT, 'web', 'img', 'cards')
FONTS = 'C:/Windows/Fonts/'
RES = (800, 1120)
SAMPLES = 96
PX = 0.000282222
SEEDS = {12: 4.3}  # semente alternativa da nebulosa (Aquário ficava escuro)  # 1 px do SVG importado, em metros (90 dpi)

args = sys.argv[sys.argv.index('--') + 1:] if '--' in sys.argv else []
WHICH = args[0] if args else 'all'
IDS = [int(a) if a != 'back' else 'back' for a in args[1:]]


# ============================================================ utilidades
def hex2rgb(h, default=(1, 1, 1)):
    if not h or not h.startswith('#'):
        return default
    h = h[1:]
    if len(h) == 3:
        h = ''.join(c * 2 for c in h)
    r, g, b = (int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))
    lin = lambda c: c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4
    return (lin(r), lin(g), lin(b))


def to_units(x, y):
    """Coordenadas da carta 500x700 (px) -> unidades (carta 5x7 centrada)."""
    return ((x - 250) / 100, (350 - y) / 100)


_mats = {}


def mat(name, color=(1, 1, 1), metal=0.0, rough=0.5, emit=None, es=0.0, coat=0.0, alpha=1.0):
    key = (name, tuple(round(c, 4) for c in color), metal, rough, es, coat)
    if key in _mats and _mats[key].name in bpy.data.materials:
        return _mats[key]
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    p = m.node_tree.nodes['Principled BSDF']
    p.inputs['Base Color'].default_value = (*color, 1)
    p.inputs['Metallic'].default_value = metal
    p.inputs['Roughness'].default_value = rough
    if coat:
        p.inputs['Coat Weight'].default_value = coat
    if emit:
        p.inputs['Emission Color'].default_value = (*emit, 1)
        p.inputs['Emission Strength'].default_value = es
    _mats[key] = m
    return m



def toy(h, rough=.32, emit=0.0):
    c = hex2rgb(h)
    return mat('toy', c, 0.0, rough, coat=.7, emit=c if emit else None, es=emit)


def glow(h, s):
    c = hex2rgb(h)
    return mat('glow', c, 0.0, .3, emit=c, es=s)


def metal(h, rough=.3):
    return mat('metal', hex2rgb(h), 1.0, rough)


def glass(h):
    key = ('glass', h)
    if key in _mats and _mats[key].name in bpy.data.materials:
        return _mats[key]
    m = bpy.data.materials.new('glass')
    m.use_nodes = True
    p = m.node_tree.nodes['Principled BSDF']
    c = hex2rgb(h)
    p.inputs['Base Color'].default_value = (*c, 1)
    p.inputs['Transmission Weight'].default_value = .85
    p.inputs['Roughness'].default_value = .05
    p.inputs['IOR'].default_value = 1.5
    p.inputs['Emission Color'].default_value = (*c, 1)
    p.inputs['Emission Strength'].default_value = .35
    _mats[key] = m
    return m


def CMATS():
    return dict(black=mat('blk', (0.005, 0.005, 0.008), 0, .08, coat=1),
                white=mat('wht', (1, 1, 1), 0, .1, emit=(1, 1, 1), es=2.5))


GOLD = lambda: mat('gold', (1.0, 0.70, 0.30), 1.0, 0.22)
GOLD_SATIN = lambda: mat('gold_satin', (0.95, 0.66, 0.28), 1.0, 0.38)


def nebula_mat(c1, c2, seed):
    """Esmalte escuro com nebulosa (noise) e estrelas (voronoi) procedurais."""
    m = bpy.data.materials.new('nebula')
    m.use_nodes = True
    nt = m.node_tree
    N, L = nt.nodes, nt.links
    p = N['Principled BSDF']
    p.inputs['Roughness'].default_value = 0.32
    p.inputs['Coat Weight'].default_value = 0.6
    tc = N.new('ShaderNodeTexCoord')
    mp = N.new('ShaderNodeMapping'); mp.inputs['Location'].default_value = (SEEDS.get(seed, seed) * 1.7, SEEDS.get(seed, seed) * .9, 0)
    L.new(tc.outputs['Object'], mp.inputs['Vector'])
    noise = N.new('ShaderNodeTexNoise'); noise.inputs['Scale'].default_value = 0.55; noise.inputs['Detail'].default_value = 10; noise.inputs['Roughness'].default_value = .62
    L.new(mp.outputs['Vector'], noise.inputs['Vector'])
    ramp = N.new('ShaderNodeValToRGB')
    cr = ramp.color_ramp
    cr.elements[0].position = 0.35; cr.elements[0].color = (0.004, 0.005, 0.02, 1)
    cr.elements[1].position = 0.75; cr.elements[1].color = (*c1, 1)
    e = cr.elements.new(0.55); e.color = (*[c * .5 for c in c2], 1)
    L.new(noise.outputs['Fac'], ramp.inputs['Fac'])
    L.new(ramp.outputs['Color'], p.inputs['Base Color'])
    # estrelas
    vor = N.new('ShaderNodeTexVoronoi'); vor.inputs['Scale'].default_value = 9.0; vor.inputs['Randomness'].default_value = 1
    L.new(mp.outputs['Vector'], vor.inputs['Vector'])
    lt = N.new('ShaderNodeMath'); lt.operation = 'LESS_THAN'; lt.inputs[1].default_value = 0.035
    L.new(vor.outputs['Distance'], lt.inputs[0])
    glow = N.new('ShaderNodeMath'); glow.operation = 'MULTIPLY'; glow.inputs[1].default_value = 6.0
    L.new(lt.outputs[0], glow.inputs[0])
    neb = N.new('ShaderNodeMath'); neb.operation = 'MULTIPLY_ADD'; neb.inputs[1].default_value = 0.9; neb.inputs[2].default_value = 0
    L.new(noise.outputs['Fac'], neb.inputs[0])
    add = N.new('ShaderNodeMath'); add.operation = 'ADD'
    L.new(glow.outputs[0], add.inputs[0]); L.new(neb.outputs[0], add.inputs[1])
    mix = N.new('ShaderNodeMix'); mix.data_type = 'RGBA'
    mix.inputs['Factor'].default_value = 0.0
    L.new(lt.outputs[0], mix.inputs['Factor'])
    mix.inputs['A'].default_value = (*c1, 1); mix.inputs['B'].default_value = (1, 0.97, 0.9, 1)
    L.new(mix.outputs['Result'], p.inputs['Emission Color'])
    sq = N.new('ShaderNodeMath'); sq.operation = 'POWER'; sq.inputs[1].default_value = 3
    L.new(noise.outputs['Fac'], sq.inputs[0])
    em = N.new('ShaderNodeMath'); em.operation = 'MULTIPLY_ADD'; em.inputs[1].default_value = 0.8
    L.new(sq.outputs[0], em.inputs[0]); L.new(glow.outputs[0], em.inputs[2])
    L.new(em.outputs[0], p.inputs['Emission Strength'])
    return m


def gradient_mat(name, ca, cb, axis='Y', radial=False, emit=0.0, rough=.45, coat=.3):
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    N, L = m.node_tree.nodes, m.node_tree.links
    p = N['Principled BSDF']
    p.inputs['Roughness'].default_value = rough
    p.inputs['Coat Weight'].default_value = coat
    tc = N.new('ShaderNodeTexCoord')
    g = N.new('ShaderNodeTexGradient')
    g.gradient_type = 'SPHERICAL' if radial else 'LINEAR'
    mp = N.new('ShaderNodeMapping')
    if radial:
        mp.inputs['Scale'].default_value = (.45, .45, .45)
    else:
        mp.inputs['Rotation'].default_value = (0, 0, math.radians(-90 if axis == 'Y' else 0))
        mp.inputs['Scale'].default_value = (.16, .16, .16)
        mp.inputs['Location'].default_value = (0, .5, 0)
    L.new(tc.outputs['Object'], mp.inputs['Vector'])
    L.new(mp.outputs['Vector'], g.inputs['Vector'])
    r = N.new('ShaderNodeValToRGB')
    r.color_ramp.elements[0].color = (*cb, 1)
    r.color_ramp.elements[1].color = (*ca, 1)
    L.new(g.outputs['Fac'], r.inputs['Fac'])
    L.new(r.outputs['Color'], p.inputs['Base Color'])
    if emit:
        L.new(r.outputs['Color'], p.inputs['Emission Color'])
        p.inputs['Emission Strength'].default_value = emit
    return m


def link(obj):
    bpy.context.collection.objects.link(obj)
    return obj


def rrect_pts(w, h, r, seg=10):
    pts = []
    for cx, cy, a0 in ((w / 2 - r, h / 2 - r, 0), (-w / 2 + r, h / 2 - r, 90), (-w / 2 + r, -h / 2 + r, 180), (w / 2 - r, -h / 2 + r, 270)):
        for i in range(seg + 1):
            a = math.radians(a0 + 90 * i / seg)
            pts.append((cx + math.cos(a) * r, cy + math.sin(a) * r))
    return pts


def circle_pts(r, n=96, cx=0, cy=0):
    return [(cx + math.cos(2 * math.pi * i / n) * r, cy + math.sin(2 * math.pi * i / n) * r) for i in range(n)]


def poly(name, pts, z=0.0, extrude=0.0, bevel=0.0, material=None, closed=True, tube=False, res=4):
    cu = bpy.data.curves.new(name, 'CURVE')
    cu.dimensions = '3D' if tube else '2D'
    cu.fill_mode = 'FULL' if tube else 'BOTH'
    cu.extrude = extrude
    cu.bevel_depth = bevel
    cu.bevel_resolution = res
    sp = cu.splines.new('POLY')
    sp.points.add(len(pts) - 1)
    for p, (x, y) in zip(sp.points, pts):
        p.co = (x, y, 0, 1)
    sp.use_cyclic_u = closed
    ob = link(bpy.data.objects.new(name, cu))
    ob.location.z = z
    if material:
        cu.materials.append(material)
    return ob


def text(body, font, size, x, y, z, material, extrude=0.012, bevel=0.004, align='CENTER', width=None, spacing=1.0, valign='CENTER'):
    cu = bpy.data.curves.new('txt', 'FONT')
    cu.body = body
    cu.font = bpy.data.fonts.load(FONTS + font, check_existing=True)
    cu.size = size
    cu.align_x = align
    cu.align_y = valign
    cu.extrude = extrude
    cu.bevel_depth = bevel
    cu.bevel_resolution = 2
    cu.space_character = spacing
    if width:
        cu.text_boxes[0].width = width
        cu.text_boxes[0].x = -width / 2
    cu.materials.append(material)
    ob = link(bpy.data.objects.new('txt', cu))
    ob.location = (x, y, z)
    return ob


def sphere(r, loc, material):
    me = bpy.data.meshes.new('sph')
    import bmesh
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=16, v_segments=10, radius=r)
    bm.to_mesh(me); bm.free()
    for f in me.polygons:
        f.use_smooth = True
    ob = link(bpy.data.objects.new('sph', me))
    ob.location = loc
    me.materials.append(material)
    return ob


def import_svg(path):
    before = set(bpy.data.objects)
    bpy.ops.import_curve.svg(filepath=path)
    new = [o for o in bpy.data.objects if o not in before]
    # o importador cria uma coleção própria: traz tudo para a coleção ativa
    for o in new:
        for c in list(o.users_collection):
            c.objects.unlink(o)
        bpy.context.collection.objects.link(o)
    for c in list(bpy.data.collections):
        if c.name.endswith('.svg') or c.name.startswith(os.path.basename(path)):
            if not c.objects:
                bpy.data.collections.remove(c)
    return new


def fit(objs, box_px, size, cx, cy):
    """Escala objetos importados de um SVG (caixa box_px) para 'size' unidades e centra o conteudo em (cx, cy)."""
    from mathutils import Vector
    s = size / (box_px * PX)
    for o in objs:
        o.scale = (s, s, s)
    bpy.context.view_layer.update()
    xs, ys = [], []
    for o in objs:
        for sp in o.data.splines:
            for pt in list(sp.points) + list(sp.bezier_points):
                w = o.matrix_world @ Vector(pt.co[:3])
                xs.append(w.x); ys.append(w.y)
    if xs:
        dx = cx - (min(xs) + max(xs)) / 2
        dy = cy - (min(ys) + max(ys)) / 2
        for o in objs:
            o.location.x += dx
            o.location.y += dy
    return s


# ============================================================ cena base
def setup_scene():
    sc = bpy.context.scene
    for o in list(bpy.data.objects):
        bpy.data.objects.remove(o)
    sc.render.engine = 'CYCLES'
    prefs = bpy.context.preferences.addons['cycles'].preferences
    for t in ('OPTIX', 'CUDA'):
        try:
            prefs.compute_device_type = t
            prefs.get_devices()
            for d in prefs.devices:
                d.use = d.type == t
            sc.cycles.device = 'GPU'
            break
        except Exception:
            continue
    sc.cycles.samples = SAMPLES
    sc.cycles.use_denoising = True
    sc.cycles.use_adaptive_sampling = True
    sc.render.film_transparent = True
    sc.render.resolution_x, sc.render.resolution_y = RES
    sc.render.resolution_percentage = 100
    sc.render.image_settings.file_format = 'PNG'
    sc.render.image_settings.color_mode = 'RGBA'
    sc.view_settings.view_transform = 'AgX'
    sc.view_settings.look = 'AgX - Medium High Contrast'
    sc.render.use_persistent_data = True

    cam = bpy.data.objects.new('cam', bpy.data.cameras.new('cam'))
    cam.data.type = 'ORTHO'
    cam.data.ortho_scale = 7.0
    cam.location = (0, 0, 20)
    sc.collection.objects.link(cam)
    sc.camera = cam

    target = bpy.data.objects.new('target', None)
    sc.collection.objects.link(target)

    def area(name, loc, energy, size, color=(1, 1, 1)):
        l = bpy.data.objects.new(name, bpy.data.lights.new(name, 'AREA'))
        l.data.energy = energy; l.data.size = size; l.data.color = color
        l.location = loc
        c = l.constraints.new('TRACK_TO'); c.target = target
        sc.collection.objects.link(l)
        return l

    area('key', (-5, 6, 7), 1300, 4)
    area('fill', (6, -3, 6), 220, 6, (0.85, 0.9, 1.0))
    area('rim', (0, -8, 2.5), 300, 8, (1.0, 0.92, 0.8))

    w = bpy.data.worlds.new('w')
    sc.world = w
    w.use_nodes = True
    bg = w.node_tree.nodes['Background']
    bg.inputs['Color'].default_value = (0.35, 0.33, 0.30, 1)
    bg.inputs['Strength'].default_value = 0.3

    coll = bpy.data.collections.new('Card')
    sc.collection.children.link(coll)
    bpy.context.view_layer.active_layer_collection = bpy.context.view_layer.layer_collection.children['Card']
    return coll


def clear_card(coll):
    for o in list(coll.objects):
        bpy.data.objects.remove(o, do_unlink=True)
    for block in (bpy.data.curves, bpy.data.meshes, bpy.data.metaballs):
        for d in list(block):
            if d.users == 0:
                block.remove(d)
    for m in list(bpy.data.materials):
        if m.users == 0:
            bpy.data.materials.remove(m)
    _mats.clear()


def render(path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    bpy.context.scene.render.filepath = path
    bpy.ops.render.render(write_still=True)
    print('RENDER', path, flush=True)


# ============================================================ ZODÍACO
def zodiac_frame(seed, c1, c2):
    slab = poly('base', rrect_pts(5, 7, .34), z=0, extrude=.06, bevel=.02, material=nebula_mat(c1, c2, seed))
    poly('frame', rrect_pts(4.68, 6.68, .24), z=.1, bevel=.045, tube=True, material=GOLD())
    poly('frame2', rrect_pts(4.40, 6.40, .16), z=.08, bevel=.013, tube=True, material=GOLD_SATIN())
    for sx in (-1, 1):  # ornamentos dos cantos
        for sy in (-1, 1):
            cx, cy = sx * 1.98, sy * 2.98
            pts = [(cx, cy - sy * .42), (cx, cy), (cx - sx * .42, cy)]
            poly('orn', pts, z=.1, bevel=.022, tube=True, closed=False, material=GOLD())
            sphere(.07, (cx, cy, .13), GOLD())
            sphere(.035, (cx - sx * .2, cy - sy * .2, .1), GOLD())
    return slab


def build_zodiac(c):
    c1, c2 = hex2rgb(c['colors'][0]), hex2rgb(c['colors'][1])
    zodiac_frame(c['id'] + 1, c1, c2)
    # disco da arte
    cx, cy = 0, .3
    poly('disk', circle_pts(1.62, cy=cy), z=.07, extrude=.01, bevel=.01,
         material=gradient_mat('disk', [x * .22 for x in c1], (0.002, 0.003, 0.01), radial=True, emit=.25, rough=.25, coat=.8))
    poly('ring', circle_pts(1.62, cy=cy), z=.1, bevel=.04, tube=True, material=GOLD())
    for i in range(48):  # contas em volta
        a = 2 * math.pi * i / 48
        sphere(.022 if i % 4 else .04, (cx + math.cos(a) * 1.8, cy + math.sin(a) * 1.8, .1), GOLD())
    # estrelinhas no fundo do disco
    random.seed(c['id'] * 7 + 1)
    starm = mat('dstar', (1, .95, .85), 0, .3, emit=(1, .9, .75), es=6)
    for k in range(26):
        a = random.uniform(0, 2 * math.pi); r = 1.5 * math.sqrt(random.random())
        sphere(random.uniform(.008, .02), (cx + math.cos(a) * r, cy + math.sin(a) * r, .09), starm)
    # o ser do signo: escultura em ouro (metaballs + tubos), ver beings.py
    mats = dict(gold=GOLD(), satin=GOLD_SATIN(), enamel=mat('enamel', (0.015, 0.01, 0.006), 0.1, 0.12, coat=1),
                white=mat('wht', (1, 1, 1), 0, .1, emit=(1, 1, 1), es=2), silver=mat('silver', (0.85, 0.9, 1.0), 1.0, 0.18))
    beings.build(c['id'], cx, cy - .02, .1, 1.12, mats)
    # medalhão do glifo
    mx, my = 0, 2.5
    poly('med', circle_pts(.48, cx=mx, cy=my), z=.07, extrude=.04, bevel=.015, material=mat('medal', (0.01, 0.012, 0.04), 0.3, 0.2, coat=1))
    poly('medr', circle_pts(.48, cx=mx, cy=my), z=.12, bevel=.035, tube=True, material=GOLD())
    g = import_svg(os.path.join(OUT_SVG, f"glyph_{c['id']}.svg"))
    sg = fit(g, 40, .62, mx, my)
    for o in g:
        o.data.dimensions = '3D'; o.data.fill_mode = 'FULL'; o.data.extrude = 0
        o.data.bevel_depth = .04 / sg; o.data.bevel_resolution = 3
        o.data.materials.clear(); o.data.materials.append(GOLD())
        o.location.z = .17
    # faixa com o nome
    band = [to_units(*p) for p in ((60, 520), (440, 520), (418, 552), (440, 584), (60, 584), (82, 552))]
    band = [(x, y + .12) for x, y in band]
    poly('band', band, z=.07, extrude=.04, bevel=.012, material=GOLD_SATIN())
    text(c['name'].upper(), 'palab.ttf', .38, 0, to_units(0, 552)[1] + .12, .12, mat('ink', (0.05, 0.025, 0.005), 0, .4), spacing=1.25)
    poly('subpl', [(a, b - 2.68) for a, b in rrect_pts(3.9, .88, .2)], z=.065, extrude=.01, bevel=.01, material=mat('plaque', [x * .06 + .004 for x in c1], 0.2, 0.25, coat=.8))
    poly('subplr', [(a, b - 2.68) for a, b in rrect_pts(3.9, .88, .2)], z=.09, bevel=.012, tube=True, material=GOLD_SATIN())
    text(c['being'], 'palai.ttf', .27, 0, -2.42, .08, GOLD(), extrude=.006, bevel=.002)
    poly('rule', [(-1.6, -2.72), (1.6, -2.72)], z=.08, bevel=.008, tube=True, closed=False, material=GOLD_SATIN())
    text(c['element'].upper(), 'pala.ttf', .17, -1.5, -2.95, .08, GOLD_SATIN(), extrude=.004, bevel=.0015, align='LEFT', spacing=1.3)
    text(c['dates'], 'pala.ttf', .17, 1.5, -2.95, .08, GOLD_SATIN(), extrude=.004, bevel=.0015, align='RIGHT')


def build_zodiac_back():
    zodiac_frame(77, hex2rgb('#3a4aa8'), hex2rgb('#0d1236'))
    cy = 0
    for r, b in ((1.95, .035), (1.78, .02), (1.2, .03), (.62, .035)):
        poly('wr', circle_pts(r, cy=cy), z=.1, bevel=b, tube=True, material=GOLD())
    for i in range(12):
        a = math.radians(i * 30 - 90)
        poly('sp', [(math.cos(a) * 1.2, math.sin(a) * 1.2), (math.cos(a) * 1.78, math.sin(a) * 1.78)], z=.1, bevel=.018, tube=True, closed=False, material=GOLD())
        a2 = math.radians(i * 30 + 15 - 90)
        g = import_svg(os.path.join(OUT_SVG, f"glyph_{i}.svg"))
        sg = fit(g, 40, .36, math.cos(a2) * 1.49, math.sin(a2) * 1.49)
        for o in g:
            o.data.dimensions = '3D'; o.data.fill_mode = 'FULL'; o.data.bevel_depth = .026 / sg
            o.data.materials.clear(); o.data.materials.append(GOLD()); o.location.z = .13
    for i in range(24):  # raios do sol
        a = math.radians(i * 15)
        r2 = 1.05 if i % 2 else 1.14
        poly('ray', [(math.cos(a) * .66, math.sin(a) * .66), (math.cos(a) * r2, math.sin(a) * r2)], z=.09, bevel=.014, tube=True, closed=False, material=GOLD_SATIN())
    # lua crescente em relevo
    outer = circle_pts(.4, 64, -0.02, 0)
    poly('moon', outer, z=.1, extrude=.04, bevel=.02, material=GOLD())
    poly('moonc', circle_pts(.34, 64, .13, .05), z=.17, extrude=.02, bevel=.015, material=mat('medal', (0.01, 0.012, 0.04), 0.3, 0.2, coat=1))
    for i in range(30):
        random.seed(i)
        a = random.random() * 2 * math.pi; r = 2.15 + random.random() * .6
        x, y = math.cos(a) * r * .9, math.sin(a) * r * 1.3
        if abs(x) < 2.1 and abs(y) < 3.1:
            sphere(.02 + random.random() * .03, (x, y, .08), mat('star', (1, .95, .8), 0, .3, emit=(1, .9, .7), es=4))
    text('ZODIACVS', 'palab.ttf', .26, 0, 2.55, .08, GOLD(), spacing=1.6)
    text('MEMORIA', 'pala.ttf', .22, 0, -2.55, .08, GOLD_SATIN(), spacing=1.6)


# ============================================================ MOLDURA DAS CARTAS POKÉMON
CREAM = lambda: mat('cream', hex2rgb('#f4e7c0'), 0.0, 0.42, coat=.35)
DARKG = lambda: mat('darkg', hex2rgb('#123a2e'), 0.0, 0.35, coat=.6)


def pokemon_frame(ca, cb):
    poly('base', rrect_pts(5, 7, .34), z=0, extrude=.06, bevel=.025, material=CREAM())
    poly('panel', rrect_pts(4.66, 6.66, .22), z=.07, extrude=.01, bevel=.012, material=gradient_mat('panel', ca, cb, coat=.5))
    # padrão hexagonal em baixo-relevo
    hexm = mat('hexl', [min(1, (a + b) / 2 * 1.25) for a, b in zip(ca, cb)], 0, .35, coat=.4)
    r = .17
    for row in range(-12, 13):
        for col in range(-8, 9):
            x = col * r * 1.8 + (row % 2) * r * .9
            y = row * r * 1.56
            if abs(x) < 2.15 and abs(y) < 3.15:
                poly('hx', [(x + math.cos(math.radians(60 * k + 30)) * r * .9, y + math.sin(math.radians(60 * k + 30)) * r * .9) for k in range(6)],
                     z=.09, bevel=.006, tube=True, material=hexm, res=1)


# ============================================================ POKÉMON (molduras; a arte é a imagem fornecida pelo usuário)
PTYPE = {'Fogo': '#f07030', 'Água': '#3f8fe0', 'Planta': '#45b04a', 'Elétrico': '#e3b400', 'Terra': '#b08a50',
         'Gelo': '#4cc0d8', 'Fantasma': '#6a58a8', 'Fada': '#e47ab8', 'Voador': '#7aa0e8', 'Dragão': '#6a4ae0',
         'Veneno': '#9a40c0', 'Aço': '#7f95aa', 'Psíquico': '#e0508a', 'Inseto': '#8aa020', 'Sombrio': '#5a4a40',
         'Normal': '#a09a7a', 'Lutador': '#c03a2a'}
POKEMON = [  # [chave do arquivo, nome, nº na Pokédex, tipos]
    ('gengar', 'Gengar', 94, ['Fantasma', 'Veneno']), ('pikachu', 'Pikachu', 25, ['Elétrico']),
    ('gardevoir', 'Gardevoir', 282, ['Psíquico', 'Fada']), ('greninja', 'Greninja', 658, ['Água', 'Sombrio']),
    ('lucario', 'Lucario', 448, ['Lutador', 'Aço']), ('eevee', 'Eevee', 133, ['Normal']),
    ('mew', 'Mew', 151, ['Psíquico']), ('bulbasaur', 'Bulbasaur', 1, ['Planta', 'Veneno']),
    ('charmander', 'Charmander', 4, ['Fogo']), ('squirtle', 'Squirtle', 7, ['Água']),
    ('dragonite', 'Dragonite', 149, ['Dragão', 'Voador']), ('snorlax', 'Snorlax', 143, ['Normal']),
    ('charizard', 'Charizard', 6, ['Fogo', 'Voador']), ('blastoise', 'Blastoise', 9, ['Água']),
    ('venusaur', 'Venusaur', 3, ['Planta', 'Veneno']), ('lapras', 'Lapras', 131, ['Água', 'Gelo']),
    ('butterfree', 'Butterfree', 12, ['Inseto', 'Voador']), ('cubone', 'Cubone', 104, ['Terra']),
    ('alakazam', 'Alakazam', 65, ['Psíquico']), ('ditto', 'Ditto', 132, ['Normal'])]
PWIN = (46, 118, 408, 442)  # janela da arte (px na carta 500x700)


def build_pokemon(i):
    key, name, dex, types = POKEMON[i]
    cols = [PTYPE[t] for t in types]
    ca, cb = hex2rgb(cols[0]), hex2rgb(cols[-1])
    pokemon_frame(ca, cb)
    bar = [to_units(*p) for p in ((30, 36), (470, 36), (456, 100), (44, 100))]
    poly('bar', bar, z=.08, extrude=.03, bevel=.012, material=DARKG())
    text(name, 'trebucbd.ttf', .4, -1.94, to_units(0, 68)[1], .13, CREAM(), align='LEFT')
    text('Nº %03d' % dex, 'trebucbd.ttf', .2, 1.94, to_units(0, 68)[1], .13, CREAM(), align='RIGHT')
    x, y, w, h = PWIN
    k = 22
    oct_px = [(x + k, y), (x + w - k, y), (x + w, y + k), (x + w, y + h - k), (x + w - k, y + h), (x + k, y + h), (x, y + h - k), (x, y + k)]
    octu = [to_units(*p) for p in oct_px]
    poly('win', octu, z=.075, extrude=.002, material=gradient_mat('winbg', (1, 1, 1), [c * .8 for c in ca], radial=True, emit=.45, rough=.6, coat=0))
    poly('winf', octu, z=.11, bevel=.07, tube=True, material=CREAM(), res=3)
    for j in range(7):
        bx, by = to_units(x + 26 + j * 58, y + 24 + (j * 97) % (h - 50))
        sphere(.04 + (j % 3) * .03, (bx, by, .085), mat('bub', (1, 1, 1), 0, .1, coat=1))
    n = len(types)
    for j, (t, tc) in enumerate(zip(types, cols)):
        pw = (34 + len(t) * 16) / 100
        total = n * (pw + .14) - .14
        px = -total / 2 + j * (pw + .14) + pw / 2
        py = to_units(0, 612)[1]
        poly('pill', [(px + a, py + b) for a, b in rrect_pts(pw, .42, .12, 6)], z=.08, extrude=.025, bevel=.012, material=mat('pill', hex2rgb(tc), 0, .35, coat=.6))
        text(t.upper(), 'trebucbd.ttf', .2, px, py, .12, mat('white', (1, 1, 1), 0, .4), extrude=.005, bevel=.002, spacing=1.1)
    text('JOGO DA MEMÓRIA', 'trebuc.ttf', .12, 0, to_units(0, 672)[1], .1, CREAM(), extrude=.003, bevel=.001, spacing=1.6)


def build_pokemon_back():
    """Verso: moldura com um nicho circular; a imagem da pokébola (do usuário) entra no compose_pokemon.py."""
    pokemon_frame(hex2rgb('#d84040'), hex2rgb('#5a1018'))
    cy = .35
    poly('well', circle_pts(1.75, cy=cy), z=.075, extrude=.002, material=gradient_mat('wellbg', (1, .95, .9), hex2rgb('#3a0a10'), radial=True, emit=.35, rough=.6, coat=0))
    poly('wellr', circle_pts(1.75, cy=cy), z=.11, bevel=.08, tube=True, material=CREAM(), res=3)
    poly('wellr2', circle_pts(1.95, cy=cy), z=.09, bevel=.02, tube=True, material=CREAM())
    for i in range(24):
        a = 2 * math.pi * i / 24
        sphere(.035 if i % 2 else .05, (math.cos(a) * 2.06, cy + math.sin(a) * 2.06, .1), CREAM())
    text('JOGO DA', 'trebucbd.ttf', .42, 0, -2.25, .1, CREAM(), spacing=1.25)
    text('MEMÓRIA', 'trebuc.ttf', .24, 0, -2.72, .1, mat('rose', hex2rgb('#ffd8d0'), 0, .4), spacing=1.9)


# ============================================================ execução
def main():
    coll = setup_scene()
    jobs = []
    if WHICH in ('zodiac', 'all'):
        ids = IDS or (list(range(12)) + ['back'])
        jobs += [('zodiac', i) for i in ids]
    if WHICH in ('pokemon', 'all'):
        ids = IDS or (list(range(20)) + ['back'])
        jobs += [('pokemon', i) for i in ids]
    for deck, i in jobs:
        clear_card(coll)
        if deck == 'zodiac':
            build_zodiac_back() if i == 'back' else build_zodiac(SPEC['zodiac'][i])
        else:
            build_pokemon_back() if i == 'back' else build_pokemon(i)
        name = 'back' if i == 'back' else '%02d' % i
        # pokémon: só a moldura; a imagem do usuário entra depois (compose_pokemon.py)
        out = os.path.join(HERE, 'out', 'frames', 'pokemon') if deck == 'pokemon' else os.path.join(IMG, deck)
        render(os.path.join(out, name + '.png'))


main()
