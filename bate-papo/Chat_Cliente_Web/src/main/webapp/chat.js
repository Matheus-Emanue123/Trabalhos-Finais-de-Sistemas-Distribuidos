/*
 * Cliente web do Bate-papo SD.
 * O navegador conversa por WebSocket com o GatewayChat (GlassFish), que mantém a conexão
 * TCP + JSON + AES-GCM com o middleware (failover A → B) e repassa os avisos de
 * publicidade recebidos por multicast. Todo texto de usuário entra no DOM via textContent.
 */
(() => {
    "use strict";
    const SALA = "*";
    const EMOJIS = ["😀", "😁", "😂", "🤣", "😊", "😍", "😘", "😎", "🤔", "😮", "😢", "😭", "😡", "👍", "👎", "👏",
        "🙏", "💪", "🎉", "🔥", "❤️", "💔", "👌", "✅"];
    const FIGURINHAS = ["coracao", "beijo", "dinheiro", "homem", "menina", "sinal-de-interrogacao"];
    // Perfil POR ABA (sessionStorage): duas abas do mesmo navegador são dois usuários independentes.
    const CHAVE_PERFIL = "bate-papo-sd.perfil";
    let perfil = null;
    try { perfil = JSON.parse(sessionStorage.getItem(CHAVE_PERFIL)); } catch (e) { perfil = null; }
    if (!perfil || !perfil.nick) { location.replace("index.jsp"); return; }
    const eu = {nick: perfil.nick, avatar: perfil.avatar, cor: perfil.cor};
    const ERROS_FATAIS = new Set(["senha-incorreta", "senha-curta", "nick-invalido", "muitas-tentativas"]);

    function voltarAoLogin(motivo) {
        sessionStorage.removeItem(CHAVE_PERFIL);
        location.replace("index.jsp" + (motivo ? "?erro=" + encodeURIComponent(motivo) : ""));
    }
    const $ = id => document.getElementById(id);

    const estado = {
        mensagens: new Map(),      // id → mensagem
        situacao: new Map(),       // id → pendente | enviada | entregue | lida | erro (regra do WhatsApp)
        lidasEnviadas: new Set(),  // recibos "lida" já mandados nesta aba
        usuarios: new Map(),       // nick → usuário
        naoLidas: new Map(),
        digitando: new Map(),      // conversa → Map(nick → expira)
        avisos: [],
        conversa: SALA,
        servidor: null,
        conectado: false,
        ultimoDigitando: 0,
    };
    let ws = null;
    let tentativa = 0;
    let pararDigitandoTimer = null;

    // ------------------------------------------------------------------ utilitários
    const figurinhaUrl = arquivo => "/figurinhas/" + encodeURIComponent(arquivo);
    const chave = m => m.criadoEm > 0 ? m.criadoEm : m.enviadoEm;
    const conversaDe = m => m.para === SALA || !m.para ? SALA : (m.de === eu.nick ? m.para : m.de);
    const hora = t => new Date(t).toLocaleTimeString("pt-BR", {hour: "2-digit", minute: "2-digit"});
    const mesmoDia = (a, b) => new Date(a).toDateString() === new Date(b).toDateString();

    function uuid() {
        if (crypto.randomUUID) return crypto.randomUUID();
        // Em http:// fora de localhost randomUUID não existe; getRandomValues existe.
        const b = crypto.getRandomValues(new Uint8Array(16));
        b[6] = (b[6] & 0x0f) | 0x40;
        b[8] = (b[8] & 0x3f) | 0x80;
        const h = [...b].map(x => x.toString(16).padStart(2, "0")).join("");
        return `${h.slice(0, 8)}-${h.slice(8, 12)}-${h.slice(12, 16)}-${h.slice(16, 20)}-${h.slice(20)}`;
    }

    function rotuloDia(t) {
        const d = new Date(t), hoje = new Date(), ontem = new Date(Date.now() - 864e5);
        if (d.toDateString() === hoje.toDateString()) return "HOJE";
        if (d.toDateString() === ontem.toDateString()) return "ONTEM";
        return d.toLocaleDateString("pt-BR");
    }

    function horaLista(t) {
        if (!t) return "";
        const d = new Date(t);
        if (d.toDateString() === new Date().toDateString()) return hora(t);
        if (d.toDateString() === new Date(Date.now() - 864e5).toDateString()) return "Ontem";
        return d.toLocaleDateString("pt-BR", {day: "2-digit", month: "2-digit"});
    }

    function vistoPorUltimo(t) {
        if (!t) return "offline";
        const d = new Date(t);
        const dia = d.toDateString() === new Date().toDateString() ? "hoje"
            : d.toDateString() === new Date(Date.now() - 864e5).toDateString() ? "ontem"
                : "em " + d.toLocaleDateString("pt-BR", {day: "2-digit", month: "2-digit"});
        return `visto por último ${dia} às ${hora(t)}`;
    }

    const rotuloCliente = c => ({web: "Web", python: "Python", desktop: "Desktop"})[c] || "?";

    function el(tag, classe, texto) {
        const e = document.createElement(tag);
        if (classe) e.className = classe;
        if (texto !== undefined) e.textContent = texto;
        return e;
    }

    function avatarEl(usuario, tamanho) {
        if (!usuario) return grupoEl();
        const img = el("img", "avatar");
        img.src = figurinhaUrl(usuario.avatar || "sinal-de-interrogacao.png");
        img.alt = "";
        if (tamanho) img.style.width = img.style.height = tamanho + "px";
        return img;
    }

    function grupoEl() {
        const d = el("div", "grupo");
        d.innerHTML = '<svg viewBox="0 0 24 24"><circle cx="8.5" cy="9" r="3"/><circle cx="15.5" cy="9" r="3"/>' +
            '<path d="M2.5 19c.6-3.2 3-5 6-5s5.4 1.8 6 5zM11 19c.5-2.6 2.2-4.4 4.5-4.9 2.9-.1 5.4 1.6 6 4.9z"/></svg>';
        return d;
    }

    function toast(texto) {
        const t = $("toast");
        t.textContent = texto;
        t.hidden = false;
        clearTimeout(toast.timer);
        toast.timer = setTimeout(() => t.hidden = true, 3500);
    }

    const converterEmoticons = t => t.replaceAll("</3", "💔").replaceAll("<3", "❤️").replaceAll("<ok>", "👌")
        .replaceAll(":-)", "😁").replaceAll(";-)", "😉").replaceAll("-_-", "😑").replaceAll("s2_s2", "😍");

    // ------------------------------------------------------------------ WebSocket
    function conectar() {
        const protocolo = location.protocol === "https:" ? "wss:" : "ws:";
        ws = new WebSocket(`${protocolo}//${location.host}${location.pathname.replace(/[^/]*$/, "")}ws`);
        ws.onopen = () => {
            tentativa = 0;
            // 1º quadro: credenciais desta aba (o canal é WSS quando a página vem por HTTPS).
            ws.send(JSON.stringify({op: "login", nick: perfil.nick, senha: perfil.senha, avatar: perfil.avatar, cor: perfil.cor}));
        };
        ws.onmessage = e => processar(JSON.parse(e.data));
        ws.onclose = e => {
            estado.conectado = false;
            if (e.code === 1008) { voltarAoLogin(e.reason || "Faça login novamente"); return; }
            // A conexão do gateway com o middleware morreu junto com o WebSocket: o que ainda não foi
            // replicado nos dois bancos precisa ser reenviado por esta aba ao reconectar (mesmo id = sem duplicar).
            for (const m of estado.mensagens.values()) if (m.de === eu.nick) m.enviadaGateway = false;
            atualizarStatus("erro", "● servidor web indisponível; reconectando…");
            mostrarBanner("Sem conexão com o servidor web. Tentando novamente…", false);
            setTimeout(conectar, Math.min(10000, 1000 * 2 ** tentativa++));
        };
    }

    function enviarWs(obj) {
        if (ws && ws.readyState === WebSocket.OPEN) {
            ws.send(JSON.stringify(obj));
            return true;
        }
        return false;
    }

    function processar(p) {
        switch (p.op) {
            case "estado": return mudouEstado(p);
            case "welcome":
                estado.servidor = p.servidor;
                if (p.voce && p.voce !== eu.nick) {   // grafia canônica cadastrada ("ana" → "Ana")
                    eu.nick = perfil.nick = p.voce;
                    sessionStorage.setItem(CHAVE_PERFIL, JSON.stringify(perfil));
                    $("meuNome").textContent = eu.nick;
                }
                atualizarUsuarios(p.usuarios);
                (p.historico || []).forEach(m => registrar(m, null, true));
                // ✓✓ cinza para o remetente: chegou a este aparelho (o middleware ignora repetidos).
                enviarRecibos((p.historico || []).filter(m => m.de !== eu.nick).map(m => m.id), "entregue");
                if (p.publicidade) mostrarPublicidade(p.publicidade);
                if (p.aviso) aviso("⚠ " + p.aviso);
                // Reenvia o que ficou pendente (o gateway web recria a conexão ao recarregar).
                for (const [id, s] of estado.situacao) {
                    const m = estado.mensagens.get(id);
                    if (m && m.de === eu.nick && (s === "pendente" || (ORDEM[s] > 0 && !m.replicada)) && !m.enviadaGateway) reenviar(m);
                }
                renderizarConversa();
                marcarLidas();
                break;
            case "message": {
                const m = p.msg;
                const nova = !estado.mensagens.has(m.id);
                registrar(m, null, false);
                const conversa = conversaDe(m);
                if (nova && m.de !== eu.nick) {
                    // Conversa aberta com a aba visível e em foco = lida (✓✓ azul); senão só entregue (✓✓ cinza).
                    if (conversa === estado.conversa && emFoco()) {
                        estado.lidasEnviadas.add(m.id);
                        enviarRecibos([m.id], "lida");
                    } else {
                        enviarRecibos([m.id], "entregue");
                    }
                }
                if (nova && m.de !== eu.nick && (conversa !== estado.conversa || document.hidden)) {
                    estado.naoLidas.set(conversa, (estado.naoLidas.get(conversa) || 0) + 1);
                    atualizarTitulo();
                    renderizarLista();
                }
                const dig = estado.digitando.get(conversa);
                if (dig && dig.delete(m.de)) atualizarCabecalho();
                break;
            }
            case "ack": {
                const m = estado.mensagens.get(p.id);
                if (p.ok) {
                    if (m) { m.criadoEm = p.criadoEm || m.criadoEm; m.servidor = p.servidor || m.servidor; m.replicada = m.replicada || !!p.replicado; }
                    definirSituacao(p.id, "enviada");
                } else {
                    definirSituacao(p.id, "erro");
                    aviso("⚠ " + (p.erro || "Mensagem recusada") + " — clique no ! para reenviar");
                }
                break;
            }
            case "replicated": { const m = estado.mensagens.get(p.id); if (m) m.replicada = true; break; }
            case "receipt": if (ORDEM[p.estado] > 0) definirSituacao(p.id, p.estado); break;
            case "presence": atualizarUsuarios(p.usuarios); atualizarCabecalho(); break;
            case "typing": {
                const conversa = p.para === SALA ? SALA : p.de;
                if (!estado.digitando.has(conversa)) estado.digitando.set(conversa, new Map());
                if (p.ativo) estado.digitando.get(conversa).set(p.de, Date.now() + 6000);
                else estado.digitando.get(conversa).delete(p.de);
                renderizarLista();
                atualizarCabecalho();
                break;
            }
            case "ad": mostrarPublicidade(p); break;
            case "error":
                if (ERROS_FATAIS.has(p.codigo)) { voltarAoLogin(p.texto); return; }
                aviso("⚠ Middleware: " + (p.texto || "erro"));
                break;
            default: break;
        }
    }

    function mudouEstado(p) {
        if (p.estado === "CONECTADO") {
            estado.conectado = true;
            estado.servidor = p.servidor;
            const reserva = p.servidor !== "A";
            aviso((reserva ? `🔁 Failover: conectado ao middleware ${p.servidor} (reserva)` : `🔒 Conectado ao middleware ${p.servidor} (principal)`) + " · " + p.endereco);
            mostrarBanner(reserva ? `Conectado ao middleware reserva ${p.servidor} (${p.endereco}). As conversas continuam normalmente.` : null, true);
            atualizarStatus("ok", `● online · middleware ${p.servidor} (${reserva ? "reserva" : "principal"})`);
        } else if (p.estado === "DESCONECTADO") {
            estado.conectado = false;
            aviso("⚠ " + p.detalhe + " — reconectando automaticamente…");
            mostrarBanner("Sem conexão com o middleware. Procurando o principal e o reserva…", false);
            atualizarStatus("", "● reconectando…");
        } else if (p.estado === "CONECTANDO" && !estado.conectado) {
            atualizarStatus("", "● conectando a " + p.endereco + "…");
        }
    }

    // ------------------------------------------------------------------ modelo
    function registrar(m, situacao, emLote) {
        const existente = estado.mensagens.get(m.id);
        if (existente) {
            if (m.criadoEm) existente.criadoEm = m.criadoEm;
            if (m.servidor) existente.servidor = m.servidor;
            const s = estado.situacao.get(m.id);
            if (s === "pendente" || s === "erro") definirSituacao(m.id, "enviada");
            if (ORDEM[m.estado] > 0) definirSituacao(m.id, m.estado);
            return;
        }
        // Veio do servidor (histórico ou difusão): já está gravada e é reenviada pelo próprio middleware.
        if (!situacao) m.replicada = true;
        estado.mensagens.set(m.id, m);
        estado.situacao.set(m.id, situacao || (ORDEM[m.estado] > 0 ? m.estado : "enviada"));
        if (!estado.usuarios.has(m.de)) estado.usuarios.set(m.de, {nick: m.de, avatar: "sinal-de-interrogacao.png", cor: "#1f7aec"});
        if (emLote) return;
        if (conversaDe(m) === estado.conversa) {
            const lista = mensagensDe(estado.conversa);
            if (lista[lista.length - 1] === m) {
                const caixa = $("mensagens");
                const noFim = caixa.scrollTop + caixa.clientHeight >= caixa.scrollHeight - 80;
                const ultimoEl = caixa.lastElementChild;
                const depoisDeAviso = ultimoEl && ultimoEl.classList.contains("chip");
                const anterior = lista.length > 1 && !depoisDeAviso ? lista[lista.length - 2] : null;
                const previa = lista.length > 1 ? lista[lista.length - 2] : null;
                if (!previa || !mesmoDia(chave(previa), chave(m))) caixa.append(el("div", "chip", rotuloDia(chave(m))));
                caixa.append(linhaMensagem(m, anterior));
                if (noFim || m.de === eu.nick) rolarFim();
            } else {
                renderizarConversa();
            }
        }
        renderizarLista();
    }

    // Ordem dos estados confirmados: o recibo pode chegar antes do ack, e ✓ → ✓✓ → ✓✓ azul nunca regride.
    const ORDEM = {pendente: 0, erro: 0, enviada: 1, entregue: 2, lida: 3};

    function definirSituacao(id, s) {
        if (!estado.mensagens.has(id)) return;
        const atual = ORDEM[estado.situacao.get(id)] || 0;
        if (atual > 0 && (ORDEM[s] || 0) < atual) return;
        estado.situacao.set(id, s);
        const meta = document.querySelector(`[data-id="${CSS.escape(id)}"] .meta`);
        if (meta) meta.replaceWith(metaEl(estado.mensagens.get(id)));
    }

    const mensagensDe = c => [...estado.mensagens.values()].filter(m => conversaDe(m) === c).sort((a, b) => chave(a) - chave(b));

    function atualizarUsuarios(lista) {
        if (!lista) return;
        for (const u of estado.usuarios.values()) u.online = false;
        for (const u of lista) estado.usuarios.set(u.nick, u);
        renderizarLista();
    }

    function aviso(texto) {
        estado.avisos.push({quando: Date.now(), texto});
        const caixa = $("mensagens");
        const noFim = caixa.scrollTop + caixa.clientHeight >= caixa.scrollHeight - 80;
        caixa.append(el("div", "chip aviso", texto));
        if (noFim) rolarFim();
    }

    // ------------------------------------------------------------------ envio
    function enviarTexto() {
        const campo = $("texto");
        const texto = converterEmoticons(campo.value.trim());
        if (!texto) return;
        enviar({texto, estilo: $("estilo").value, figurinha: null});
        campo.value = "";
        ajustarAltura();
        $("estilo").value = "fala";
        digitar(false);
    }

    function enviar({texto, estilo, figurinha}) {
        const m = {id: uuid(), de: eu.nick, para: estado.conversa, texto: texto || "", estilo, figurinha,
            tipo: figurinha && !texto ? "figurinha" : "texto", cliente: "web", enviadoEm: Date.now(), criadoEm: 0};
        registrar(m, "pendente", false);
        reenviar(m);
        rolarFim();
    }

    // ------------------------------------------------------------------ recibos
    const emFoco = () => document.visibilityState === "visible" && document.hasFocus();

    function enviarRecibos(ids, situacao) {
        if (!ids.length) return true;
        const ok = enviarWs({op: "receipt", ids, estado: situacao});
        if (!ok && situacao === "lida") ids.forEach(id => estado.lidasEnviadas.delete(id)); // tenta de novo ao reconectar
        return ok;
    }

    /** Conversa aberta + aba em foco: as mensagens dos outros nela ficam lidas (✓✓ azul para eles). */
    function marcarLidas() {
        if (!emFoco()) return;
        const ids = mensagensDe(estado.conversa)
            .filter(m => m.de !== eu.nick && !estado.lidasEnviadas.has(m.id)).map(m => m.id);
        ids.forEach(id => estado.lidasEnviadas.add(id));
        enviarRecibos(ids, "lida");
    }

    function reenviar(m) {
        if (enviarWs({op: "send", id: m.id, para: m.para, texto: m.texto, estilo: m.estilo, figurinha: m.figurinha})) {
            m.enviadaGateway = true; // o gateway (ConexaoChat) cuida do reenvio após failover
        }
    }

    function digitar(ativo) {
        const agora = Date.now();
        if (ativo && agora - estado.ultimoDigitando < 2500) return;
        estado.ultimoDigitando = ativo ? agora : 0;
        enviarWs({op: "typing", para: estado.conversa, ativo});
    }

    // ------------------------------------------------------------------ renderização
    function linhaMensagem(m, anterior) {
        const minha = m.de === eu.nick;
        const continuacao = anterior && anterior.de === m.de && chave(m) - chave(anterior) < 300000;
        const linha = el("div", "linha-msg" + (minha ? " minha" : "") + (continuacao ? "" : " inicio"));
        linha.dataset.id = m.id;
        const soFigurinha = m.figurinha && !m.texto;
        const balao = el("div", "balao" + (soFigurinha ? " so-figurinha" : ""));
        balao.title = `Enviada pelo cliente ${rotuloCliente(m.cliente)}` + (m.servidor ? ` · middleware ${m.servidor}` : "") + `\nid ${m.id}`;
        if (estado.conversa === SALA && !minha && !continuacao) {
            const autor = el("div", "autor", m.de);
            autor.style.color = (estado.usuarios.get(m.de) || {}).cor || "#008069";
            balao.append(autor);
        }
        if (m.figurinha) {
            const img = el("img", "figurinha");
            img.src = figurinhaUrl(m.figurinha + ".png");
            img.alt = "Figurinha " + m.figurinha;
            balao.append(img);
        }
        if (m.texto) {
            const estilo = m.estilo === "grita" || m.estilo === "xinga" ? " " + m.estilo : "";
            const prefixo = m.estilo === "grita" ? "📢 " : m.estilo === "xinga" ? "🤬 " : "";
            balao.append(el("div", "texto" + estilo, prefixo + m.texto + (m.estilo === "xinga" ? "!!!!!" : "")));
        }
        balao.append(metaEl(m));
        linha.append(balao);
        return linha;
    }

    function metaEl(m) {
        const minha = m.de === eu.nick;
        const meta = el("span", "meta");
        meta.append((minha ? "" : rotuloCliente(m.cliente).toLowerCase() + " · ") + hora(chave(m)));
        if (minha) {
            const s = estado.situacao.get(m.id);
            if (s === "erro") {
                const b = el("span", "erro-envio", "!");
                b.title = "Não gravada — clique para reenviar";
                b.onclick = () => { definirSituacao(m.id, "pendente"); reenviar(m); };
                meta.append(b);
            } else {
                // 🕓 pendente · ✓ enviada · ✓✓ cinza entregue · ✓✓ azul lida (na sala geral: por todos)
                meta.insertAdjacentHTML("beforeend", s === "pendente"
                    ? '<svg viewBox="0 0 16 11"><circle cx="8" cy="5.5" r="4.6" class="tick"/><path d="M8 3v2.7l1.8 1.2" class="tick"/></svg>'
                    : s === "enviada" ? '<svg viewBox="0 0 16 11"><path d="M2.5 6 5.5 9 12 2" class="tick"/></svg>'
                        : `<svg viewBox="0 0 16 11"><path d="M1 6 4 9 10.5 2M6 8.2 7 9l6.5-7" class="tick${s === "lida" ? " lida" : ""}"/></svg>`);
                const grupo = m.para === SALA;
                meta.title = s === "pendente" ? "Aguardando confirmação do middleware"
                    : s === "enviada" ? "Enviada (gravada no middleware " + (m.servidor || "") + ")"
                        : s === "entregue" ? (grupo ? "Entregue a todos os participantes" : "Entregue")
                            : (grupo ? "Lida por todos os participantes" : "Lida");
            }
        }
        return meta;
    }

    function renderizarConversa() {
        const caixa = $("mensagens");
        caixa.replaceChildren();
        const lista = mensagensDe(estado.conversa);
        let a = 0, anterior = null, diaAnterior = null;
        for (const m of lista) {
            while (a < estado.avisos.length && estado.avisos[a].quando <= chave(m)) {
                caixa.append(el("div", "chip aviso", estado.avisos[a++].texto));
                anterior = null;
            }
            if (!diaAnterior || !mesmoDia(diaAnterior, chave(m))) {
                caixa.append(el("div", "chip", rotuloDia(chave(m))));
                diaAnterior = chave(m);
                anterior = null;
            }
            caixa.append(linhaMensagem(m, anterior));
            anterior = m;
        }
        while (a < estado.avisos.length) caixa.append(el("div", "chip aviso", estado.avisos[a++].texto));
        rolarFim();
        atualizarCabecalho();
    }

    function rolarFim() {
        requestAnimationFrame(() => { const c = $("mensagens"); c.scrollTop = c.scrollHeight; });
    }

    function renderizarLista() {
        const filtro = $("busca").value.trim().toLowerCase();
        const ultimas = new Map();
        for (const m of estado.mensagens.values()) {
            const c = conversaDe(m);
            if (!ultimas.has(c) || chave(m) >= chave(ultimas.get(c))) ultimas.set(c, m);
        }
        const online = [...estado.usuarios.values()].filter(u => u.online).length;
        const itens = [{id: SALA, titulo: "Sala geral", usuario: null}];
        const privadas = [...estado.usuarios.values()].filter(u => u.nick !== eu.nick)
            .map(u => ({id: u.nick, titulo: u.nick, usuario: u}))
            .sort((x, y) => (chave(ultimas.get(y.id) || {criadoEm: 0, enviadoEm: 0}) - chave(ultimas.get(x.id) || {criadoEm: 0, enviadoEm: 0}))
                || (y.usuario.online - x.usuario.online) || x.titulo.localeCompare(y.titulo));
        itens.push(...privadas);
        const ul = $("conversas");
        ul.replaceChildren();
        for (const item of itens) {
            if (filtro && !item.titulo.toLowerCase().includes(filtro)) continue;
            const ultima = ultimas.get(item.id);
            const li = el("li", item.id === estado.conversa ? "ativa" : "");
            li.setAttribute("role", "option");
            li.setAttribute("aria-selected", item.id === estado.conversa);
            const foto = el("div", "foto" + (item.usuario && item.usuario.online ? " online" : ""));
            foto.append(item.usuario ? avatarEl(item.usuario) : grupoEl());
            const corpoItem = el("div", "corpo");
            const l1 = el("div", "linha");
            l1.append(el("span", "nome", item.titulo));
            const naoLidas = estado.naoLidas.get(item.id) || 0;
            l1.append(el("span", "hora" + (naoLidas ? " nova" : ""), ultima ? horaLista(chave(ultima)) : ""));
            const l2 = el("div", "linha");
            const dig = estado.digitando.get(item.id);
            let previa;
            if (dig && dig.size) {
                previa = el("span", "previa digitando", item.id === SALA ? [...dig.keys()].join(", ") + " digitando…" : "digitando…");
            } else if (ultima) {
                const autor = ultima.de === eu.nick ? "Você: " : item.id === SALA ? ultima.de + ": " : "";
                previa = el("span", "previa", autor + (ultima.texto ? ultima.texto.replace(/\n/g, " ") : "🖼 Figurinha"));
            } else {
                previa = el("span", "previa", item.id === SALA ? `${online} participante(s) online`
                    : item.usuario.online ? "online" : vistoPorUltimo(item.usuario.vistoEm));
            }
            l2.append(previa);
            if (naoLidas) l2.append(el("span", "badge", naoLidas > 99 ? "99+" : String(naoLidas)));
            corpoItem.append(l1, l2);
            li.append(foto, corpoItem);
            li.onclick = () => abrirConversa(item.id);
            ul.append(li);
        }
    }

    function atualizarCabecalho() {
        const dig = estado.digitando.get(estado.conversa);
        const digitandoAgora = dig && dig.size;
        const sub = $("subtituloConversa");
        const avatar = $("avatarConversa");
        avatar.replaceChildren();
        if (estado.conversa === SALA) {
            $("tituloConversa").textContent = "Sala geral";
            avatar.append(grupoEl());
            const online = [...estado.usuarios.values()].filter(u => u.online)
                .map(u => u.nick === eu.nick ? "você" : `${u.nick} (${rotuloCliente(u.cliente)})`);
            sub.textContent = digitandoAgora ? [...dig.keys()].join(", ") + " digitando…" : (online.length ? online.join(", ") : "ninguém online");
        } else {
            const u = estado.usuarios.get(estado.conversa);
            $("tituloConversa").textContent = estado.conversa;
            avatar.append(avatarEl(u));
            sub.textContent = digitandoAgora ? "digitando…" : u && u.online ? "online · cliente " + rotuloCliente(u.cliente) : vistoPorUltimo(u && u.vistoEm);
        }
        sub.classList.toggle("digitando", !!digitandoAgora);
    }

    function abrirConversa(id) {
        if (estado.conversa !== id && $("texto").value) digitar(false);
        estado.conversa = id;
        estado.naoLidas.delete(id);
        atualizarTitulo();
        renderizarConversa();
        marcarLidas();
        renderizarLista();
        $("app").classList.add("abrindo");
        $("texto").focus();
    }

    function atualizarStatus(classe, texto) {
        const s = $("status");
        s.className = "status " + classe;
        s.textContent = texto;
    }

    function mostrarBanner(texto, reserva) {
        const b = $("bannerConexao");
        b.hidden = !texto;
        if (texto) { b.textContent = texto; b.classList.toggle("reserva", reserva); }
    }

    function atualizarTitulo() {
        const total = [...estado.naoLidas.values()].reduce((a, b) => a + b, 0);
        document.title = (total ? `(${total}) ` : "") + "Bate-papo SD — " + eu.nick;
    }

    let seqPublicidade = "";
    function mostrarPublicidade(aviso) {
        if (!aviso.arquivo || !/^[A-Za-z0-9_.-]+$/.test(aviso.arquivo) || aviso.seq + "|" + aviso.emitidoEm === seqPublicidade) return;
        seqPublicidade = aviso.seq + "|" + aviso.emitidoEm;
        const img = $("imgPub");
        const nova = new Image();
        nova.onload = () => {
            img.src = nova.src;
            img.hidden = false;
            img.style.animation = "none";
            void img.offsetWidth;
            img.style.animation = "";
            $("legendaPub").textContent = `Patrocinado · #${aviso.seq} · multicast do middleware ${aviso.emissor} via gateway WebSocket`;
        };
        nova.onerror = () => { $("legendaPub").textContent = `Anúncio #${aviso.seq} (${aviso.arquivo}) indisponível no servidor web`; };
        nova.src = "/publicidade/" + encodeURIComponent(aviso.arquivo);
    }

    // ------------------------------------------------------------------ eventos
    function ajustarAltura() {
        const t = $("texto");
        t.style.height = "auto";
        t.style.height = Math.min(t.scrollHeight, 130) + "px";
    }

    function montar() {
        $("meuAvatar").src = figurinhaUrl(eu.avatar);
        $("meuNome").textContent = eu.nick;
        $("meuNome").style.color = eu.cor;
        estado.usuarios.set(eu.nick, {nick: eu.nick, avatar: eu.avatar, cor: eu.cor, online: true, cliente: "web"});

        const gradeEmojis = $("gradeEmojis");
        for (const e of EMOJIS) {
            const b = el("button", "", e);
            b.type = "button";
            b.onclick = () => { const t = $("texto"); t.setRangeText(e, t.selectionStart, t.selectionEnd, "end"); t.focus(); };
            gradeEmojis.append(b);
        }
        const gradeFig = $("gradeFigurinhas");
        for (const f of FIGURINHAS) {
            const b = el("button");
            b.type = "button";
            b.title = "Enviar figurinha " + f;
            const img = el("img");
            img.src = figurinhaUrl(f + ".png");
            img.alt = f;
            b.append(img);
            b.onclick = () => { $("seletor").hidden = true; enviar({texto: "", estilo: $("estilo").value, figurinha: f}); };
            gradeFig.append(b);
        }
        document.querySelectorAll(".seletor nav button").forEach(b => b.onclick = () => {
            document.querySelectorAll(".seletor nav button").forEach(x => x.classList.toggle("ativa", x === b));
            $("gradeEmojis").hidden = b.dataset.aba !== "emojis";
            $("gradeFigurinhas").hidden = b.dataset.aba !== "figurinhas";
        });
        $("btnEmoji").onclick = e => { e.stopPropagation(); $("seletor").hidden = !$("seletor").hidden; };
        $("btnEnviar").onclick = enviarTexto;
        $("texto").addEventListener("keydown", e => {
            if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); enviarTexto(); }
        });
        $("texto").addEventListener("input", () => {
            ajustarAltura();
            if ($("texto").value) {
                digitar(true);
                clearTimeout(pararDigitandoTimer);
                pararDigitandoTimer = setTimeout(() => digitar(false), 3500);
            }
        });
        $("busca").addEventListener("input", renderizarLista);
        $("btnVoltar").onclick = () => $("app").classList.remove("abrindo");
        $("btnErro").onclick = demonstrarErro;
        $("btnMenu").onclick = e => { e.stopPropagation(); $("menu").hidden = !$("menu").hidden; };
        $("menu").onclick = e => {
            const acao = e.target.dataset.acao;
            $("menu").hidden = true;
            if (acao === "sair") voltarAoLogin();
            if (acao === "erro") demonstrarErro();
            if (acao === "info") toast(`Middleware ${estado.servidor || "—"} · JSON + AES-256-GCM entre GlassFish e middleware · `
                + (location.protocol === "https:" ? "WSS/TLS" : "WebSocket") + " até o navegador");
        };
        document.addEventListener("click", e => {
            if (!$("seletor").contains(e.target)) $("seletor").hidden = true;
            if (!$("menu").contains(e.target)) $("menu").hidden = true;
        });
        document.addEventListener("visibilitychange", () => {
            if (!document.hidden) { estado.naoLidas.delete(estado.conversa); atualizarTitulo(); renderizarLista(); marcarLidas(); }
        });
        window.addEventListener("focus", marcarLidas);
        setInterval(() => {
            const agora = Date.now();
            let mudou = false;
            for (const m of estado.digitando.values()) for (const [n, t] of m) if (t < agora) { m.delete(n); mudou = true; }
            if (mudou) { renderizarLista(); atualizarCabecalho(); }
        }, 1000);
    }

    function demonstrarErro() {
        enviarWs({op: "demo-error"});
        aviso("⚠ Erro de demonstração enviado ao coletor de logs (client_web_errors.log)");
    }

    montar();
    renderizarLista();
    renderizarConversa();
    conectar();
})();
