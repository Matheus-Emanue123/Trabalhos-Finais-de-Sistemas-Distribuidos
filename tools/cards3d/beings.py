"""
Esculturas dos 12 "seres" do zodíaco, modeladas proceduralmente no Blender.

Volumes orgânicos com metaballs (corpos, cabeças, músculos, lã, juba), tubos
com raio variável para chifres estriados, membros finos, caudas, correntes e
água. Tudo é parenteado a um Empty que posiciona/escala a peça no disco da carta
e achata o relevo em Z (efeito de medalha cunhada).

Coordenadas: figura centrada em (0, 0), ocupando aprox. [-1.3, 1.3].
"""
import bpy, math, random
from mathutils import Quaternion

K = 1 / 0.575  # raio do elemento metaball -> raio visível


class Ctx:
    def __init__(self, parent, mats):
        self.parent = parent
        self.m = mats
        self.n = 0

    def own(self, ob):
        bpy.context.collection.objects.link(ob)
        ob.parent = self.parent
        return ob


class Sculpt:
    """Família de metaballs (os elementos se fundem entre si)."""

    def __init__(self, ctx, material, res=.016, thresh=.6):
        ctx.n += 1
        name = 'mb%03d' % ctx.n  # nomes-base distintos => famílias distintas
        self.mb = bpy.data.metaballs.new(name)
        self.mb.resolution = res
        self.mb.render_resolution = res
        self.mb.threshold = thresh
        self.ob = ctx.own(bpy.data.objects.new(name, self.mb))
        self.mb.materials.append(material)

    def ball(self, x, y, r, z=0.0, sx=1, sy=1, sz=1, rot=0, neg=False, stiff=2.0):
        e = self.mb.elements.new()
        if (sx, sy, sz) != (1, 1, 1):
            e.type = 'ELLIPSOID'
            e.size_x, e.size_y, e.size_z = sx, sy, sz
        e.radius = r * K
        e.co = (x, y, z)
        e.rotation = Quaternion((0, 0, 1), math.radians(rot))
        e.use_negative = neg
        e.stiffness = stiff
        return e

    def cap(self, a, b, r, z=0.0, stiff=2.0):
        (x1, y1), (x2, y2) = a, b
        L = math.hypot(x2 - x1, y2 - y1)
        e = self.mb.elements.new()
        e.type = 'CAPSULE'
        e.radius = r * K
        e.size_x = L / 2
        e.co = ((x1 + x2) / 2, (y1 + y2) / 2, z)
        e.rotation = Quaternion((0, 0, 1), math.atan2(y2 - y1, x2 - x1))
        e.stiffness = stiff
        return e

    def limb(self, pts, r, z=0.0, r2=None):
        r2 = r if r2 is None else r2
        n = len(pts) - 1
        for i in range(n):
            t = i / max(1, n - 1) if n > 1 else 0
            self.cap(pts[i], pts[i + 1], r + (r2 - r) * t, z)


def smooth(pts, n=10, closed=False):
    """Catmull-Rom: suaviza uma lista de pontos (x, y) ou (x, y, z)."""
    P = [tuple(p) + ((0.0,) if len(p) == 2 else ()) for p in pts]
    if len(P) < 3:
        return P
    out = []
    m = len(P)
    rng = range(m) if closed else range(m - 1)
    for i in rng:
        p0 = P[(i - 1) % m] if closed or i > 0 else P[0]
        p1, p2 = P[i], P[(i + 1) % m]
        p3 = P[(i + 2) % m] if closed or i + 2 < m else P[-1]
        for k in range(n):
            t = k / n
            t2, t3 = t * t, t * t * t
            out.append(tuple(.5 * ((2 * p1[j]) + (-p0[j] + p2[j]) * t + (2 * p0[j] - 5 * p1[j] + 4 * p2[j] - p3[j]) * t2 + (-p0[j] + 3 * p1[j] - 3 * p2[j] + p3[j]) * t3) for j in range(3)))
    if not closed:
        out.append(P[-1])
    return out


def tube(ctx, pts, r, material, z=0.0, taper=(1.0, 1.0), ridges=0, ridge_amp=.18, closed=False, sm=8, res=3):
    P = smooth(pts, sm, closed) if sm else [tuple(p) + ((0.0,) if len(p) == 2 else ()) for p in pts]
    cu = bpy.data.curves.new('tube', 'CURVE')
    cu.dimensions = '3D'
    cu.fill_mode = 'FULL'
    cu.bevel_depth = r
    cu.bevel_resolution = res
    sp = cu.splines.new('POLY')
    sp.points.add(len(P) - 1)
    N = len(P)
    for i, (p, (x, y, zz)) in enumerate(zip(sp.points, P)):
        t = i / max(1, N - 1)
        p.co = (x, y, zz + z, 1)
        rad = taper[0] + (taper[1] - taper[0]) * t
        if ridges:
            rad *= 1 + ridge_amp * math.sin(t * ridges * 2 * math.pi)
        p.radius = rad
    sp.use_cyclic_u = closed
    cu.materials.append(material)
    return ctx.own(bpy.data.objects.new('tube', cu))


def sphere(ctx, x, y, z, r, material):
    import bmesh
    me = bpy.data.meshes.new('s')
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=20, v_segments=12, radius=r)
    bm.to_mesh(me)
    bm.free()
    for f in me.polygons:
        f.use_smooth = True
    me.materials.append(material)
    ob = ctx.own(bpy.data.objects.new('s', me))
    ob.location = (x, y, z)
    return ob


def flat(ctx, pts, material, z=0.0, ext=.02, bev=.012):
    cu = bpy.data.curves.new('flat', 'CURVE')
    cu.dimensions = '2D'
    cu.fill_mode = 'BOTH'
    cu.extrude = ext
    cu.bevel_depth = bev
    cu.bevel_resolution = 3
    sp = cu.splines.new('POLY')
    sp.points.add(len(pts) - 1)
    for p, (x, y) in zip(sp.points, pts):
        p.co = (x, y, 0, 1)
    sp.use_cyclic_u = True
    cu.materials.append(material)
    ob = ctx.own(bpy.data.objects.new('flat', cu))
    ob.location.z = z
    return ob


def star_pts(cx, cy, r, k=.42, n=5, rot=90):
    return [(cx + math.cos(math.radians(rot + i * 180 / n)) * (r if i % 2 == 0 else r * k),
             cy + math.sin(math.radians(rot + i * 180 / n)) * (r if i % 2 == 0 else r * k)) for i in range(2 * n)]


def spiral(cx, cy, r0, r1, a0, a1, n=40):
    return [(cx + math.cos(math.radians(a0 + (a1 - a0) * i / n)) * (r0 + (r1 - r0) * i / n),
             cy + math.sin(math.radians(a0 + (a1 - a0) * i / n)) * (r0 + (r1 - r0) * i / n)) for i in range(n + 1)]


def eye(ctx, x, y, z, r=.035):
    sphere(ctx, x, y, z, r, ctx.m['enamel'])
    sphere(ctx, x - r * .3, y + r * .35, z + r * .7, r * .28, ctx.m['white'])


def curls(S, cx, cy, a, b, n, r, z, seed=1, rot=0):
    """Espalha pequenos cachos (lã/juba) dentro de uma elipse."""
    random.seed(seed)
    ca, sa = math.cos(math.radians(rot)), math.sin(math.radians(rot))
    k = 0
    while k < n:
        u, v = random.uniform(-1, 1), random.uniform(-1, 1)
        if u * u + v * v > 1:
            continue
        x, y = u * a, v * b
        S.ball(cx + x * ca - y * sa, cy + x * sa + y * ca, r * random.uniform(.8, 1.15), z=z * (1 - .5 * (u * u + v * v)))
        k += 1


def hoof(ctx, x, y, r=.07):
    S = Sculpt(ctx, ctx.m['gold'])
    S.ball(x, y, r, sx=1.4, sy=.8)


def scale_arcs(c, chain, material, rows=(-.5, 0, .5), per=2, k=.36, zf=.82):
    """Escamas gravadas: pequenos arcos convexos voltados para a cabeça ao longo de uma cadeia (x, y, r)."""
    for i in range(len(chain) - 1):
        x0, y0, r0 = chain[i]; x1, y1, r1 = chain[i + 1]
        h = math.degrees(math.atan2(y0 - y1, x0 - x1))  # direção da cabeça
        nx, ny = -(y1 - y0), (x1 - x0)
        L = math.hypot(nx, ny) or 1
        for j in range(per):
            t = (j + .5) / per
            x, y, r = x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, r0 + (r1 - r0) * t
            for q, off in enumerate(rows):
                if (j + q) % 2 and len(rows) > 2:
                    off += .12
                if abs(off) > .75:
                    continue
                px, py = x + nx / L * off * r, y + ny / L * off * r
                rr = r * k
                cxa, cya = px - math.cos(math.radians(h)) * rr * .5, py - math.sin(math.radians(h)) * rr * .5
                tube(c, spiral(cxa, cya, rr, rr, h - 80, h + 80, 10), r * .045 + .006, material,
                     z=r * zf * math.sqrt(max(0.05, 1 - off * off)), sm=0)


# ============================================================ os seres
def aries(c):
    S = Sculpt(c, c.m['satin'])
    S.ball(.15, -.05, .55, sx=1.45, sy=.95, sz=.8)                     # tronco
    S.ball(-.45, .05, .38)                                               # peito
    S.cap((-.45, .1), (-.78, .32), .2)                                   # pescoço
    S.ball(-.86, .3, .2, sx=1.35, sy=1.0, rot=-30)                       # cabeça
    S.ball(-1.07, .14, .12, sx=1.2, rot=-40)                             # focinho
    for p in [(-.42, -.42), (-.12, -.48), (.55, -.48), (.82, -.42)]:     # pernas
        S.limb([p, (p[0] - .03, p[1] - .32), (p[0] + .01, p[1] - .6)], .075, r2=.06)
    S.ball(1.1, .12, .14)
    W = Sculpt(c, c.m['satin'], thresh=.62)                              # lã em cachos
    curls(W, .15, -.02, .88, .5, 150, .075, .4, seed=3)
    curls(W, -.48, .08, .28, .28, 30, .07, .36, seed=5)
    for p in [(-.45, -1.08), (-.15, -1.13), (.53, -1.13), (.83, -1.07)]:
        hoof(c, p[0], p[1])
    # chifre espiralado e estriado
    tube(c, spiral(-.7, .34, .3, .04, 95, -270, 60), .09, c.m['gold'], z=.48, taper=(1, .3), ridges=26, ridge_amp=.18)
    eye(c, -.96, .3, .24)
    S.ball(-.72, .44, .07, sx=2.2, rot=150)                              # orelha


def taurus(c):
    S = Sculpt(c, c.m['satin'])
    S.ball(.25, -.05, .52, sx=1.6, sy=1.0, sz=.8)
    S.ball(-.3, .18, .44)                                                # cupim
    S.ball(-.45, -.15, .34)                                              # ombro
    S.ball(.85, -.02, .36)                                               # anca
    S.ball(-.92, -.02, .27, sx=1.05, sy=1.25, rot=20)                    # cabeça
    S.ball(-1.08, -.24, .19, sx=1.25, sy=.95)                            # focinho
    S.ball(-.72, .12, .07, sx=2, rot=160)                                # orelha
    for a, b, d in [((-.55, -.4), (-.75, -.75), (-.72, -1.0)), ((-.25, -.45), (-.22, -.75), (-.25, -1.03)),
                    ((.7, -.4), (.82, -.72), (.8, -1.0)), ((1.0, -.35), (1.12, -.68), (1.14, -.95))]:
        S.limb([a, b, d], .1, r2=.075)
    for p in [(-.72, -1.06), (-.25, -1.09), (.8, -1.06), (1.14, -1.01)]:
        hoof(c, p[0], p[1], .08)
    tube(c, [(-.82, .2), (-.62, .4), (-.56, .66), (-.66, .86)], .075, c.m['gold'], z=.34, taper=(1, .25), ridges=10, ridge_amp=.1)
    tube(c, [(-1.02, .22), (-1.2, .42), (-1.26, .66), (-1.14, .84)], .075, c.m['gold'], z=.34, taper=(1, .25), ridges=10, ridge_amp=.1)
    tube(c, [(1.2, .25), (1.36, .1), (1.4, -.2), (1.46, -.45)], .03, c.m['gold'], z=.15, taper=(1, .6))
    T = Sculpt(c, c.m['satin'])
    T.ball(1.47, -.55, .09, sy=1.6)
    tube(c, spiral(-1.18, -.36, .07, .07, 0, 360, 24), .016, c.m['gold'], z=.22, closed=False, sm=0)  # argola
    eye(c, -.88, .06, .25, .03)
    for x in (-1.15, -1.03):
        sphere(c, x, -.27, .18, .025, c.m['enamel'])
    # músculos em relevo
    tube(c, [(-.55, .05), (-.3, -.2), (-.1, -.3)], .022, c.m['satin'], z=.42)
    tube(c, [(.6, .2), (.85, .05), (.95, -.25)], .022, c.m['satin'], z=.38)


def human(c, S, x0, s=1, dress=True, head_y=.86):
    """Figura humana estilizada (estatuária grega). s = lado para onde olha."""
    S.ball(x0, head_y, .17, sy=1.12)                                     # cabeça
    S.cap((x0, head_y - .15), (x0, head_y - .26), .06)                   # pescoço
    S.ball(x0, head_y - .52, .23, sx=1.0, sy=1.25)                       # tórax
    S.ball(x0 - .15, head_y - .34, .09); S.ball(x0 + .15, head_y - .34, .09)  # ombros
    if dress:
        S.ball(x0, head_y - .92, .24, sx=1.1, sy=1.2)
        S.ball(x0, head_y - 1.3, .3, sx=1.25, sy=1.0)
        S.ball(x0, head_y - 1.62, .28, sx=1.45, sy=.7)
    else:
        S.ball(x0, head_y - .9, .2, sx=1.05)
    H = Sculpt(c, c.m['satin'], thresh=.5)                               # cabelos
    for k in range(9):
        a = math.radians(30 + k * 15 * (1 if s > 0 else -1) + (0 if s > 0 else 180))
        H.ball(x0 - s * .04 + math.cos(a) * .15, head_y + .02 + math.sin(a) * .15, .07, z=.06)
    return H


def gemini(c):
    S = Sculpt(c, c.m['satin'])
    for x0, s in ((-.52, -1), (.52, 1)):
        human(c, S, x0, s, dress=True, head_y=.82)
        S.limb([(x0 + s * .16, .48), (x0 + s * .42, .72), (x0 + s * .5, 1.0)], .055, r2=.045)  # braço erguido
        S.limb([(x0 - s * .16, .46), (x0 - s * .3, .22), (0, .12)], .055, r2=.045)             # mãos dadas
        S.limb([(x0 - .1, -.92), (x0 - .12, -1.12)], .06)
        S.limb([(x0 + .1, -.92), (x0 + .12, -1.12)], .06)
        flat(c, star_pts(x0 + s * .52, 1.12, .14), c.m['gold'], z=.12, ext=.025, bev=.015)  # estrela na mão
        for k in range(5):  # pregas da túnica
            xx = x0 - .24 + k * .12
            tube(c, [(xx * .9 + x0 * .1, -.05), (xx, -.5), (x0 + (xx - x0) * 1.35, -.86)], .016, c.m['satin'], z=.27)
        tube(c, [(x0 - .2, .02), (x0, -.06), (x0 + .2, .02)], .025, c.m['gold'], z=.26)          # cinto
        eye(c, x0 + s * .07, .85, .17, .022)
    sphere(c, 0, .12, .1, .06, c.m['gold'])


def cancer(c):
    S = Sculpt(c, c.m['satin'])
    S.ball(0, -.12, .55, sx=1.3, sy=.92, sz=.65)                         # carapaça
    S.ball(0, .2, .25, sx=1.6, sy=.6)
    for sgn in (-1, 1):
        S.limb([(sgn * .45, .12), (sgn * .78, .32), (sgn * .82, .56)], .085, r2=.095)
        S.ball(sgn * .84, .82, .2, sx=.95, sy=1.3, rot=sgn * 12)          # pinça
        S.limb([(sgn * .95, .98), (sgn * 1.02, 1.12), (sgn * .96, 1.24)], .05, r2=.03)
        S.limb([(sgn * .72, 1.0), (sgn * .7, 1.14), (sgn * .78, 1.22)], .045, r2=.028)
        for i in range(4):
            y0 = -.02 - i * .16
            S.limb([(sgn * .6, y0), (sgn * 1.0, y0 + .1 - i * .05), (sgn * 1.22, y0 - .28 - i * .06)], .045, r2=.03)
        S.cap((sgn * .14, .32), (sgn * .2, .55), .032)                    # pedúnculo
        eye(c, sgn * .2, .6, .06, .055)
    B = Sculpt(c, c.m['gold'])                                           # tubérculos
    random.seed(7)
    for k in range(14):
        a = random.uniform(0, 2 * math.pi); r = random.uniform(.1, .45)
        B.ball(math.cos(a) * r * 1.3, -.12 + math.sin(a) * r * .8, .05, z=.32)
    tube(c, [(-.5, -.05), (-.25, .05), (0, .08), (.25, .05), (.5, -.05)], .02, c.m['gold'], z=.34)
    tube(c, [(-.45, -.35), (-.2, -.28), (0, -.26), (.2, -.28), (.45, -.35)], .02, c.m['gold'], z=.33)


def leo(c):
    S = Sculpt(c, c.m['satin'])
    S.ball(.3, -.15, .42, sx=1.75, sy=1.0, sz=.8)
    S.ball(-.42, -.05, .4)                                               # peito
    S.ball(.82, -.12, .34)                                               # anca
    for a, b, d in [((-.55, -.35), (-.58, -.72), (-.6, -1.0)), ((-.25, -.42), (-.22, -.75), (-.2, -1.02)),
                    ((.75, -.35), (.9, -.7), (.82, -1.0)), ((1.02, -.35), (1.14, -.66), (1.1, -.98))]:
        S.limb([a, b, d], .1, r2=.075)
    for p in [(-.64, -1.05), (-.24, -1.07), (.78, -1.05), (1.06, -1.03)]:
        S.ball(p[0], p[1], .085, sx=1.5, sy=.8)
    S.ball(-.78, .42, .25)                                               # cabeça
    S.ball(-.98, .32, .14, sx=1.3)                                       # focinho
    S.ball(-1.08, .34, .05)
    M = Sculpt(c, c.m['gold'], thresh=.55)                               # juba em mechas
    for ring, (rad, rr, n) in enumerate(((.3, .12, 16), (.42, .11, 18), (.53, .09, 20))):
        for k in range(n):
            a = 2 * math.pi * k / n + ring * .2
            x, y = math.cos(a) * rad, math.sin(a) * rad
            if x < -.15 and -.2 < y < .25:
                continue  # rosto livre
            M.ball(-.72 + x, .42 + y, rr, z=.12 - ring * .04)
    for k in range(7):  # mechas em espiral sobre a juba
        a = math.radians(40 + k * 40)
        cx, cy = -.72 + math.cos(a) * .44, .42 + math.sin(a) * .44
        tube(c, spiral(cx, cy, .08, .015, math.degrees(a), math.degrees(a) + 300, 16), .018, c.m['gold'], z=.24)
    tube(c, [(1.18, .02), (1.42, .2), (1.46, .55), (1.3, .76)], .035, c.m['gold'], z=.18, taper=(1, .7))
    T = Sculpt(c, c.m['gold'])
    T.ball(1.27, .82, .1, sy=1.3)
    S.ball(-.64, .62, .06, sx=1.4)                                       # orelha
    eye(c, -.88, .46, .22, .032)
    tube(c, [(-1.06, .24), (-.98, .2), (-.9, .22)], .012, c.m['enamel'], z=.2)
    tube(c, [(-.3, -.3), (0, -.1), (.4, -.05), (.75, -.1)], .02, c.m['satin'], z=.36)


def virgo(c):
    S = Sculpt(c, c.m['satin'])
    H = human(c, S, -.05, -1, dress=True, head_y=.86)
    for p in [(.08, .72, .12), (.14, .5, .1), (.17, .3, .08), (.16, .1, .06)]:  # cabelo longo
        H.ball(p[0], p[1], p[2], z=.04)
    tube(c, [(.05, .95), (.18, .7), (.2, .35), (.12, .05)], .03, c.m['gold'], z=.18, taper=(1, .3))
    tube(c, [(0, .98), (.12, .7), (.12, .4), (.04, .12)], .02, c.m['gold'], z=.2, taper=(1, .3))
    S.limb([(-.2, .48), (-.42, .25), (-.32, .08)], .055, r2=.045)        # braço segura o trigo
    S.limb([(.1, .48), (.22, .2), (.38, -.02)], .055, r2=.045)
    for k in range(7):                                                    # pregas do vestido
        xx = -.33 + k * .1
        tube(c, [(-.05 + (xx + .05) * .7, -.05), (xx, -.45), (-.05 + (xx + .05) * 1.75, -.82)], .018, c.m['satin'], z=.3)
    tube(c, [(-.5, -.82), (-.25, -.88), (0, -.84), (.25, -.88), (.42, -.82)], .025, c.m['gold'], z=.22)
    # feixe de trigo
    for k, (dx, h) in enumerate(((-.12, .95), (0, 1.1), (.12, .9))):
        top = (-.38 + dx * 1.6, .1 + h)
        tube(c, [(-.38, -.35), (-.38 + dx * .6, .2), top], .016, c.m['gold'], z=.24)
        G = Sculpt(c, c.m['gold'])
        for j in range(6):
            t = j / 6
            gx, gy = top[0] - dx * .3 * t, top[1] - .06 - t * .38
            for sgn in (-1, 1):
                G.ball(gx + sgn * .045, gy, .035, sx=1, sy=1.8, rot=-sgn * 25, z=.24)
        G.ball(top[0], top[1] + .02, .03, sy=1.8, z=.24)
    tube(c, [(-.42, .1), (-.34, .12)], .03, c.m['gold'], z=.3)
    flat(c, star_pts(-.05, 1.16, .11), c.m['gold'], z=.12, ext=.02, bev=.012)
    eye(c, -.12, .89, .17, .022)


def libra(c):
    G, Sat = c.m['gold'], c.m['satin']
    S = Sculpt(c, Sat)
    S.ball(0, -1.05, .2, sx=3.2, sy=.55)                                 # pedestal
    S.ball(0, -.9, .14, sx=1.8, sy=.6)
    tube(c, [(0, -.9), (0, .78)], .06, Sat, z=.1, sm=0)
    for y in (-.6, -.2, .2, .55):
        tube(c, spiral(0, y, .085, .085, 0, 360, 24), .022, G, z=.1, sm=0, closed=True)
    S.ball(0, .86, .11)
    flat(c, star_pts(0, 1.08, .1, n=4, k=.35), G, z=.1)
    tube(c, [(-1.02, .62), (-.5, .7), (0, .72), (.5, .7), (1.02, .62)], .045, G, z=.14)
    for sgn in (-1, 1):
        sphere(c, sgn * 1.02, .62, .14, .065, G)
        tube(c, spiral(sgn * .32, .5, .12, .02, 90 if sgn > 0 else 90, 90 + sgn * -320, 24), .022, G, z=.14)  # volutas
        P = Sculpt(c, Sat)
        cx = sgn * 1.0
        for off in (-.32, 0, .32):                                        # correntes de contas
            for j in range(10):
                t = j / 9
                P.ball(cx + off * t, .6 - t * .82, .022, z=.08)
        P.ball(cx, -.35, .3, sx=1.3, sy=.42)                             # prato
        P.ball(cx, -.25, .27, sx=1.25, sy=.3, neg=True)
        tube(c, [(cx - .38, -.24), (cx + .38, -.24)], .03, G, z=.16, sm=0)
        for j in range(5):
            sphere(c, cx - .28 + j * .14, -.36, .2, .025, G)


def scorpio(c):
    S = Sculpt(c, c.m['satin'])
    S.ball(0, -.6, .22, sx=1.25)                                         # cefalotórax
    for k, (y, r) in enumerate(((-.36, .2), (-.16, .21), (.04, .2), (.22, .18))):
        S.ball(0, y, r, sx=1.3, sy=.6)
    tail = [(.02, .42), (.08, .6), (.2, .76), (.38, .88), (.58, .9), (.75, .8)]
    for k, (x, y) in enumerate(tail):
        S.ball(x, y, .105 - k * .006, sx=1.05, sy=.85)
    S.ball(.84, .62, .11, sy=1.2)                                        # bulbo
    tube(c, [(.86, .52), (.84, .4), (.74, .34), (.66, .36)], .035, c.m['gold'], z=.12, taper=(1, .1))
    for sgn in (-1, 1):
        S.limb([(sgn * .16, -.66), (sgn * .45, -.82), (sgn * .62, -.62)], .06, r2=.07)
        S.ball(sgn * .78, -.4, .16, sx=.8, sy=1.4, rot=sgn * 30)
        S.limb([(sgn * .92, -.26), (sgn * 1.02, -.1), (sgn * .96, .02)], .045, r2=.026)
        S.limb([(sgn * .74, -.2), (sgn * .78, -.05), (sgn * .86, .02)], .04, r2=.024)
        for i in range(4):
            y0 = -.36 + i * .18
            S.limb([(sgn * .2, y0), (sgn * .55, y0 + .12), (sgn * .78, y0 - .12 + i * .04)], .04, r2=.026)
    for y in (-.36, -.16, .04, .22):                                      # placas segmentadas
        tube(c, [(-.24, y - .03), (0, y + .04), (.24, y - .03)], .018, c.m['gold'], z=.2)
    for x, y in tail[:-1]:
        sphere(c, x, y, .1, .03, c.m['gold'])
    for sgn in (-1, 1):
        eye(c, sgn * .07, -.6, .2, .028)


def sagittarius(c):
    S = Sculpt(c, c.m['satin'])
    S.ball(-.3, -.3, .38, sx=1.75, sy=.9, sz=.8)                         # corpo equino
    S.ball(.25, -.22, .32)
    S.ball(-.82, -.24, .32)
    for a, b, d in [((.25, -.48), (.32, -.78), (.3, -1.02)), ((.45, -.45), (.7, -.62), (.66, -.88)),
                    ((-.72, -.48), (-.78, -.78), (-.76, -1.02)), ((-.98, -.42), (-1.06, -.72), (-1.02, -.96))]:
        S.limb([a, b, d], .08, r2=.06)
    for p in [(.3, -1.07), (.66, -.93), (-.76, -1.07), (-1.02, -1.01)]:
        hoof(c, p[0], p[1], .07)
    S.ball(.32, .2, .2, sy=1.45)                                         # torso humano
    S.ball(.2, .38, .08); S.ball(.45, .38, .08)
    S.cap((.33, .5), (.34, .6), .06)
    S.ball(.35, .75, .15, sy=1.12)
    H = Sculpt(c, c.m['satin'], thresh=.5)
    for k in range(8):
        a = math.radians(70 + k * 22)
        H.ball(.33 + math.cos(a) * .14, .78 + math.sin(a) * .14, .065, z=.05)
    S.limb([(.45, .4), (.7, .48), (.95, .5)], .05, r2=.042)              # braço do arco
    S.limb([(.2, .4), (.22, .52), (.4, .52)], .05, r2=.042)              # braço que puxa
    tube(c, [(.92, -.02), (1.06, .2), (1.12, .5), (1.06, .8), (.92, 1.02)], .032, c.m['gold'], z=.16, taper=(.6, .6))
    tube(c, [(.92, -.02), (.42, .52), (.92, 1.02)], .008, c.m['gold'], z=.14, sm=0)
    tube(c, [(.3, .52), (1.3, .52)], .016, c.m['gold'], z=.2, sm=0)       # flecha
    flat(c, [(1.42, .52), (1.28, .6), (1.31, .52), (1.28, .44)], c.m['gold'], z=.16, ext=.03, bev=.012)
    for dy in (.06, -.06):
        flat(c, [(.3, .52), (.42, .52 + dy * 1.4), (.48, .52 + dy * 1.4), (.38, .52)], c.m['satin'], z=.16, ext=.015, bev=.008)
    for k in range(4):                                                    # cauda em mechas
        tube(c, [(-1.08, -.16), (-1.3, -.22 - k * .04), (-1.36 - k * .03, -.55 - k * .06)], .03, c.m['gold'], z=.14, taper=(1, .3))
    eye(c, .42, .78, .15, .022)


def capricorn(c):
    S = Sculpt(c, c.m['satin'])
    S.ball(-.62, .58, .19, sx=1.35, rot=-35)                             # cabeça de cabra
    S.ball(-.82, .42, .1, sx=1.3, rot=-50)
    S.cap((-.5, .48), (-.35, .2), .17)
    S.ball(-.3, .1, .32, sy=1.25)                                        # peito
    for a, b, d in [((-.42, -.1), (-.75, -.26), (-.92, -.14)), ((-.25, -.18), (-.55, -.42), (-.72, -.32))]:
        S.limb([a, b, d], .065, r2=.055)
    hoof(c, -.97, -.12, .06); hoof(c, -.76, -.3, .06)
    body = [(0, -.1, .3), (.32, -.3, .26), (.6, -.45, .21), (.86, -.42, .17), (1.03, -.24, .13), (1.06, .0, .1), (.96, .2, .08), (.82, .3, .065)]
    for x, y, r in body:
        S.ball(x, y, r)
    scale_arcs(c, body[:7], c.m['gold'])
    for k in range(5):                                                    # barbatana em leque
        a = math.radians(70 + k * 26)
        tube(c, [(.8, .3), (.8 + math.cos(a) * .42, .3 + math.sin(a) * .42)], .022, c.m['gold'], z=.12, taper=(1, .5))
    flat(c, [(.8, .3)] + [(.8 + math.cos(math.radians(a)) * .4, .3 + math.sin(math.radians(a)) * .4) for a in range(66, 180, 8)], c.m['satin'], z=.06, ext=.01, bev=.01)
    tube(c, [(-.52, .72), (-.36, .92), (-.08, 1.02), (.18, .92), (.24, .72)], .06, c.m['gold'], z=.2, taper=(1, .2), ridges=14, ridge_amp=.15)
    tube(c, [(-.82, .34), (-.86, .2), (-.8, .1)], .03, c.m['gold'], z=.12, taper=(1, .3))  # barbicha
    S.ball(-.5, .7, .06, sx=2.2, rot=170)
    eye(c, -.67, .63, .17, .028)
    for x, y in [(-.15, -.6), (.15, -.75), (.5, -.82)]:                   # ondas
        tube(c, spiral(x, y, .12, .02, 180, -140, 20), .02, c.m['silver'], z=.08)


def aquarius(c):
    S = Sculpt(c, c.m['satin'])
    human(c, S, -.42, 1, dress=True, head_y=.82)
    S.limb([(-.26, .48), (-.1, .6), (.02, .7)], .055, r2=.045)
    S.limb([(-.58, .48), (-.6, .82), (-.25, .92)], .055, r2=.045)
    S.limb([(-.52, -.92), (-.56, -1.12)], .06); S.limb([(-.32, -.92), (-.28, -1.12)], .06)
    for k in range(5):
        xx = -.66 + k * .12
        tube(c, [(xx * .9 - .04, -.05), (xx, -.5), (-.42 + (xx + .42) * 1.35, -.86)], .016, c.m['satin'], z=.27)
    U = Sculpt(c, c.m['gold'])                                           # ânfora inclinada
    U.ball(-.02, .85, .22, sx=1.0, sy=1.3, rot=-50)
    U.cap((.14, .72), (.28, .6), .08)
    tube(c, spiral(.3, .58, .09, .09, 0, 360, 20), .025, c.m['gold'], z=.14, closed=True, sm=0)
    tube(c, [(-.16, 1.0), (-.28, .9), (-.2, .74)], .022, c.m['gold'], z=.16)
    for k in range(3):
        tube(c, [(-.17 + k * .04, .74 + k * .12), (.12 + k * .05, .96 - k * .02)], .012, c.m['satin'], z=.24, sm=0)
    W = c.m['silver']
    for k in range(3):                                                    # cascata
        dx = (k - 1) * .07
        tube(c, [(.32 + dx, .56), (.5 + dx, .3), (.48 + dx * 1.5, -.05), (.62 + dx * 2, -.4), (.6 + dx * 2.6, -.8)], .03, W, z=.12, taper=(.7, 1.2))
    for x, y in [(.3, -1.0), (.62, -1.02), (.95, -.96), (.0, -1.05)]:
        tube(c, spiral(x, y, .14, .03, 180, -150, 24), .025, W, z=.1)
    random.seed(4)
    for k in range(10):
        sphere(c, .55 + random.uniform(-.3, .35), random.uniform(-.8, .3), .14, random.uniform(.02, .04), W)
    eye(c, -.35, .85, .17, .022)


def pisces(c):
    G, Sat = c.m['gold'], c.m['satin']

    def fish(a0, a1, R):
        S = Sculpt(c, Sat)
        rs = [.12, .19, .22, .21, .18, .14, .1, .07]
        chain = []
        for i, r in enumerate(rs):
            a = math.radians(a0 + (a1 - a0) * i / (len(rs) - 1))
            chain.append((math.cos(a) * R, math.sin(a) * R, r))
        for x, y, r in chain:
            S.ball(x, y, r, sz=.85)
        hx, hy, _ = chain[0]
        dx, dy = chain[0][0] - chain[1][0], chain[0][1] - chain[1][1]
        L = math.hypot(dx, dy); dx, dy = dx / L, dy / L
        S.ball(hx + dx * .08, hy + dy * .08, .09, sz=.8)                  # focinho
        # cauda em leque, na continuação do corpo
        tx, ty, _ = chain[-1]
        ex, ey = chain[-1][0] - chain[-2][0], chain[-1][1] - chain[-2][1]
        L = math.hypot(ex, ey); ex, ey = ex / L, ey / L
        px, py = -ey, ex
        fan = [(tx, ty)]
        for k in range(9):
            t = -1 + 2 * k / 8
            depth = .3 - .1 * math.cos(t * math.pi) * .6 - (.08 if abs(t) < .3 else 0)
            fan.append((tx + ex * depth + px * t * .22, ty + ey * depth + py * t * .22))
        flat(c, fan, Sat, z=.02, ext=.02, bev=.015)
        for k in range(7):
            t = -1 + 2 * k / 6
            tube(c, [(tx, ty), (tx + ex * .27 + px * t * .2, ty + ey * .27 + py * t * .2)], .012, G, z=.06, sm=0)
        # nadadeira dorsal (lado de fora do arco) com raios
        dors = []
        for i in range(2, 6):
            x, y, r = chain[i]
            n = math.hypot(x, y)
            dors.append((x / n * (R + r + .14 - abs(i - 3.5) * .05), y / n * (R + r + .14 - abs(i - 3.5) * .05)))
        base = [(chain[i][0] / R * (R + chain[i][2] * .6), chain[i][1] / R * (R + chain[i][2] * .6)) for i in range(2, 6)]
        flat(c, base + dors[::-1], Sat, z=.02, ext=.015, bev=.012)
        for b_, d_ in zip(base, dors):
            tube(c, [b_, d_], .012, G, z=.05, sm=0)
        # nadadeira peitoral
        x, y, r = chain[2]
        tube(c, [(x, y), (x * .78 - dx * .05, y * .78 - dy * .05)], .035, G, z=.14, taper=(1, .3))
        scale_arcs(c, chain[1:7], G)
        # guelra e olho
        gx, gy, gr = chain[1]
        h = math.degrees(math.atan2(dy, dx))
        tube(c, spiral(gx + dx * .02, gy + dy * .02, gr * .75, gr * .75, h + 180 - 70, h + 180 + 70, 14), .014, G, z=gr * .8, sm=0)
        eye(c, hx + dx * .03, hy + dy * .03, .11, .036)
        return hx + dx * .17, hy + dy * .17
    m1 = fish(165, 40, .7)
    m2 = fish(-15, -140, .7)
    cord = [m1, (-1.0, .45), (-1.12, 0), (-.95, -.55), (-.5, -.98), (0, -1.08), (.55, -.95), (1.0, -.5), (1.12, 0), (1.0, .45), m2]
    tube(c, cord, .016, G, z=.06)
    sphere(c, -1.12, 0, .08, .05, G)
    sphere(c, 1.12, 0, .08, .05, G)
    tube(c, spiral(0, 0, .2, .2, 0, 360, 40), .02, Sat, z=.06, closed=True, sm=0)
    flat(c, star_pts(0, 0, .14, n=8, k=.45), G, z=.06, ext=.02, bev=.01)


BEINGS = [aries, taurus, gemini, cancer, leo, virgo, libra, scorpio, sagittarius, capricorn, aquarius, pisces]


def build(i, cx, cy, z, scale, mats, flatten=.6):
    e = bpy.data.objects.new('being', None)
    bpy.context.collection.objects.link(e)
    e.location = (cx, cy, z)
    e.scale = (scale, scale, scale * flatten)
    ctx = Ctx(e, mats)
    BEINGS[i](ctx)
    return e
