package com.mycompany.chat_cliente_web;

import chat.comum.ConexaoChat;
import chat.comum.Cripto;
import chat.comum.MensagemChat;
import chat.comum.Protocolo;
import chat.comum.TelemetriaErros;
import chat.comum.Usuario;
import com.google.gson.JsonObject;

import java.util.function.Consumer;

/**
 * Interface de comunicação entre o cliente web e o middleware. O navegador não fala
 * com o middleware diretamente (não tem a chave AES nem sockets TCP): o backend Java
 * no GlassFish abre, por aba, uma {@link ConexaoChat} com o mesmo protocolo JSON +
 * AES-GCM e o mesmo failover A → B usados pelo cliente desktop.
 */
public final class InterfaceMiddlewareWeb {
    private final ConexaoChat conexao;
    private final Usuario usuario;
    private final String senha;

    public InterfaceMiddlewareWeb(Usuario usuario, String senha, Consumer<JsonObject> aoReceber, ConexaoChat.MudancaEstado aoMudar) {
        this.usuario = usuario.normalizado();
        this.senha = senha == null ? "" : senha;
        this.conexao = new ConexaoChat(Util.middlewares(), Cripto.global(), this::hello, aoReceber, aoMudar);
    }

    private JsonObject hello() {
        JsonObject hello = Protocolo.pacote("hello");
        hello.addProperty("cliente", "web");
        hello.addProperty("senha", senha);
        hello.add("usuario", Protocolo.json(usuario));
        return hello;
    }

    public void iniciar() {
        conexao.iniciar();
    }

    public void encerrar() {
        conexao.close();
    }

    /** Mensagem montada a partir do pedido do navegador; o middleware carimba o remetente da sessão. */
    public void enviar(String id, String para, String texto, String estilo, String figurinha) {
        MensagemChat m = MensagemChat.nova(usuario.nick, para, texto, estilo, figurinha, "web");
        if (id != null && id.matches("[0-9a-fA-F-]{36}")) {
            m.id = id; // o navegador gera o UUID para exibir o balão "pendente" imediatamente
        }
        conexao.enviarMensagem(m);
    }

    /** Recibo "entregue"/"lida" do navegador; o middleware valida ids e permissões. */
    public void recibos(java.util.List<String> ids, String estado) {
        conexao.enviarRecibos(ids.stream().filter(id -> id != null && id.matches("[0-9a-fA-F-]{36}")).toList(), estado);
    }

    public void digitando(String para, boolean ativo) {
        JsonObject p = Protocolo.pacote("typing");
        p.addProperty("para", para == null ? MensagemChat.SALA_GERAL : para);
        p.addProperty("ativo", ativo);
        conexao.enviar(p);
    }

    public String servidorAtual() {
        return conexao.servidorAtual();
    }

    public static void registrar(String computador, String origem, Throwable erro) {
        TelemetriaErros.erro("web", computador, origem, erro);
    }
}
