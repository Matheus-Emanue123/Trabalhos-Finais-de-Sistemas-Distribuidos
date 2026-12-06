<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%-- Página estática: o perfil (nick, senha, avatar, cor) fica no sessionStorage DA ABA e é
     enviado pelo WebSocket no primeiro quadro. Assim cada aba é um usuário independente. --%>
<!DOCTYPE html>
<html lang="pt-BR">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Bate-papo SD</title>
    <link rel="stylesheet" href="chat.css">
</head>
<body class="tela-chat">
<div class="app" id="app">
    <aside class="lateral">
        <header class="topo-lateral">
            <img class="avatar" id="meuAvatar" alt="">
            <div class="identidade">
                <strong id="meuNome"></strong>
                <span id="status" class="status">● conectando…</span>
            </div>
            <div class="menu-wrap">
                <button class="icone" id="btnMenu" title="Menu" aria-haspopup="true">
                    <svg viewBox="0 0 24 24"><circle cx="12" cy="5" r="2"/><circle cx="12" cy="12" r="2"/><circle cx="12" cy="19" r="2"/></svg>
                </button>
                <div class="menu" id="menu" hidden>
                    <button data-acao="info">Detalhes da conexão</button>
                    <button data-acao="erro">Demonstrar erro (telemetria)</button>
                    <button data-acao="sair">Sair</button>
                </div>
            </div>
        </header>
        <div class="busca"><input id="busca" placeholder="Pesquisar ou começar uma nova conversa" aria-label="Pesquisar"></div>
        <ul class="conversas" id="conversas" role="listbox" aria-label="Conversas"></ul>
        <section class="publicidade" aria-label="Publicidade">
            <small id="legendaPub">Aguardando anúncio por multicast…</small>
            <div class="banner"><img id="imgPub" alt="Publicidade" hidden></div>
        </section>
    </aside>

    <main class="conversa">
        <header class="topo-conversa">
            <button class="icone voltar" id="btnVoltar" title="Voltar">
                <svg viewBox="0 0 24 24"><path d="M15.5 4.5 8 12l7.5 7.5" fill="none" stroke="currentColor" stroke-width="2.4"/></svg>
            </button>
            <div class="avatar-conversa" id="avatarConversa"></div>
            <div class="identidade">
                <strong id="tituloConversa">Sala geral</strong>
                <span id="subtituloConversa" class="sub"></span>
            </div>
            <button class="icone" id="btnErro" title="Demonstrar erro (envia exceção ao coletor de logs)">
                <svg viewBox="0 0 24 24"><path d="M12 3 2 21h20L12 3zm0 6v6m0 3v.5" fill="none" stroke="currentColor" stroke-width="2"/></svg>
            </button>
        </header>
        <div class="banner-conexao" id="bannerConexao" hidden></div>
        <section class="mensagens" id="mensagens" aria-live="polite"></section>
        <footer class="entrada">
            <div class="seletor" id="seletor" hidden>
                <nav><button class="ativa" data-aba="emojis">Emojis</button><button data-aba="figurinhas">Figurinhas</button></nav>
                <div class="grade-emojis" id="gradeEmojis"></div>
                <div class="grade-figurinhas" id="gradeFigurinhas" hidden></div>
            </div>
            <button class="icone" id="btnEmoji" title="Emojis e figurinhas">
                <svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9.5" fill="none" stroke="currentColor" stroke-width="1.8"/><circle cx="9" cy="10" r="1.3"/><circle cx="15" cy="10" r="1.3"/><path d="M8 14.5c1 1.8 2.4 2.6 4 2.6s3-.8 4-2.6" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg>
            </button>
            <select id="estilo" title="Modo da mensagem">
                <option value="fala">Fala</option>
                <option value="grita">Grita</option>
                <option value="xinga">Xinga</option>
            </select>
            <textarea id="texto" rows="1" maxlength="2000" placeholder="Digite uma mensagem"></textarea>
            <button class="enviar" id="btnEnviar" title="Enviar">
                <svg viewBox="0 0 24 24"><path d="M3.4 20.4 21 12 3.4 3.6 3.3 10l12.6 2-12.6 2z"/></svg>
            </button>
        </footer>
    </main>
</div>
<div class="toast" id="toast" hidden></div>
<script src="chat.js"></script>
</body>
</html>
