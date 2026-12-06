/* =====================================================================
 * Cenários animados (canvas 2D + camadas CSS 3D) para cada tema.
 *   lobby     -> céu noturno suave
 *   zodiac    -> campo estelar com cintilação, constelações e estrelas cadentes
 *   pokemon -> pólen, folhas e vaga-lumes flutuando sobre a arena
 * ===================================================================== */
window.Scenes = (function () {
  const cv = document.getElementById('bg');
  const ctx = cv.getContext('2d');
  let W = 0, H = 0, theme = 'lobby', parts = [], shooting = [], t = 0;

  function resize() {
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    W = cv.clientWidth; H = cv.clientHeight;
    cv.width = W * dpr; cv.height = H * dpr;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    build();
  }

  function build() {
    parts = [];
    const n = theme === 'pokemon' ? 70 : theme === 'zodiac' ? 380 : 160;
    for (let i = 0; i < n; i++) {
      parts.push({
        x: Math.random() * W, y: Math.random() * H,
        r: theme === 'zodiac' ? Math.random() ** 3 * 2.2 + .3 : Math.random() * 2 + .6,
        p: Math.random() * Math.PI * 2,
        s: Math.random() * .6 + .2,
        kind: theme === 'pokemon' ? (i % 5 === 0 ? 'leaf' : i % 3 === 0 ? 'fly' : 'pollen') : 'star',
        hue: [200, 45, 290, 0][i % 4]
      });
    }
  }

  // constelações estilizadas (coordenadas relativas 0..1)
  const CONST = [
    [[.08, .22], [.12, .18], [.16, .21], [.2, .15], [.22, .24]],
    [[.82, .7], [.86, .64], [.9, .68], [.93, .6], [.88, .78]],
    [[.7, .12], [.74, .2], [.79, .16], [.83, .24]],
    [[.1, .75], [.15, .8], [.2, .74], [.18, .88]]
  ];

  function frame() {
    t += 1 / 60;
    ctx.clearRect(0, 0, W, H);
    if (theme === 'zodiac' || theme === 'lobby') drawStars();
    else drawForest();
    requestAnimationFrame(frame);
  }

  function drawStars() {
    for (const s of parts) {
      const a = .35 + .65 * Math.abs(Math.sin(t * s.s * 1.5 + s.p));
      ctx.globalAlpha = theme === 'lobby' ? a * .6 : a;
      ctx.fillStyle = s.r > 1.6 ? `hsl(${s.hue},80%,88%)` : '#fff';
      ctx.beginPath(); ctx.arc(s.x, s.y, s.r, 0, Math.PI * 2); ctx.fill();
      if (s.r > 1.9 && theme === 'zodiac') { // brilho em cruz
        ctx.globalAlpha = a * .5; ctx.fillRect(s.x - 6, s.y - .4, 12, .8); ctx.fillRect(s.x - .4, s.y - 6, .8, 12);
      }
    }
    if (theme === 'zodiac') {
      ctx.globalAlpha = .35 + .15 * Math.sin(t);
      ctx.strokeStyle = '#f6d98b'; ctx.lineWidth = 1;
      for (const c of CONST) {
        ctx.beginPath();
        c.forEach(([x, y], i) => i ? ctx.lineTo(x * W, y * H) : ctx.moveTo(x * W, y * H));
        ctx.stroke();
        for (const [x, y] of c) { ctx.fillStyle = '#fff6d0'; ctx.beginPath(); ctx.arc(x * W, y * H, 2.2, 0, 7); ctx.fill(); }
      }
      // estrelas cadentes
      if (Math.random() < .008) shooting.push({ x: Math.random() * W * .8, y: Math.random() * H * .4, l: 0 });
      ctx.globalAlpha = 1;
      shooting = shooting.filter(s => s.l < 1);
      for (const s of shooting) {
        s.l += .02;
        const x = s.x + s.l * 320, y = s.y + s.l * 160;
        const g = ctx.createLinearGradient(x - 90, y - 45, x, y);
        g.addColorStop(0, 'rgba(255,255,255,0)'); g.addColorStop(1, `rgba(255,250,220,${1 - s.l})`);
        ctx.strokeStyle = g; ctx.lineWidth = 2;
        ctx.beginPath(); ctx.moveTo(x - 90, y - 45); ctx.lineTo(x, y); ctx.stroke();
      }
    }
    ctx.globalAlpha = 1;
  }

  function drawForest() {
    for (const p of parts) {
      p.y += p.kind === 'leaf' ? p.s * 1.1 : -p.s * .3;
      p.x += Math.sin(t * p.s + p.p) * (p.kind === 'leaf' ? 1.2 : .4);
      if (p.y > H + 20) { p.y = -20; p.x = Math.random() * W; }
      if (p.y < -20) { p.y = H + 20; p.x = Math.random() * W; }
      if (p.kind === 'leaf') {
        ctx.save(); ctx.translate(p.x, p.y); ctx.rotate(t * p.s * 2 + p.p);
        ctx.globalAlpha = .85; ctx.fillStyle = p.hue === 45 ? '#e8b23a' : '#5fbf4a';
        ctx.beginPath(); ctx.ellipse(0, 0, 8, 3.6, 0, 0, Math.PI * 2); ctx.fill();
        ctx.restore();
      } else if (p.kind === 'fly') {
        const a = .4 + .6 * Math.abs(Math.sin(t * 2 * p.s + p.p));
        const g = ctx.createRadialGradient(p.x, p.y, 0, p.x, p.y, 10);
        g.addColorStop(0, `rgba(255,255,170,${a})`); g.addColorStop(1, 'rgba(255,255,170,0)');
        ctx.globalAlpha = 1; ctx.fillStyle = g; ctx.beginPath(); ctx.arc(p.x, p.y, 10, 0, 7); ctx.fill();
      } else {
        ctx.globalAlpha = .55; ctx.fillStyle = '#fffbe0';
        ctx.beginPath(); ctx.arc(p.x, p.y, p.r, 0, 7); ctx.fill();
      }
    }
    ctx.globalAlpha = 1;
  }

  // roda do zodíaco (SVG -> data URL) usada sob o tabuleiro
  function zodiacWheel() {
    let s = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 400 400" fill="none" stroke="#f6d98b" stroke-width="1.4">';
    s += '<circle cx="200" cy="200" r="196"/><circle cx="200" cy="200" r="160"/><circle cx="200" cy="200" r="120" stroke-dasharray="2 6"/>';
    for (let i = 0; i < 12; i++) {
      const a = (i * 30) * Math.PI / 180;
      s += `<line x1="${200 + Math.cos(a) * 160}" y1="${200 + Math.sin(a) * 160}" x2="${200 + Math.cos(a) * 196}" y2="${200 + Math.sin(a) * 196}"/>`;
    }
    for (let i = 0; i < 72; i++) {
      const a = (i * 5) * Math.PI / 180;
      s += `<line x1="${200 + Math.cos(a) * 154}" y1="${200 + Math.sin(a) * 154}" x2="${200 + Math.cos(a) * 160}" y2="${200 + Math.sin(a) * 160}"/>`;
    }
    s += '</svg>';
    return `url("data:image/svg+xml,${encodeURIComponent(s)}")`;
  }

  function arenaEmblem() {
    const s = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100"><path d="M50 4l40 23v46L50 96 10 73V27Z" fill="none" stroke="#fff" stroke-width="4"/><path d="M50 22c-8 14-20 17-17 32 3 12 31 12 34 0 3-15-9-18-17-32Z" fill="#fff"/></svg>';
    return `url("data:image/svg+xml,${encodeURIComponent(s)}")`;
  }

  document.documentElement.style.setProperty('--wheel', zodiacWheel());
  document.documentElement.style.setProperty('--emblem', arenaEmblem());
  window.addEventListener('resize', resize);
  resize();
  requestAnimationFrame(frame);

  return {
    set(next) {
      if (next === theme) return;
      theme = next;
      document.body.className = 'theme-' + next;
      shooting = [];
      build();
    }
  };
})();
