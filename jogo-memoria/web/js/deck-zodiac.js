/* =====================================================================
 * Deck ZODÍACO — 12 cartas. Cada carta: glifo do signo + o "ser" que ele
 * representa, em traço dourado sobre o céu do seu elemento.
 * O índice no array é o número do par usado na matriz do servidor.
 * ===================================================================== */
(function () {
  const G = '#f6d98b';   // dourado

  // glifos desenhados em caixa 40x40
  const GLYPH = {
    aries: 'M20 36V17C20 6 6 4 6 14c0 4 3 6 5 5M20 17c0-11 14-13 14-3 0 4-3 6-5 5',
    taurus: 'M6 6c3 10 25 10 28 0M20 17a9 9 0 1 0 .01 0',
    gemini: 'M8 6c8 4 16 4 24 0M8 34c8-4 16-4 24 0M15 8.5v23M25 8.5v23',
    cancer: 'M7 14a5 5 0 1 0 10 0 5 5 0 1 0-10 0M17 14c5-8 14-8 18-2M23 26a5 5 0 1 0 10 0 5 5 0 1 0-10 0M23 26c-5 8-14 8-18 2',
    leo: 'M6 24a6 6 0 1 0 12 0 6 6 0 1 0-12 0M18 24c0-12-5-17 2-20 8-3 12 6 6 16-4 8 0 14 6 12',
    virgo: 'M5 10c3-3 6-1 6 3v19M11 13c0-8 8-8 8 0v19M19 13c0-8 8-8 8 0v13c0 8 7 8 7 0 0-6-6-4-8 4',
    libra: 'M6 34h28M6 27h8c-3-13 15-13 12 0h8',
    scorpio: 'M5 10c3-3 6-1 6 3v19M11 13c0-8 8-8 8 0v19M19 13c0-8 8-8 8 0v17c0 3 3 4 7 1M30 27l4 4-4 3',
    sagittarius: 'M8 33L32 9M21 9h11v11M12 20l9 9',
    capricorn: 'M5 9l6 22 6-22c1-4 5-4 5 2v14c0 8 12 8 11 0-1-8-11-5-11 2 0 7-6 9-11 7',
    aquarius: 'M4 16l7-6 7 6 7-6 7 6 4-3M4 28l7-6 7 6 7-6 7 6 4-3',
    pisces: 'M9 6c9 8 9 20 0 28M31 6c-9 8-9 20 0 28M6 20h28'
  };

  // utilitário: "estrela" de mais pontas (juba do leão etc.)
  function burst(cx, cy, n, r1, r2) {
    let d = '';
    for (let i = 0; i <= n * 2; i++) {
      const a = (Math.PI * i) / n - Math.PI / 2;
      const r = i % 2 ? r2 : r1;
      d += (i ? 'L' : 'M') + (cx + Math.cos(a) * r).toFixed(1) + ' ' + (cy + Math.sin(a) * r).toFixed(1);
    }
    return d + 'Z';
  }
  function grains(x1, y1, x2, y2, n) {
    let s = '';
    for (let i = 0; i < n; i++) {
      const t = i / n, x = x1 + (x2 - x1) * t, y = y1 + (y2 - y1) * t;
      s += `<ellipse cx="${x - 6}" cy="${y}" rx="6" ry="3" transform="rotate(-35 ${x - 6} ${y})"/>`;
      s += `<ellipse cx="${x + 6}" cy="${y - 2}" rx="6" ry="3" transform="rotate(35 ${x + 6} ${y - 2})"/>`;
    }
    return s;
  }
  const fishPath = 'M0 0C15-13 36-13 46 0 36 13 15 13 0 0ZM46 0l13-11v22Z';

  // os "seres" em caixa 200x200
  const BEING = {
    aries: `
      <path d="M60 120c-10-20 10-35 25-28 7-14 30-14 37-2 13-8 33 2 28 18 15 7 10 32-5 32-5 12-25 12-33 5-12 10-32 7-37-3-17 3-25-12-15-22Z"/>
      <path d="M85 145v26M100 148v26M125 146v25M140 140v28"/>
      <path d="M64 98c-17-6-32 8-26 26 4 11 17 8 22 0"/>
      <path d="M62 98c8-20 36-16 32 2-2 14-22 12-20 0 2-7 11-6 10 0" stroke-width="4"/>
      <circle cx="48" cy="110" r="2.5" fill="${G}"/>
      <path d="M95 105c5-4 10-4 14 0M110 118c5-4 10-4 14 0M80 122c5-4 10-4 14 0" opacity=".6"/>`,
    taurus: `
      <path d="M62 75c-22-5-32-30-17-45 0 20 15 30 33 32M138 75c22-5 32-30 17-45 0 20-15 30-33 32" stroke-width="4"/>
      <path d="M70 60c10-8 50-8 60 0 10 20 2 50-5 70-5 20-45 20-50 0-7-20-15-50-5-70Z"/>
      <path d="M70 72L46 84l20 6M130 72l24 12-20 6"/>
      <ellipse cx="100" cy="135" rx="26" ry="17"/>
      <circle cx="90" cy="134" r="4" fill="${G}"/><circle cx="110" cy="134" r="4" fill="${G}"/>
      <path d="M78 95l12 4M122 95l-12 4" stroke-width="4"/>
      <circle cx="100" cy="158" r="9"/>
      <path d="M88 68c4 6 20 6 24 0" opacity=".6"/>`,
    gemini: `
      <circle cx="72" cy="58" r="14"/><circle cx="128" cy="58" r="14"/>
      <path d="M72 74L56 140h32ZM128 74l-16 66h32Z"/>
      <path d="M66 140v34M80 140v34M120 140v34M134 140v34"/>
      <path d="M64 88L46 120M136 88l18 32M80 88l20 20 20-20"/>
      <path d="${burst(100, 112, 4, 8, 3)}" fill="${G}"/>
      <path d="${burst(72, 28, 4, 7, 2.5)}" fill="${G}"/><path d="${burst(128, 28, 4, 7, 2.5)}" fill="${G}"/>`,
    cancer: `
      <ellipse cx="100" cy="115" rx="45" ry="30"/>
      <path d="M70 108c12-10 48-10 60 0M76 124c10-6 38-6 48 0" opacity=".6"/>
      <path d="M62 103C47 93 42 80 46 70M138 103c15-10 20-23 16-33"/>
      <path d="M46 70c-15-10-13-30 3-28-4 10 2 16 10 14-2 10-8 14-13 14ZM154 70c15-10 13-30-3-28 4 10-2 16-10 14 2 10 8 14 13 14Z"/>
      <path d="M58 120l-23 10-7 18M62 131l-20 14-2 17M71 139l-15 16 0 17M142 120l23 10 7 18M138 131l20 14 2 17M129 139l15 16v17"/>
      <path d="M90 88V74M110 88V74"/><circle cx="90" cy="70" r="5" fill="${G}"/><circle cx="110" cy="70" r="5" fill="${G}"/>`,
    leo: `
      <path d="${burst(100, 102, 16, 78, 56)}" stroke-linejoin="round"/>
      <path d="${burst(100, 102, 16, 62, 48)}" opacity=".5"/>
      <circle cx="68" cy="66" r="10"/><circle cx="132" cy="66" r="10"/>
      <ellipse cx="100" cy="106" rx="38" ry="42" fill="rgba(20,10,0,.35)"/>
      <path d="M78 96c4-6 12-6 16 0-4 4-12 4-16 0ZM106 96c4-6 12-6 16 0-4 4-12 4-16 0Z" fill="${G}"/>
      <path d="M90 116h20l-10 10Z" fill="${G}"/>
      <path d="M100 126v7m0 0c-6 8-14 6-16 2m16-2c6 8 14 6 16 2"/>
      <path d="M74 122h-16M74 128l-14 4M126 122h16M126 128l14 4" opacity=".6"/>`,
    virgo: `
      <path d="M86 84c-30-16-46 6-41 36 15-10 25-15 37-20" opacity=".8"/>
      <circle cx="96" cy="54" r="16"/>
      <path d="M81 48c-6 25-10 45-18 62M111 48c5 22 9 36 15 46"/>
      <path d="M96 72c-15 8-20 38-25 98h60c-8-50-18-88-35-98Z"/>
      <path d="M82 120c10 4 24 4 34 0M78 145c14 5 30 5 44 0" opacity=".6"/>
      <path d="M102 92l26 14 10-14"/>
      <path d="M140 176l4-130"/>
      <g fill="rgba(246,217,139,.35)">${grains(143, 92, 145, 46, 5)}</g>
      <path d="${burst(70, 40, 4, 6, 2)}" fill="${G}"/>`,
    libra: `
      <path d="M100 52v112M70 172h60l-10-10H80ZM44 70h112"/>
      <circle cx="100" cy="46" r="7"/>
      <path d="M50 70l-16 52M50 70l16 52M150 70l-16 52M150 70l16 52"/>
      <path d="M28 122q22 22 44 0ZM128 122q22 22 44 0Z" fill="rgba(246,217,139,.25)"/>
      <path d="${burst(100, 100, 4, 9, 3)}" fill="${G}"/>`,
    scorpio: `
      <ellipse cx="100" cy="118" rx="20" ry="26"/>
      <path d="M90 100v24M110 100v24" opacity=".5"/>
      ${[[106, 150, 10], [120, 160, 9], [136, 158, 8.5], [149, 146, 8], [155, 129, 7.5], [152, 112, 7], [144, 99, 6.5]]
        .map(([x, y, r]) => `<circle cx="${x}" cy="${y}" r="${r}"/>`).join('')}
      <path d="M140 93c-6-12 2-20 12-16l-6 10" fill="rgba(246,217,139,.4)" stroke-width="3.5"/>
      <path d="M88 98C74 86 68 72 72 58M112 98c14-12 20-26 16-40"/>
      <path d="M72 58c-14-6-14-26 2-26-3 9 2 14 9 12-1 9-6 14-11 14ZM128 58c14-6 14-26-2-26 3 9-2 14-9 12 1 9 6 14 11 14Z"/>
      <path d="M81 110l-22-6M80 120l-24 4M82 130l-20 12M86 138l-14 18M119 110l22-6M120 120l24 4"/>
      <circle cx="94" cy="102" r="2.5" fill="${G}"/><circle cx="106" cy="102" r="2.5" fill="${G}"/>`,
    sagittarius: `
      <ellipse cx="122" cy="128" rx="40" ry="20"/>
      <path d="M92 140l-6 32M106 146l2 28M142 146l-4 28M156 136l6 34"/>
      <path d="M160 122c20 4 22 26 10 36" stroke-width="4"/>
      <path d="M90 124L86 82"/>
      <circle cx="86" cy="68" r="12"/>
      <path d="M58 40Q30 86 58 132" stroke-width="4"/>
      <path d="M58 40l22 46-22 46" opacity=".7"/>
      <path d="M86 92L58 86M86 92l-6-6M80 86H22"/>
      <path d="M22 86l10-7M22 86l10 7" stroke-width="4"/>
      <path d="${burst(150, 50, 4, 8, 3)}" fill="${G}"/>`,
    capricorn: `
      <path d="M62 60c-10 0-15 15-10 25 5 7 15 5 20-3"/>
      <path d="M66 58c5-23 30-28 35-13" stroke-width="4"/>
      <path d="M53 85l-3 14 8-8"/>
      <path d="M72 62c15 0 25 4 30 8 30 0 50 30 40 60-8 20-30 20-25 35"/>
      <path d="M72 82c10 13 30 18 45 18 10 10 13 25 5 40"/>
      <path d="M78 94l-6 30M92 100l-2 30"/>
      <path d="M117 165l-16 10M117 165l14 13" stroke-width="4"/>
      <path d="M108 110c6-4 12-4 16 0M114 126c6-4 12-4 16 0M108 96c6-4 12-4 16 0" opacity=".6"/>
      <circle cx="60" cy="70" r="2.5" fill="${G}"/>`,
    aquarius: `
      <circle cx="66" cy="54" r="13"/>
      <path d="M66 67c-4 30-2 55 6 80l-8 28M72 147l24 8 4 20"/>
      <path d="M68 84l26-14M68 96l30-8"/>
      <g transform="rotate(-28 108 80)">
        <path d="M92 60c-10 18-6 44 16 48 22 4 34-18 28-38l6-10-12-8-6 7c-12-5-24-5-32 1Z" fill="rgba(246,217,139,.18)"/>
        <path d="M96 78c10 4 26 4 36 0" opacity=".6"/>
      </g>
      <path d="M128 52c14 14-4 26 10 42s-4 30 10 46 0 26 8 36" />
      <path d="M140 50c12 14-2 24 12 40s-2 30 10 44" opacity=".6"/>
      <path d="M116 56c10 14-6 28 8 44s-4 32 6 48" opacity=".45"/>`,
    pisces: `
      <g transform="translate(46 64) rotate(25)"><path d="${fishPath}" fill="rgba(246,217,139,.15)"/><circle cx="10" cy="-2" r="2.5" fill="${G}"/><path d="M20-4c4 4 4 4 0 8M28-4c4 4 4 4 0 8" opacity=".6"/></g>
      <g transform="translate(154 136) rotate(205)"><path d="${fishPath}" fill="rgba(246,217,139,.15)"/><circle cx="10" cy="-2" r="2.5" fill="${G}"/><path d="M20-4c4 4 4 4 0 8M28-4c4 4 4 4 0 8" opacity=".6"/></g>
      <path d="M48 66c-20 60 70 20 52 40-18 20 74-20 52 30" stroke-dasharray="4 5"/>
      <circle cx="100" cy="106" r="5" fill="${G}"/>`
  };

  const ELEMENT = {
    Fogo: ['#ff8a3d', '#7a1d12', '🜂'],
    Terra: ['#7fbf6a', '#1f3b1c', '🜃'],
    Ar: ['#9fd0ff', '#22305e', '🜁'],
    Água: ['#5fc6e0', '#0d2b4a', '🜄']
  };

  const SIGNS = [
    ['aries', 'Áries', 'O Carneiro', '21/03 – 19/04', 'Fogo'],
    ['taurus', 'Touro', 'O Touro', '20/04 – 20/05', 'Terra'],
    ['gemini', 'Gêmeos', 'Os Gêmeos', '21/05 – 20/06', 'Ar'],
    ['cancer', 'Câncer', 'O Caranguejo', '21/06 – 22/07', 'Água'],
    ['leo', 'Leão', 'O Leão', '23/07 – 22/08', 'Fogo'],
    ['virgo', 'Virgem', 'A Donzela', '23/08 – 22/09', 'Terra'],
    ['libra', 'Libra', 'A Balança', '23/09 – 22/10', 'Ar'],
    ['scorpio', 'Escorpião', 'O Escorpião', '23/10 – 21/11', 'Água'],
    ['sagittarius', 'Sagitário', 'O Centauro Arqueiro', '22/11 – 21/12', 'Fogo'],
    ['capricorn', 'Capricórnio', 'A Cabra-Marinha', '22/12 – 19/01', 'Terra'],
    ['aquarius', 'Aquário', 'O Aguadeiro', '20/01 – 18/02', 'Ar'],
    ['pisces', 'Peixes', 'Os Peixes', '19/02 – 20/03', 'Água']
  ];

  // estrelas pseudo-aleatórias determinísticas numa caixa w x h
  function stars(seed, w = 200, h = 200, n = 14, scale = 1) {
    let s = '', x = seed * 9301 + 49297;
    for (let i = 0; i < n; i++) {
      x = (x * 9301 + 49297) % 233280; const px = (x / 233280) * w;
      x = (x * 9301 + 49297) % 233280; const py = (x / 233280) * h;
      const r = (i % 4 ? 0.9 : 1.7) * scale;
      s += `<circle cx="${px.toFixed(0)}" cy="${py.toFixed(0)}" r="${r}" fill="#fff" opacity="${i % 3 ? .45 : .95}"/>`;
      if (i % 9 === 0) s += `<path d="M${px - 6 * scale} ${py}h${12 * scale}M${px} ${py - 6 * scale}v${12 * scale}" stroke="#fff" stroke-width="${.8 * scale}" opacity=".7"/>`;
    }
    return s;
  }
  const glyphPath = (key, sw = 3, color = G) =>
    `<path d="${GLYPH[key]}" fill="none" stroke="${color}" stroke-width="${sw}" stroke-linecap="round" stroke-linejoin="round"/>`;

  // ornamento de canto (aplicado nos 4 cantos com transform)
  const CORNER = `<path d="M0 54V18Q0 0 18 0h36" fill="none" stroke="${G}" stroke-width="3"/>
    <path d="M10 46V22Q10 10 22 10h24" fill="none" stroke="${G}" stroke-width="1.2" opacity=".6"/>
    <path d="M18 18l7 0 0 7-7 0Z" fill="${G}" transform="rotate(45 21.5 21.5)"/>`;
  function corners(w, h, m) {
    return [[m, m, 0], [w - m, m, 90], [w - m, h - m, 180], [m, h - m, 270]]
      .map(([x, y, r]) => `<g transform="translate(${x} ${y}) rotate(${r})">${CORNER}</g>`).join('');
  }

  /** Carta completa (500x700) em SVG standalone: usada como TEXTURA do modelo 3D. */
  function frontSVG(id) {
    const [key, name, being, dates, el] = SIGNS[id];
    const [c1, c2] = ELEMENT[el];
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 500 700" width="500" height="700">
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="${c2}"/><stop offset=".55" stop-color="#0a0d26"/><stop offset="1" stop-color="#04050f"/></linearGradient>
    <radialGradient id="glow" cx="50%" cy="46%" r="42%"><stop offset="0" stop-color="${c1}" stop-opacity=".75"/><stop offset=".6" stop-color="${c1}" stop-opacity=".12"/><stop offset="1" stop-color="${c1}" stop-opacity="0"/></radialGradient>
    <linearGradient id="gold" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#fff1c4"/><stop offset=".45" stop-color="#f0c868"/><stop offset=".55" stop-color="#c8963a"/><stop offset="1" stop-color="#f6d98b"/></linearGradient>
    <filter id="lum" x="-20%" y="-20%" width="140%" height="140%"><feGaussianBlur stdDeviation="3.2" result="b"/><feMerge><feMergeNode in="b"/><feMergeNode in="SourceGraphic"/></feMerge></filter>
  </defs>
  <rect width="500" height="700" rx="34" fill="url(#bg)"/>
  <rect width="500" height="700" rx="34" fill="url(#glow)"/>
  ${stars(id + 11, 500, 700, 46, 1.6)}
  <rect x="16" y="16" width="468" height="668" rx="24" fill="none" stroke="url(#gold)" stroke-width="5"/>
  <rect x="30" y="30" width="440" height="640" rx="16" fill="none" stroke="${G}" stroke-width="1.2" opacity=".55"/>
  ${corners(500, 700, 40)}
  <circle cx="250" cy="320" r="178" fill="none" stroke="${G}" stroke-width="1.5" opacity=".35" stroke-dasharray="3 9"/>
  <circle cx="250" cy="320" r="160" fill="rgba(0,0,0,.25)" stroke="url(#gold)" stroke-width="2.5"/>
  <g transform="translate(90 160) scale(1.6)" fill="rgba(246,217,139,.10)" stroke="${G}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" filter="url(#lum)">${BEING[key]}</g>
  <circle cx="250" cy="100" r="46" fill="#0a0d26" stroke="url(#gold)" stroke-width="4"/>
  <circle cx="250" cy="100" r="38" fill="none" stroke="${G}" stroke-width="1" opacity=".6"/>
  <g transform="translate(226 76) scale(1.2)" filter="url(#lum)">${glyphPath(key, 3.2)}</g>
  <path d="M60 520h380l-22 32 22 32H60l22-32Z" fill="url(#gold)" stroke="#6b4a12" stroke-width="2"/>
  <path d="M82 528h336M82 576h336" stroke="#6b4a12" stroke-width="1" opacity=".5"/>
  <text x="250" y="567" text-anchor="middle" font-family="Palatino Linotype, Book Antiqua, Georgia, serif" font-size="38" font-weight="700" letter-spacing="6" fill="#2a1a04">${name.toUpperCase()}</text>
  <text x="250" y="620" text-anchor="middle" font-family="Palatino Linotype, Georgia, serif" font-size="25" font-style="italic" fill="${G}">${being}</text>
  <path d="M90 640h320" stroke="${G}" stroke-width="1" opacity=".45"/>
  <text x="96" y="664" font-family="Palatino Linotype, Georgia, serif" font-size="19" letter-spacing="2" fill="${G}" opacity=".85">${el.toUpperCase()}</text>
  <text x="404" y="664" text-anchor="end" font-family="Palatino Linotype, Georgia, serif" font-size="19" fill="${G}" opacity=".85">${dates}</text>
</svg>`;
  }

  function backSVG() {
    let ring = '';
    for (let i = 0; i < 12; i++) {
      const a = (i * 30 - 90) * Math.PI / 180;
      ring += `<line x1="${250 + Math.cos(a) * 118}" y1="${350 + Math.sin(a) * 118}" x2="${250 + Math.cos(a) * 176}" y2="${350 + Math.sin(a) * 176}"/>`;
      const a2 = (i * 30 + 15 - 90) * Math.PI / 180;
      ring += `<g transform="translate(${250 + Math.cos(a2) * 148 - 13} ${350 + Math.sin(a2) * 148 - 13}) scale(.65)">${glyphPath(SIGNS[i][0], 3.4)}</g>`;
    }
    let rays = '';
    for (let i = 0; i < 24; i++) {
      const a = i * 15 * Math.PI / 180, r1 = 60, r2 = i % 2 ? 92 : 108;
      rays += `<line x1="${250 + Math.cos(a) * r1}" y1="${350 + Math.sin(a) * r1}" x2="${250 + Math.cos(a) * r2}" y2="${350 + Math.sin(a) * r2}"/>`;
    }
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 500 700" width="500" height="700">
  <defs>
    <radialGradient id="bg" cx="50%" cy="50%" r="65%"><stop offset="0" stop-color="#2c3680"/><stop offset=".55" stop-color="#0d1236"/><stop offset="1" stop-color="#04061a"/></radialGradient>
    <linearGradient id="gold" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#fff1c4"/><stop offset=".45" stop-color="#f0c868"/><stop offset=".55" stop-color="#c8963a"/><stop offset="1" stop-color="#f6d98b"/></linearGradient>
    <pattern id="dots" width="28" height="28" patternUnits="userSpaceOnUse"><circle cx="14" cy="14" r="1.2" fill="${G}" opacity=".25"/></pattern>
  </defs>
  <rect width="500" height="700" rx="34" fill="url(#bg)"/>
  <rect width="500" height="700" rx="34" fill="url(#dots)"/>
  ${stars(5, 500, 700, 40, 1.5)}
  <rect x="16" y="16" width="468" height="668" rx="24" fill="none" stroke="url(#gold)" stroke-width="5"/>
  <rect x="30" y="30" width="440" height="640" rx="16" fill="none" stroke="${G}" stroke-width="1.2" opacity=".55"/>
  ${corners(500, 700, 40)}
  <g fill="none" stroke="${G}" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
    <circle cx="250" cy="350" r="190" stroke-dasharray="2 7" opacity=".6"/>
    <circle cx="250" cy="350" r="176" stroke="url(#gold)" stroke-width="3"/>
    <circle cx="250" cy="350" r="118"/>
    ${ring}
    <g opacity=".7">${rays}</g>
    <circle cx="250" cy="350" r="58" fill="rgba(246,217,139,.12)" stroke="url(#gold)" stroke-width="3"/>
    <path d="M264 322a32 32 0 1 0 0 56 26 26 0 1 1 0-56Z" fill="url(#gold)" stroke="none"/>
  </g>
  <text x="250" y="110" text-anchor="middle" font-family="Palatino Linotype, Georgia, serif" font-size="22" letter-spacing="10" fill="${G}">ZODIACVS</text>
  <text x="250" y="610" text-anchor="middle" font-family="Palatino Linotype, Georgia, serif" font-size="18" letter-spacing="8" fill="${G}" opacity=".8">MEMORIA</text>
</svg>`;
  }

  const url = svg => 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(svg);
  const frontCache = {};
  let backCache = null;

  window.DECKS = window.DECKS || {};
  window.DECKS.zodiac = {
    id: 'zodiac',
    title: 'Zodíaco',
    subtitle: 'O Observatório Celeste',
    size: SIGNS.length,
    // cartas modeladas e renderizadas no Blender (tools/cards3d); o SVG fica como reserva
    frontURL: id => 'img/cards/zodiac/' + String(id).padStart(2, '0') + '.webp',
    backURL: () => 'img/cards/zodiac/back.webp',
    svgFrontURL: id => frontCache[id] || (frontCache[id] = url(frontSVG(id))),
    svgBackURL: () => backCache || (backCache = url(backSVG())),
    front: id => `<img class="card-img" alt="${SIGNS[id][1]}" src="${window.DECKS.zodiac.frontURL(id)}" onerror="this.onerror=null;this.src=window.DECKS.zodiac.svgFrontURL(${id})">`,
    back: () => `<img class="card-img" alt="" src="${window.DECKS.zodiac.backURL()}" onerror="this.onerror=null;this.src=window.DECKS.zodiac.svgBackURL()">`,
    edge: '#d9a94a',
    glyphs: SIGNS.map(x => GLYPH[x[0]]),
    _src: { BEING, GLYPH, SIGNS, ELEMENT },
    pairOptions: [6, 8, 10, 12]
  };
})();
