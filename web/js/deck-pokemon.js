/* Deck Pokémon (tema "pokemon" — A Arena da Floresta).
 * Cartas montadas por tools/cards3d/compose_pokemon.py: moldura modelada no Blender + imagens fornecidas pelo usuário.
 * Usa sempre os 20 Pokémon (20 pares = 40 cartas, tabuleiro 8x5). */
(function () {
  const POKE = ['Gengar', 'Pikachu', 'Gardevoir', 'Greninja', 'Lucario', 'Eevee', 'Mew', 'Bulbasaur', 'Charmander', 'Squirtle',
    'Dragonite', 'Snorlax', 'Charizard', 'Blastoise', 'Venusaur', 'Lapras', 'Butterfree', 'Cubone', 'Alakazam', 'Ditto'];

  // reserva caso a imagem não carregue: carta simples com o nome
  const svg = inner => 'data:image/svg+xml;charset=utf-8,' + encodeURIComponent(
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 500 700"><rect width="500" height="700" rx="34" fill="#efe0b0"/>` +
    `<rect x="16" y="16" width="468" height="668" rx="22" fill="#2f7a55"/>${inner}</svg>`);
  const label = t => `<text x="250" y="370" font-family="Trebuchet MS" font-weight="bold" font-size="56" fill="#f4e7c0" text-anchor="middle">${t}</text>`;

  window.DECKS = window.DECKS || {};
  const d = window.DECKS.pokemon = {
    id: 'pokemon',
    title: 'Pokémon',
    subtitle: 'A Arena da Floresta',
    size: POKE.length,
    frontURL: id => 'img/cards/pokemon/' + String(id).padStart(2, '0') + '.webp',
    backURL: () => 'img/cards/pokemon/back.webp',
    svgFrontURL: id => svg(label(POKE[id])),
    svgBackURL: () => svg(label('?')),
    front: id => `<img class="card-img" alt="${POKE[id]}" src="${d.frontURL(id)}" onerror="this.onerror=null;this.src=DECKS.pokemon.svgFrontURL(${id})">`,
    back: () => `<img class="card-img" alt="" src="${d.backURL()}" onerror="this.onerror=null;this.src=DECKS.pokemon.svgBackURL()">`,
    edge: '#efe0b0',
    pairOptions: [20]
  };
})();
