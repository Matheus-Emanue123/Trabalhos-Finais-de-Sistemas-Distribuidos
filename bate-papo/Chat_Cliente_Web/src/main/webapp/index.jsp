<%@ page contentType="text/html;charset=UTF-8" pageEncoding="UTF-8" %>
<%
    String[] avatares = {"homem.png", "menina.png", "manIcon.png", "woman.png", "neutralIcon.png", "sinal-de-interrogacao.png"};
    String[] cores = {"#1f7aec", "#00a884", "#d93a3a", "#8e44ad", "#e67e22", "#111b21"};
%>
<!DOCTYPE html>
<html lang="pt-BR">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <title>Bate-papo SD · Entrar</title>
    <link rel="stylesheet" href="chat.css">
</head>
<body class="tela-login">
<div class="faixa-verde"></div>
<main class="cartao-login">
    <h1>Bate-papo SD</h1>
    <p class="sub">Converse com clientes Desktop, Web e Python pela mesma rede.<br>
        Mensagens em JSON, protegidas por AES-256-GCM até o middleware.</p>
    <form id="formLogin" autocomplete="off" novalidate>
        <label class="rotulo" for="nick">Nickname</label>
        <input id="nick" class="campo-login" maxlength="24" required autofocus autocomplete="username" placeholder="Seu nickname">
        <label class="rotulo" for="senha">Senha</label>
        <input id="senha" class="campo-login" type="password" maxlength="64" required autocomplete="current-password"
               placeholder="No primeiro acesso, a senha escolhida fica cadastrada">
        <span class="rotulo">Avatar</span>
        <div class="opcoes">
            <% for (int i = 0; i < avatares.length; i++) { %>
            <label class="opcao-avatar" title="<%= avatares[i] %>">
                <input type="radio" name="radAvatar" value="<%= avatares[i] %>" <%= i == 0 ? "checked" : "" %>>
                <img src="/figurinhas/<%= avatares[i] %>" alt="Avatar <%= i + 1 %>">
            </label>
            <% } %>
        </div>
        <span class="rotulo">Cor do seu nome</span>
        <div class="opcoes">
            <% for (int i = 0; i < cores.length; i++) { %>
            <label class="opcao-cor" style="--cor: <%= cores[i] %>">
                <input type="radio" name="radCor" value="<%= cores[i] %>" <%= i == 0 ? "checked" : "" %>>
                <span></span>
            </label>
            <% } %>
        </div>
        <p class="erro" id="erro" role="alert" hidden></p>
        <button type="submit">Entrar na conversa</button>
    </form>
    <p class="rodape">O navegador fala com este servidor por WebSocket<%= request.isSecure() ? " seguro (WSS/TLS)" : "" %>;
        o GlassFish conversa com o middleware (principal → reserva) via TCP + AES-GCM.
        Cada aba é uma sessão independente: abra outra aba para entrar com outro usuário.</p>
</main>
<script>
    (() => {
        "use strict";
        const CHAVE = "bate-papo-sd.perfil";
        const erro = document.getElementById("erro");
        const mostrar = texto => { erro.textContent = texto; erro.hidden = !texto; };  // textContent: sem HTML
        const motivo = new URLSearchParams(location.search).get("erro");
        if (motivo) mostrar(motivo);
        try {
            const anterior = JSON.parse(sessionStorage.getItem(CHAVE) || "null");
            if (anterior && anterior.nick) document.getElementById("nick").value = anterior.nick;
        } catch (e) { /* perfil corrompido: ignora */ }
        document.getElementById("formLogin").addEventListener("submit", e => {
            e.preventDefault();
            const nick = document.getElementById("nick").value.trim().replace(/\s+/g, " ");
            const senha = document.getElementById("senha").value;
            if (!nick || nick.length > 24 || /[*<>&"'`\\]/.test(nick)) {
                mostrar("Nickname de 1 a 24 caracteres, sem * < > & aspas ou barra invertida.");
                return;
            }
            if (senha.length < 4) { mostrar("A senha precisa de pelo menos 4 caracteres."); return; }
            const marcado = nome => document.querySelector("input[name=" + nome + "]:checked").value;
            sessionStorage.setItem(CHAVE, JSON.stringify({nick, senha, avatar: marcado("radAvatar"), cor: marcado("radCor")}));
            location.href = "chat.jsp";
        });
    })();
</script>
</body>
</html>
