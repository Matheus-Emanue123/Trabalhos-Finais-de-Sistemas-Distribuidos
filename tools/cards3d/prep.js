/* Prepara os dados para o Blender: para cada carta gera um SVG do desenho
 * (com ids em cada forma) + spec.json com cores, traços e textos.
 * Uso: node prep.js   (gera tools/cards3d/out/) */
const fs = require('fs'), path = require('path');
const WEB = path.join(__dirname, '..', '..', 'web', 'js');
global.window = {};
require(path.join(WEB, 'deck-zodiac.js'));
const OUT = path.join(__dirname, 'out'), SVG = path.join(OUT, 'svg');
fs.mkdirSync(SVG, { recursive: true });

const attr = (s, k) => { const m = s.match(new RegExp('(?:^|\s)' + k + '="([^"]*)"')); return m ? m[1] : undefined; };

/** Percorre a marcação, dá id a cada forma e calcula fill/stroke efetivos (herança de <g>). */
function annotate(markup, prefix) {
  const shapes = {};
  let n = 0;
  const stack = [{ fill: '#000', stroke: 'none', sw: 1, op: 1 }];
  const out = markup.replace(/<(\/?)(\w+)([^>]*?)(\/?)>/g, (all, close, tag, attrs, self) => {
    if (close) { if (tag === 'g') stack.pop(); return all; }
    const top = stack[stack.length - 1];
    const eff = {
      fill: attr(attrs, 'fill') ?? top.fill,
      stroke: attr(attrs, 'stroke') ?? top.stroke,
      sw: parseFloat(attr(attrs, 'stroke-width') ?? top.sw),
      op: (parseFloat(attr(attrs, 'opacity') ?? 1)) * top.op
    };
    if (tag === 'g') { if (!self) stack.push(eff); return all; }
    if (!/^(path|circle|ellipse|rect|polygon|line|polyline)$/.test(tag)) return all;
    const id = `${prefix}${String(n).padStart(3, '0')}`;
    shapes[id] = { order: n++, tag, ...eff };
    // o importador só preenche formas com fill; garante fill sólido sem alpha
    let a = attrs.replace(/\sid="[^"]*"/, '');
    return `<${tag} id="${id}"${a}${self}>`;
  });
  return { out, shapes };
}

const wrapSVG = (inner, vb = '0 0 200 200') =>
  `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${vb}" width="${vb.split(' ')[2]}" height="${vb.split(' ')[3]}">${inner}</svg>`;
// rgba(...) não é entendido pelo importador: troca por hex + marca a opacidade
const fixRGBA = s => s.replace(/rgba\((\d+),\s*(\d+),\s*(\d+),\s*([\d.]+)\)/g, (m, r, g, b) =>
  '#' + [r, g, b].map(x => (+x).toString(16).padStart(2, '0')).join(''));

const spec = { zodiac: [] };

// ---------- Zodíaco
const Z = window.DECKS.zodiac._src;
Z.SIGNS.forEach(([key, name, being, dates, el], i) => {
  const g = `<g fill="rgba(246,217,139,.08)" stroke="#f6d98b" stroke-width="3">${Z.BEING[key]}</g>`;
  const { out, shapes } = annotate(g, 'z');
  fs.writeFileSync(path.join(SVG, `zodiac_${i}.svg`), wrapSVG(fixRGBA(out)));
  const gl = annotate(`<path d="${Z.GLYPH[key]}" fill="none" stroke="#f6d98b" stroke-width="3"/>`, 'g');
  fs.writeFileSync(path.join(SVG, `glyph_${i}.svg`), wrapSVG(gl.out, '0 0 40 40'));
  spec.zodiac.push({ id: i, key, name, being, dates, element: el, colors: Z.ELEMENT[el].slice(0, 2), shapes });
});

fs.writeFileSync(path.join(OUT, 'spec.json'), JSON.stringify(spec, null, 1));
console.log('ok', spec.zodiac.length);
