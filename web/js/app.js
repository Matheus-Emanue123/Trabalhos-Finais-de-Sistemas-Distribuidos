/* =====================================================================
 * Cliente web do Jogo da Memória.
 *
 * Fluxo distribuído:
 *   clique na carta -> POST /api/action (gateway) -> RMI flipCard() no servidor
 *   servidor muda o estado -> callback RMI onState() no gateway -> SSE "state" -> aqui
 *
 * Este arquivo NÃO decide nada sobre o jogo: só desenha o estado oficial que
 * chega do servidor (as cartas ocultas nem sequer têm valor no cliente).
 * ===================================================================== */
(function () {
  const $ = s => document.querySelector(s);
  const COLORS = ['#ff5d73', '#3fc5ff', '#ffc93f'];

  let sid = sessionStorage.getItem('sid');
  let playerId = null, myName = '';
  let es = null;
  let state = null, lastVersion = -1, boardKey = '';
  let selectedTheme = 'zodiac';
  let soundOn = true;
  const backCache = {};

  // ------------------------------------------------------------- utilidades
  function show(id) {
    for (const s of document.querySelectorAll('.screen')) s.classList.toggle('hidden', s.id !== id);
  }
  function toast(msg, level = 'info') {
    const el = document.createElement('div');
    el.className = 'toast ' + level; el.textContent = msg;
    $('#toasts').appendChild(el);
    setTimeout(() => el.remove(), 3800);
  }
  const esc = s => String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  async function api(action, params = {}) {
    const body = new URLSearchParams({ sid, action, ...params });
    try {
      const r = await fetch('/api/action', { method: 'POST', body });
      const j = await r.json();
      if (r.status === 401) { resetSession(); return null; }
      if (!j.ok) toast(j.error, 'error');
      return j;
    } catch (e) {
      toast('Sem conexão com o gateway.', 'error');
      return null;
    }
  }

  // ------------------------------------------------------------- som (WebAudio)
  let actx = null;
  function beep(freqs, dur = .09, type = 'sine', vol = .08) {
    if (!soundOn) return;
    try {
      actx = actx || new (window.AudioContext || window.webkitAudioContext)();
      freqs.forEach((f, i) => {
        const o = actx.createOscillator(), g = actx.createGain();
        o.type = type; o.frequency.value = f;
        const t0 = actx.currentTime + i * dur;
        g.gain.setValueAtTime(vol, t0); g.gain.exponentialRampToValueAtTime(.0001, t0 + dur * 1.8);
        o.connect(g).connect(actx.destination); o.start(t0); o.stop(t0 + dur * 2);
      });
    } catch (e) { /* sem áudio */ }
  }
  const SFX = {
    flip: () => beep([520], .06, 'triangle', .06),
    match: () => beep([660, 880, 1320], .08, 'triangle'),
    miss: () => beep([300, 220], .12, 'sawtooth', .04),
    turn: () => beep([740, 990], .07),
    win: () => beep([523, 659, 784, 1046, 1318], .12, 'triangle', .09)
  };

  // ------------------------------------------------------------- login / sessão
  $('#login-form').addEventListener('submit', async e => {
    e.preventDefault();
    const name = $('#login-name').value.trim();
    if (!name) return;
    localStorage.setItem('name', name);
    const r = await fetch('/api/login', { method: 'POST', body: new URLSearchParams({ name }) }).catch(() => null);
    const j = r ? await r.json() : { ok: false, error: 'Gateway indisponível.' };
    if (!j.ok) { $('#login-info').textContent = j.error; toast(j.error, 'error'); return; }
    sid = j.sid; sessionStorage.setItem('sid', sid);
    connect();
  });

  function resetSession() {
    if (es) es.close();
    es = null; sid = null; state = null; boardKey = ''; lastVersion = -1;
    sessionStorage.removeItem('sid');
    Scenes.set('lobby');
    show('screen-login');
  }

  /** Canal SSE: recebe o que o servidor RMI empurra via callback. */
  function connect() {
    if (es) es.close();
    let greeted = false;
    es = new EventSource('/api/events?sid=' + encodeURIComponent(sid));
    es.addEventListener('hello', e => {
      greeted = true;
      const d = JSON.parse(e.data);
      playerId = d.playerId; myName = d.name;
      $('#me-name').textContent = myName;
      if (!state) { Scenes.set('lobby'); show('screen-lobby'); }
    });
    es.addEventListener('lobby', e => renderLobby(JSON.parse(e.data)));
    es.addEventListener('state', e => onState(JSON.parse(e.data)));
    es.addEventListener('notice', e => { const d = JSON.parse(e.data); toast(d.message, d.level); });
    es.onerror = () => {
      if (es.readyState === EventSource.CLOSED) {
        if (!greeted) resetSession(); // sessão expirou (gateway reiniciado)
        else { toast('Conexão perdida. Reconectando…', 'warn'); setTimeout(connect, 1500); }
      }
    };
  }

  fetch('/api/config').then(r => r.json()).then(c => {
    $('#login-info').textContent = `Servidor RMI: ${c.server} · gateway ${c.gateway}`;
    $('#server-info').textContent = `· RMI ${c.server}`;
  }).catch(() => {});
  $('#login-name').value = localStorage.getItem('name') || '';
  if (sid) connect(); else show('screen-login');

  // ------------------------------------------------------------- lobby
  function previews() {
    for (const id of ['zodiac', 'pokemon']) {
      const d = DECKS[id], box = $('#prev-' + id);
      const picks = id === 'zodiac' ? [0, 4, 7] : [0, 3, 9];
      box.innerHTML = picks.map(i => `<div class="card flipped"><div class="card-inner"><div class="card-face back">${d.back()}</div><div class="card-face front">${d.front(i)}</div></div></div>`).join('');
    }
  }
  function fillPairs() {
    const d = DECKS[selectedTheme], sel = $('#opt-pairs');
    sel.innerHTML = d.pairOptions.map(n => `<option value="${n}">${n} pares (${n * 2} cartas)</option>`).join('');
    sel.value = selectedTheme === 'zodiac' ? 12 : d.pairOptions[d.pairOptions.length - 1];
  }
  for (const b of document.querySelectorAll('.theme-opt')) {
    b.addEventListener('click', () => {
      document.querySelectorAll('.theme-opt').forEach(x => x.classList.remove('selected'));
      b.classList.add('selected');
      selectedTheme = b.dataset.theme;
      fillPairs();
    });
  }
  $('#btn-create').addEventListener('click', () =>
    api('create', { theme: selectedTheme, pairs: $('#opt-pairs').value, maxPlayers: $('#opt-players').value }));
  previews(); fillPairs();

  function renderLobby(rooms) {
    const list = $('#room-list');
    if (!rooms.length) { list.innerHTML = '<div class="empty">Nenhuma sala ainda.<br>Crie uma e chame os amigos!</div>'; return; }
    const label = { WAITING: 'aguardando', PLAYING: 'em jogo', FINISHED: 'encerrada' };
    list.innerHTML = rooms.map(r => {
      const full = r.players.length >= r.maxPlayers, canJoin = r.status !== 'PLAYING' && !full;
      return `<div class="room">
        <div class="ico">${r.theme === 'zodiac' ? '♌︎' : '🌿'}</div>
        <div class="info"><b>Sala ${esc(r.id)} · ${r.theme === 'zodiac' ? 'Zodíaco' : 'Pokémon'}</b>
          <span>${r.pairs} pares · ${r.players.map(esc).join(', ')} (${r.players.length}/${r.maxPlayers})</span></div>
        <span class="badge ${r.status}">${label[r.status]}</span>
        <button class="btn small ${canJoin ? 'primary' : ''}" data-join="${esc(r.id)}" ${canJoin ? '' : 'disabled'}>Entrar</button>
      </div>`;
    }).join('');
    list.querySelectorAll('[data-join]').forEach(b => b.addEventListener('click', () => api('join', { roomId: b.dataset.join })));
  }

  // ------------------------------------------------------------- estado da partida
  function onState(st) {
    const prev = state;
    state = st;
    if (!st) {
      boardKey = ''; lastVersion = -1;
      withBoard(b => b.clear());
      $('#result').classList.add('hidden');
      Scenes.set('lobby'); show('screen-lobby');
      return;
    }
    show('screen-game');
    Scenes.set(st.theme);
    const deck = DECKS[st.theme];
    $('#g-theme-title').textContent = deck.title;
    $('#g-room').textContent = st.roomId;
    $('#g-pairs').textContent = `${st.pairsFound}/${st.pairs}`;
    $('#g-moves').textContent = st.moves;

    renderPlayers(st);
    renderWaiting(st);

    if (st.values) {
      const key = `${st.roomId}:${st.rows}x${st.cols}`;
      if (key !== boardKey || (st.lastEvent === 'start' && st.version !== lastVersion)) buildBoard(st, key);
      updateBoard(st);
    } else {
      withBoard(b => b.clearCards()); boardKey = '';
    }

    if (st.version !== lastVersion) effects(st, prev);
    lastVersion = st.version;
    renderResult(st);
  }

  function myIndex(st) { return st.players.findIndex(p => p.id === playerId); }
  function isMyTurn(st) { return st.status === 'PLAYING' && st.players[st.currentPlayer] && st.players[st.currentPlayer].id === playerId; }

  function renderPlayers(st) {
    $('#players').innerHTML = st.players.map((p, i) => {
      const turn = st.status === 'PLAYING' && i === st.currentPlayer;
      return `<div class="player ${turn ? 'turn' : ''}" style="--pc:${COLORS[p.color]}">
        <div class="name">${esc(p.name)} ${p.id === playerId ? '<small>(você)</small>' : ''} ${p.id === st.hostId ? '<small title="anfitrião">★</small>' : ''}</div>
        <div class="score">${p.score}<small>${p.score === 1 ? 'par' : 'pares'} · ${p.misses} ${p.misses === 1 ? 'erro' : 'erros'}</small></div>
        <div class="pairs">${'<i></i>'.repeat(p.score)}</div>
      </div>`;
    }).join('');
  }

  function renderWaiting(st) {
    const w = $('#waiting');
    w.classList.toggle('hidden', st.status !== 'WAITING');
    if (st.status !== 'WAITING') return;
    $('#w-code').textContent = st.roomId;
    let html = st.players.map(p => `<li style="--pc:${COLORS[p.color]}">${esc(p.name)}${p.id === st.hostId ? ' ★' : ''}${p.id === playerId ? ' (você)' : ''}</li>`).join('');
    for (let i = st.players.length; i < st.maxPlayers; i++) html += '<li class="empty-slot">vaga livre…</li>';
    $('#w-players').innerHTML = html;
    const host = st.hostId === playerId;
    $('#btn-start').classList.toggle('hidden', !host);
    $('#btn-start').disabled = st.players.length < 2;
    $('#w-hint').textContent = host
      ? (st.players.length < 2 ? 'É preciso pelo menos 2 jogadores para iniciar.' : 'Tudo pronto! Inicie quando quiser.')
      : 'Aguardando o anfitrião iniciar a partida…';
  }

  function renderResult(st) {
    const box = $('#result');
    if (st.status !== 'FINISHED') { box.classList.add('hidden'); return; }
    if (!box.classList.contains('hidden')) return;
    setTimeout(() => {
      if (!state || state.status !== 'FINISHED') return;
      const s = state, me = myIndex(s);
      const iWon = me >= 0 && s.winners.includes(s.players[me].name);
      $('#r-title').textContent = s.winners.length > 1 ? `Empate: ${s.winners.join(' e ')}!` : iWon ? 'Você venceu!' : `${s.winners[0] || '—'} venceu!`;
      const sorted = [...s.players].sort((a, b) => b.score - a.score);
      $('#r-scores').innerHTML = sorted.map(p => `<li class="${s.winners.includes(p.name) ? 'win' : ''}" style="--pc:${COLORS[p.color]}"><span>${esc(p.name)}</span><b>${p.score} ${p.score === 1 ? 'par' : 'pares'}</b></li>`).join('');
      const host = s.hostId === playerId;
      $('#btn-restart').classList.toggle('hidden', !host);
      $('#r-hint').textContent = host ? '' : 'O anfitrião pode iniciar uma nova partida.';
      box.classList.remove('hidden');
      if (iWon) SFX.win();
    }, 1100);
  }

  // ------------------------------------------------------------- tabuleiro 3D (WebGL)
  // O tabuleiro é renderizado pelo módulo board3d.js (three.js). Ele carrega como
  // módulo ES, então pode ficar pronto depois do primeiro estado: enfileiramos.
  let board3d = null;
  const pending = [];
  function withBoard(fn) { if (board3d) fn(board3d); else pending.push(fn); }
  window.__board3dReady = B => {
    board3d = new B($('#gl'));
    board3d.onPick = (r, c) => onCardClick(r, c);
    pending.splice(0).forEach(fn => fn(board3d));
  };
  if (window.Board3D) window.__board3dReady(window.Board3D);

  function buildBoard(st, key) {
    boardKey = key;
    withBoard(b => b.build(st.theme, st.rows, st.cols));
  }

  function onCardClick(r, c) {
    if (!state || state.status !== 'PLAYING') return;
    if (!isMyTurn(state)) { toast('Aguarde a sua vez.', 'warn'); return; }
    if (state.values[r][c] >= 0) return;
    api('flip', { row: r, col: c });
  }

  function updateBoard(st) {
    withBoard(b => b.update(st, isMyTurn(st), COLORS));
  }

  // ------------------------------------------------------------- efeitos por evento
  let bannerTimer = null;
  function banner(text, mine) {
    const b = $('#turn-banner');
    b.textContent = text; b.classList.toggle('mine', !!mine); b.classList.add('show');
    clearTimeout(bannerTimer);
    bannerTimer = setTimeout(() => b.classList.remove('show'), 1900);
  }

  function effects(st, prev) {
    const cur = st.players[st.currentPlayer];
    const mine = isMyTurn(st);
    switch (st.lastEvent) {
      case 'start':
        banner(mine ? 'Você começa!' : `${cur.name} começa!`, mine); SFX.turn(); break;
      case 'flip': SFX.flip(); break;
      case 'match':
        SFX.match();
        banner(mine ? 'Par encontrado! Jogue de novo' : `${st.lastActor} encontrou um par!`, mine); break;
      case 'miss': SFX.flip(); setTimeout(SFX.miss, 250); break;
      case 'hide':
        if (cur) { banner(mine ? 'Sua vez!' : `Vez de ${cur.name}`, mine); if (mine) SFX.turn(); } break;
      case 'finish': SFX.match(); break;
      case 'leave':
        if (st.status === 'PLAYING' && cur) banner(mine ? 'Sua vez!' : `Vez de ${cur.name}`, mine); break;
    }
  }

  // ------------------------------------------------------------- botões
  $('#btn-start').addEventListener('click', () => api('start'));
  $('#btn-restart').addEventListener('click', () => { $('#result').classList.add('hidden'); api('restart'); });
  $('#btn-back').addEventListener('click', () => api('leave'));
  $('#btn-leave').addEventListener('click', () => api('leave'));
  $('#btn-sound').addEventListener('click', e => { soundOn = !soundOn; e.target.textContent = soundOn ? '🔊' : '🔇'; });
})();
