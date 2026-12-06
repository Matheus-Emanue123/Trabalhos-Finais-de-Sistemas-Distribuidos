/* =====================================================================
 * Tabuleiro 3D renderizado em WebGL (three.js).
 *
 * Cada carta é um MODELO 3D: corpo extrudado com cantos arredondados e
 * espessura (borda dourada no Zodíaco, creme no Pokémon), mais as faces
 * frente/verso texturizadas com a arte SVG da carta. Luz direcional com
 * sombras, animação de virar em arco, flutuar ao passar o mouse, tremer no
 * erro, saltar no acerto e brilho na cor do jogador que encontrou o par.
 *
 * A mesa e a decoração também são modeladas por tema:
 *   zodiac    -> mesa astral escura com moldura dourada, anel e glifos orbitando, poeira estelar
 *   pokemon -> campo de grama com linhas, moldura de madeira, árvores e pedras low-poly, folhas no ar
 *
 * Este módulo só DESENHA o estado oficial; quem decide é o servidor RMI.
 * ===================================================================== */
import * as THREE from '../vendor/three.module.min.js';

const CW = 1, CH = 1.4, CT = 0.04, GAP = 0.22, RADIUS = 0.07;
const TEX_W = 640, TEX_H = 896;

function roundedRect(w, h, r) {
  const s = new THREE.Shape(), x = -w / 2, y = -h / 2;
  s.moveTo(x + r, y);
  s.lineTo(x + w - r, y); s.quadraticCurveTo(x + w, y, x + w, y + r);
  s.lineTo(x + w, y + h - r); s.quadraticCurveTo(x + w, y + h, x + w - r, y + h);
  s.lineTo(x + r, y + h); s.quadraticCurveTo(x, y + h, x, y + h - r);
  s.lineTo(x, y + r); s.quadraticCurveTo(x, y, x + r, y);
  return s;
}

/** ShapeGeometry com UV normalizado 0..1 (para a textura cobrir a carta inteira). */
function faceGeometry(w, h, r) {
  const g = new THREE.ShapeGeometry(roundedRect(w, h, r), 6);
  const pos = g.attributes.position, uv = g.attributes.uv;
  for (let i = 0; i < pos.count; i++) uv.setXY(i, pos.getX(i) / w + .5, pos.getY(i) / h + .5);
  uv.needsUpdate = true;
  return g;
}

function canvasTex(w, h, draw, renderer) {
  const c = document.createElement('canvas'); c.width = w; c.height = h;
  draw(c.getContext('2d'), w, h);
  const t = new THREE.CanvasTexture(c);
  t.colorSpace = THREE.SRGBColorSpace;
  if (renderer) t.anisotropy = renderer.capabilities.getMaxAnisotropy();
  return t;
}

const easeInOut = t => t < .5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2;
const easeOutBack = t => 1 + 2.2 * Math.pow(t - 1, 3) + 1.2 * Math.pow(t - 1, 2);

class Board3D {
  constructor(container) {
    this.container = container;
    this.renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true });
    this.renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    this.renderer.shadowMap.enabled = true;
    this.renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    this.renderer.outputColorSpace = THREE.SRGBColorSpace;
    this.renderer.toneMapping = THREE.ACESFilmicToneMapping;
    this.renderer.toneMappingExposure = 1.05;
    container.appendChild(this.renderer.domElement);

    this.scene = new THREE.Scene();
    this.camera = new THREE.PerspectiveCamera(34, 1, .1, 200);
    this.clock = new THREE.Clock();
    this.ray = new THREE.Raycaster();
    this.pointer = new THREE.Vector2(9, 9);
    this.parallax = new THREE.Vector2();
    this.cards = [];
    this.texCache = {};
    this.theme = null;
    this.myTurn = false;
    this.lastVersion = -1;
    this.onPick = null;

    this.world = new THREE.Group(); this.scene.add(this.world);
    this.decor = new THREE.Group(); this.world.add(this.decor);
    this.cardGroup = new THREE.Group(); this.world.add(this.cardGroup);

    // luzes
    this.hemi = new THREE.HemisphereLight(0xffffff, 0x223344, 1.2);
    this.sun = new THREE.DirectionalLight(0xffffff, 2.6);
    this.sun.position.set(-4, 9, 5);
    this.sun.castShadow = true;
    this.sun.shadow.mapSize.set(2048, 2048);
    this.sun.shadow.bias = -0.0004;
    this.sun.shadow.normalBias = 0.02;
    this.accent = new THREE.PointLight(0xffd27a, 0, 0, 0);
    this.accent.position.set(0, 4, 0);
    this.scene.add(this.hemi, this.sun, this.sun.target, this.accent);

    // geometrias compartilhadas
    const body = new THREE.ExtrudeGeometry(roundedRect(CW, CH, RADIUS), { depth: CT, bevelEnabled: false, curveSegments: 6 });
    body.translate(0, 0, -CT / 2);
    this.geo = { body, face: faceGeometry(CW * .985, CH * .985, RADIUS * .95), glow: new THREE.PlaneGeometry(CW * 1.7, CH * 1.55) };
    this.glowTex = canvasTex(256, 256, (g, w, h) => {
      const gr = g.createRadialGradient(w / 2, h / 2, 10, w / 2, h / 2, w / 2);
      gr.addColorStop(0, 'rgba(255,255,255,1)'); gr.addColorStop(.45, 'rgba(255,255,255,.55)'); gr.addColorStop(1, 'rgba(255,255,255,0)');
      g.fillStyle = gr; g.fillRect(0, 0, w, h);
    });

    // interação
    const el = this.renderer.domElement;
    el.addEventListener('pointermove', e => this._pointer(e));
    el.addEventListener('pointerleave', () => { this.pointer.set(9, 9); });
    el.addEventListener('click', e => { this._pointer(e); const c = this._hit(); if (c && this.onPick) this.onPick(c.r, c.c); });

    new ResizeObserver(() => this._resize()).observe(container);
    this._resize();
    this.renderer.setAnimationLoop(() => this._frame());
  }

  // ------------------------------------------------------------ texturas das cartas
  _texture(deck, id) {
    const key = deck.id + ':' + id;
    if (this.texCache[key]) return this.texCache[key];
    const canvas = document.createElement('canvas'); canvas.width = TEX_W; canvas.height = TEX_H;
    const ctx = canvas.getContext('2d');
    ctx.fillStyle = '#222'; ctx.fillRect(0, 0, TEX_W, TEX_H);
    const tex = new THREE.CanvasTexture(canvas);
    tex.colorSpace = THREE.SRGBColorSpace;
    tex.anisotropy = this.renderer.capabilities.getMaxAnisotropy();
    const img = new Image();
    img.onload = () => {
      ctx.fillStyle = deck.edge; ctx.fillRect(0, 0, TEX_W, TEX_H); // cantos arredondados do render
      ctx.drawImage(img, 0, 0, TEX_W, TEX_H);
      tex.needsUpdate = true;
    };
    img.onerror = () => { // sem o render: usa o desenho SVG
      img.onerror = null;
      img.src = id === 'back' ? deck.svgBackURL() : deck.svgFrontURL(id);
    };
    img.src = id === 'back' ? deck.backURL() : deck.frontURL(id);
    return (this.texCache[key] = tex);
  }

  // ------------------------------------------------------------ montagem
  build(theme, rows, cols) {
    const deck = window.DECKS[theme];
    this.setTheme(theme, rows, cols);
    this.clearCards();
    this.rows = rows; this.cols = cols;
    const zod = theme === 'zodiac';
    const edgeMat = new THREE.MeshStandardMaterial({ color: deck.edge, metalness: zod ? .85 : .1, roughness: zod ? .28 : .6 });
    const backMat = new THREE.MeshStandardMaterial({ map: this._texture(deck, 'back'), roughness: .42, metalness: zod ? .15 : 0 });
    const now = this.clock.getElapsedTime();
    for (let r = 0; r < rows; r++) {
      for (let c = 0; c < cols; c++) {
        const root = new THREE.Group();
        const tilt = new THREE.Group();
        const flip = new THREE.Group();
        const body = new THREE.Group(); body.rotation.x = -Math.PI / 2;
        const edge = new THREE.Mesh(this.geo.body, edgeMat);
        const back = new THREE.Mesh(this.geo.face, backMat); back.position.z = CT / 2 + .001;
        const frontMat = new THREE.MeshStandardMaterial({ color: 0x111111, roughness: .4, metalness: zod ? .12 : 0 });
        const front = new THREE.Mesh(this.geo.face, frontMat); front.position.z = -CT / 2 - .001; front.rotation.y = Math.PI;
        for (const m of [edge, back, front]) { m.castShadow = true; m.receiveShadow = true; }
        body.add(edge, back, front);
        flip.add(body); tilt.add(flip); root.add(tilt);
        const glow = new THREE.Mesh(this.geo.glow, new THREE.MeshBasicMaterial({ map: this.glowTex, transparent: true, opacity: 0, depthWrite: false, blending: THREE.AdditiveBlending }));
        glow.rotation.x = -Math.PI / 2; glow.position.y = .005;
        root.add(glow);
        const x = (c - (cols - 1) / 2) * (CW + GAP), z = (r - (rows - 1) / 2) * (CH + GAP);
        root.position.set(x, 0, z);
        const card = {
          r, c, root, tilt, flip, front, frontMat, glow, home: new THREE.Vector3(x, CT / 2, z),
          value: -1, faceUp: false, flipFrom: 0, flipTo: 0, flipStart: -9, matched: false,
          hover: 0, shakeStart: -9, jumpStart: -9, dealStart: now + (r * cols + c) * .035, glowTarget: 0
        };
        edge.userData.card = back.userData.card = front.userData.card = card;
        root.position.y = 4; root.visible = true;
        this.cardGroup.add(root);
        this.cards.push(card);
      }
    }
    this.lastVersion = -1;
    this._fit();
  }

  clearCards() {
    for (const c of this.cards) { c.frontMat.dispose(); c.glow.material.dispose(); }
    this.cardGroup.clear();
    this.cards = [];
  }

  clear() { this.clearCards(); this.decor.clear(); this.theme = null; }

  /** Aplica o snapshot oficial vindo do servidor. */
  update(st, myTurn, colors) {
    this.myTurn = myTurn;
    const deck = window.DECKS[st.theme];
    const now = this.clock.getElapsedTime();
    const fresh = st.version !== this.lastVersion;
    for (const card of this.cards) {
      const v = st.values[card.r][card.c], o = st.owner[card.r][card.c];
      const up = v >= 0;
      if (up && card.value !== v) {
        card.frontMat.map = this._texture(deck, v);
        card.frontMat.color.set(0xffffff);
        card.frontMat.needsUpdate = true;
        card.value = v;
      }
      if (up !== card.faceUp) {
        card.flipFrom = this._flipProgress(card, now);
        card.flipTo = up ? 1 : 0;
        card.flipStart = now;
        card.faceUp = up;
      }
      if (!up) card.value = card.value; // mantém a textura até terminar de desvirar
      const matched = o >= 0;
      if (matched && !card.matched && fresh) card.jumpStart = now + .35;
      card.matched = matched;
      if (matched && st.players[o]) card.glow.material.color.set(colors[st.players[o].color]);
      card.glowTarget = matched ? .95 : 0;
      if (fresh && st.lastEvent === 'miss' && up && !matched) card.shakeStart = now + .55;
    }
    this.lastVersion = st.version;
  }

  _flipProgress(card, now) {
    const p = Math.min(1, Math.max(0, (now - card.flipStart) / .6));
    return card.flipFrom + (card.flipTo - card.flipFrom) * easeInOut(p);
  }

  // ------------------------------------------------------------ cenário 3D por tema
  setTheme(theme, rows, cols) {
    const key = `${theme}:${rows}x${cols}`;
    if (this.theme === key) return;
    this.theme = key;
    this.decor.clear();
    const W = cols * (CW + GAP) + .9, D = rows * (CH + GAP) + .9;
    const zod = theme === 'zodiac';

    this.hemi.color.set(zod ? 0x8a9cff : 0xfff6e0);
    this.hemi.groundColor.set(zod ? 0x120a30 : 0x2f6a2a);
    this.hemi.intensity = zod ? 1.0 : 1.5;
    this.sun.color.set(zod ? 0xdfe6ff : 0xfff0d0);
    this.sun.intensity = zod ? 2.2 : 2.8;
    this.accent.color.set(zod ? 0xffcf70 : 0xffffff);
    this.accent.intensity = zod ? 5 : 0;
    this.accent.position.set(0, 6, -2);
    const s = Math.max(W, D) * .75;
    Object.assign(this.sun.shadow.camera, { left: -s, right: s, top: s, bottom: -s, near: .5, far: 40 });
    this.sun.shadow.camera.updateProjectionMatrix();

    // mesa
    const slab = new THREE.Mesh(
      new THREE.ExtrudeGeometry(roundedRect(W, D, .35), { depth: .28, bevelEnabled: true, bevelThickness: .05, bevelSize: .05, bevelSegments: 3, curveSegments: 10 }),
      new THREE.MeshStandardMaterial({ color: zod ? 0x0c1030 : 0x8a5a2c, metalness: zod ? .6 : .05, roughness: zod ? .35 : .75 }));
    slab.rotation.x = -Math.PI / 2; slab.position.y = -.33; slab.receiveShadow = true; slab.castShadow = true;
    this.decor.add(slab);

    const top = new THREE.Mesh(faceGeometry(W - .32, D - .32, .25),
      new THREE.MeshStandardMaterial({ map: zod ? this._starTable(W, D) : this._grassTable(W, D), roughness: zod ? .55 : .95, metalness: zod ? .2 : 0 }));
    top.rotation.x = -Math.PI / 2; top.position.y = .002; top.receiveShadow = true;
    this.decor.add(top);

    // moldura
    const outer = roundedRect(W + .02, D + .02, .36), inner = roundedRect(W - .3, D - .3, .25);
    outer.holes.push(inner);
    const frame = new THREE.Mesh(new THREE.ExtrudeGeometry(outer, { depth: .09, bevelEnabled: true, bevelThickness: .02, bevelSize: .02, bevelSegments: 2, curveSegments: 10 }),
      new THREE.MeshStandardMaterial({ color: zod ? 0xe0b25a : 0xc98b4a, metalness: zod ? .95 : .05, roughness: zod ? .22 : .7 }));
    frame.rotation.x = -Math.PI / 2; frame.position.y = -.04; frame.castShadow = true; frame.receiveShadow = true;
    this.decor.add(frame);

    if (zod) this._zodiacDecor(W, D); else this._forestDecor(W, D);
  }

  _starTable(W, D) {
    return canvasTex(1024, Math.round(1024 * D / W), (g, w, h) => {
      const gr = g.createRadialGradient(w / 2, h / 2, 10, w / 2, h / 2, Math.max(w, h) * .7);
      gr.addColorStop(0, '#2a2770'); gr.addColorStop(.6, '#0e1236'); gr.addColorStop(1, '#060818');
      g.fillStyle = gr; g.fillRect(0, 0, w, h);
      for (let i = 0; i < 500; i++) {
        g.globalAlpha = Math.random() * .7 + .1; g.fillStyle = '#fff';
        g.beginPath(); g.arc(Math.random() * w, Math.random() * h, Math.random() * 1.6 + .2, 0, 7); g.fill();
      }
      g.globalAlpha = .35; g.strokeStyle = '#f6d98b'; g.lineWidth = 2;
      const R = Math.min(w, h) * .46;
      for (const k of [1, .82, .6]) { g.beginPath(); g.arc(w / 2, h / 2, R * k, 0, 7); g.stroke(); }
      for (let i = 0; i < 12; i++) {
        const a = i * Math.PI / 6;
        g.beginPath(); g.moveTo(w / 2 + Math.cos(a) * R * .82, h / 2 + Math.sin(a) * R * .82); g.lineTo(w / 2 + Math.cos(a) * R, h / 2 + Math.sin(a) * R); g.stroke();
      }
      g.globalAlpha = .55; g.lineWidth = 3; g.strokeRect(14, 14, w - 28, h - 28);
    }, this.renderer);
  }

  _grassTable(W, D) {
    return canvasTex(1024, Math.round(1024 * D / W), (g, w, h) => {
      const n = 10;
      for (let i = 0; i < n; i++) { g.fillStyle = i % 2 ? '#4caf50' : '#43a047'; g.fillRect(i * w / n, 0, w / n + 1, h); }
      for (let i = 0; i < 4000; i++) { // textura de grama
        g.fillStyle = Math.random() < .5 ? 'rgba(20,80,20,.18)' : 'rgba(180,255,150,.12)';
        g.fillRect(Math.random() * w, Math.random() * h, 1.5, 4);
      }
      g.strokeStyle = 'rgba(255,255,255,.9)'; g.lineWidth = 7;
      g.strokeRect(22, 22, w - 44, h - 44);
      g.beginPath(); g.moveTo(w / 2, 22); g.lineTo(w / 2, h - 22); g.stroke();
      g.beginPath(); g.arc(w / 2, h / 2, Math.min(w, h) * .16, 0, 7); g.stroke();
      g.fillStyle = 'rgba(255,255,255,.9)'; g.beginPath(); g.arc(w / 2, h / 2, 9, 0, 7); g.fill();
      const bw = w * .12, bh = h * .4;
      g.strokeRect(22, h / 2 - bh / 2, bw, bh); g.strokeRect(w - 22 - bw, h / 2 - bh / 2, bw, bh);
    }, this.renderer);
  }

  _zodiacDecor(W, D) {
    const R = Math.max(W, D) * .62;
    const gold = new THREE.MeshStandardMaterial({ color: 0xf0c868, metalness: 1, roughness: .25, emissive: 0x3a2808 });
    this.ring = new THREE.Group();
    const torus = new THREE.Mesh(new THREE.TorusGeometry(R, .035, 12, 160), gold);
    torus.rotation.x = Math.PI / 2;
    const torus2 = new THREE.Mesh(new THREE.TorusGeometry(R * 1.06, .015, 8, 160), gold);
    torus2.rotation.x = Math.PI / 2;
    this.ring.add(torus, torus2);
    const deck = window.DECKS.zodiac;
    for (let i = 0; i < 12; i++) {
      const a = i * Math.PI / 6;
      // medalhão com o glifo do signo, desenhado num canvas a partir do path SVG
      const tex = canvasTex(128, 128, (g, w) => {
        g.fillStyle = '#0a0d26'; g.beginPath(); g.arc(64, 64, 58, 0, 7); g.fill();
        g.strokeStyle = '#f0c868'; g.lineWidth = 5; g.stroke();
        g.lineWidth = 1.5; g.globalAlpha = .6; g.beginPath(); g.arc(64, 64, 49, 0, 7); g.stroke(); g.globalAlpha = 1;
        g.save(); g.translate(34, 34); g.scale(1.5, 1.5);
        g.strokeStyle = '#f6d98b'; g.lineWidth = 3; g.lineCap = 'round'; g.lineJoin = 'round';
        g.shadowColor = 'rgba(255,215,120,.9)'; g.shadowBlur = 6;
        g.stroke(new Path2D(deck.glyphs[i])); g.restore();
      }, this.renderer);
      const sp = new THREE.Sprite(new THREE.SpriteMaterial({ map: tex, transparent: true }));
      sp.userData.glyph = i;
      sp.scale.set(.6, .6, 1);
      sp.position.set(Math.cos(a) * R, .35, Math.sin(a) * R);
      this.ring.add(sp);
    }
    this.ring.position.y = .1;
    this.decor.add(this.ring);

    // poeira estelar
    const n = 900, pos = new Float32Array(n * 3);
    for (let i = 0; i < n; i++) {
      const r = R * (.8 + Math.random() * 1.6), a = Math.random() * Math.PI * 2, y = Math.random() * 4 - .5;
      pos.set([Math.cos(a) * r, y, Math.sin(a) * r], i * 3);
    }
    const g = new THREE.BufferGeometry(); g.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    this.dust = new THREE.Points(g, new THREE.PointsMaterial({ color: 0xfff2c8, size: .045, transparent: true, opacity: .85, depthWrite: false, blending: THREE.AdditiveBlending }));
    this.decor.add(this.dust);
    this.leaves = null;
  }

  _forestDecor(W, D) {
    this.ring = null; this.dust = null;
    const trunkMat = new THREE.MeshStandardMaterial({ color: 0x7a4a24, roughness: .9, flatShading: true });
    const leafMats = [0x3f9d4f, 0x5fbf4a, 0x2f7a3a].map(c => new THREE.MeshStandardMaterial({ color: c, roughness: .8, flatShading: true }));
    const rockMat = new THREE.MeshStandardMaterial({ color: 0x9a958c, roughness: .95, flatShading: true });
    const tree = (x, z, s) => {
      const t = new THREE.Group();
      const trunk = new THREE.Mesh(new THREE.CylinderGeometry(.1 * s, .16 * s, 1.1 * s, 7), trunkMat);
      trunk.position.y = .55 * s; t.add(trunk);
      [[0, 1.35, 0, .75], [.32, 1.1, .1, .5], [-.3, 1.15, -.1, .55], [0, 1.8, 0, .5]].forEach(([dx, dy, dz, r], i) => {
        const f = new THREE.Mesh(new THREE.IcosahedronGeometry(r * s, 0), leafMats[i % 3]);
        f.position.set(dx * s, dy * s, dz * s); f.rotation.set(Math.random(), Math.random(), 0); t.add(f);
      });
      t.traverse(m => { if (m.isMesh) { m.castShadow = true; m.receiveShadow = true; } });
      t.position.set(x, -.33, z); this.decor.add(t);
    };
    const hx = W / 2 + .9, hz = D / 2 + .7;
    tree(-hx, -hz, 1.3); tree(hx, -hz, 1.1); tree(-hx - .4, hz * .2, 1.0); tree(hx + .5, -hz * .1, 1.25);
    tree(-hx * .45, -hz - .9, .9); tree(hx * .55, -hz - 1, 1.05);
    for (let i = 0; i < 8; i++) {
      const a = Math.random() * Math.PI * 2, rr = Math.max(W, D) * .55 + Math.random();
      const rock = new THREE.Mesh(new THREE.DodecahedronGeometry(.12 + Math.random() * .16, 0), rockMat);
      rock.position.set(Math.cos(a) * rr, -.28, Math.sin(a) * rr * .8);
      rock.castShadow = true; this.decor.add(rock);
    }
    const ground = new THREE.Mesh(new THREE.CircleGeometry(Math.max(W, D) * 1.6, 48),
      new THREE.MeshStandardMaterial({ color: 0x4c9a5a, roughness: 1, transparent: true, opacity: .0 }));
    ground.rotation.x = -Math.PI / 2; ground.position.y = -.34;
    ground.material = new THREE.ShadowMaterial({ opacity: .25 });
    ground.receiveShadow = true; this.decor.add(ground);

    // folhas flutuando
    const n = 160, pos = new Float32Array(n * 3);
    for (let i = 0; i < n; i++) pos.set([(Math.random() - .5) * W * 2.2, Math.random() * 4, (Math.random() - .5) * D * 2.2], i * 3);
    const g = new THREE.BufferGeometry(); g.setAttribute('position', new THREE.BufferAttribute(pos, 3));
    this.leaves = new THREE.Points(g, new THREE.PointsMaterial({ color: 0xfff6a0, size: .06, transparent: true, opacity: .9, depthWrite: false, blending: THREE.AdditiveBlending }));
    this.decor.add(this.leaves);
  }

  // ------------------------------------------------------------ câmera
  _fit() {
    if (!this.rows) return;
    const W = this.cols * (CW + GAP) + 1.1, D = this.rows * (CH + GAP) + 1.1;
    const cam = this.camera, ang = THREE.MathUtils.degToRad(58);
    const corners = [[-W / 2, -D / 2], [W / 2, -D / 2], [-W / 2, D / 2], [W / 2, D / 2]].map(([x, z]) => new THREE.Vector3(x, 0, z));
    let dist = 2;
    for (; dist < 80; dist += .2) {
      cam.position.set(0, Math.sin(ang) * dist, Math.cos(ang) * dist);
      cam.lookAt(0, 0, .15);
      cam.updateMatrixWorld();
      if (corners.every(p => { const q = p.clone().project(cam); return Math.abs(q.x) < .93 && Math.abs(q.y) < .9; })) break;
    }
    this.camDist = dist; this.camAng = ang;
  }

  _resize() {
    const w = this.container.clientWidth, h = this.container.clientHeight;
    if (!w || !h) return;
    this.renderer.setSize(w, h, false);
    this.renderer.domElement.style.width = w + 'px';
    this.renderer.domElement.style.height = h + 'px';
    this.camera.aspect = w / h;
    this.camera.updateProjectionMatrix();
    this._fit();
  }

  _pointer(e) {
    const r = this.renderer.domElement.getBoundingClientRect();
    this.pointer.set(((e.clientX - r.left) / r.width) * 2 - 1, -((e.clientY - r.top) / r.height) * 2 + 1);
    this.parallax.set(this.pointer.x, this.pointer.y);
  }

  _hit() {
    if (Math.abs(this.pointer.x) > 1) return null;
    this.ray.setFromCamera(this.pointer, this.camera);
    const hits = this.ray.intersectObjects(this.cardGroup.children, true);
    for (const h of hits) if (h.object.userData.card) return h.object.userData.card;
    return null;
  }

  // ------------------------------------------------------------ animação
  _frame() {
    const dt = Math.min(this.clock.getDelta(), .05), now = this.clock.getElapsedTime();
    if (this.camDist) { // leve parallax da câmera seguindo o mouse
      const px = this.parallax.x * .35, py = this.parallax.y * .25;
      const a = this.camAng + py * .05;
      this.camera.position.lerp(new THREE.Vector3(px, Math.sin(a) * this.camDist, Math.cos(a) * this.camDist), .05);
      this.camera.lookAt(0, 0, .15);
    }
    const hovered = this.myTurn ? this._hit() : null;
    this.renderer.domElement.style.cursor = hovered && !hovered.faceUp ? 'pointer' : (this.myTurn ? 'default' : 'not-allowed');

    for (const c of this.cards) {
      // distribuição inicial
      const dp = Math.min(1, Math.max(0, (now - c.dealStart) / .7));
      const deal = easeOutBack(dp);
      // virar (arco)
      const fp = Math.min(1, Math.max(0, (now - c.flipStart) / .6));
      const f = c.flipFrom + (c.flipTo - c.flipFrom) * easeInOut(fp);
      const arc = fp < 1 ? Math.sin(Math.PI * fp) * .9 : 0;
      c.flip.rotation.z = f * Math.PI;
      // hover
      c.hover += ((hovered === c && !c.faceUp ? 1 : 0) - c.hover) * Math.min(1, dt * 12);
      // salto do acerto
      const jp = (now - c.jumpStart) / .8;
      const jump = jp > 0 && jp < 1 ? Math.sin(Math.PI * jp) * 1.1 : 0;
      c.tilt.rotation.y = jp > 0 && jp < 1 ? easeInOut(jp) * Math.PI * 2 : 0;
      // tremida do erro
      const sp = (now - c.shakeStart) / .5;
      c.tilt.rotation.z = sp > 0 && sp < 1 ? Math.sin(sp * 30) * .12 * (1 - sp) : 0;
      c.tilt.rotation.x = -c.hover * .18;
      const matchedFloat = c.matched ? .06 + Math.sin(now * 2 + c.r + c.c) * .02 : 0;
      c.root.position.set(c.home.x, c.home.y + (1 - deal) * 5 + arc + c.hover * .28 + jump + matchedFloat, c.home.z - (1 - deal) * 2);
      c.root.rotation.y = (1 - deal) * .8;
      // brilho do par
      c.glow.material.opacity += (c.glowTarget * (.75 + Math.sin(now * 3) * .2) - c.glow.material.opacity) * Math.min(1, dt * 5);
      c.glow.position.y = -c.root.position.y + c.home.y + .006;
    }
    if (this.ring) {
      this.ring.rotation.y += dt * .06;
      this.ring.children.forEach(o => { if (o.isSprite) o.position.y = .35 + Math.sin(now * 1.5 + o.userData.glyph) * .08; });
    }
    if (this.dust) { this.dust.rotation.y -= dt * .02; this.dust.material.opacity = .6 + Math.sin(now * 2) * .25; }
    if (this.leaves) {
      const p = this.leaves.geometry.attributes.position;
      for (let i = 0; i < p.count; i++) {
        let y = p.getY(i) - dt * (.15 + (i % 5) * .03);
        if (y < -.3) y = 4;
        p.setY(i, y); p.setX(i, p.getX(i) + Math.sin(now + i) * dt * .1);
      }
      p.needsUpdate = true;
      this.leaves.material.opacity = .55 + Math.sin(now * 3) * .3;
    }
    this.renderer.render(this.scene, this.camera);
  }
}

window.Board3D = Board3D;
if (window.__board3dReady) window.__board3dReady(Board3D);
