package com.mycompany.chat_cliente_web;

import chat.comum.Configuracao;

import java.util.List;

/**
 * Endereços usados pelo backend web (GlassFish) para falar com os middlewares.
 * Lidos de /chat.properties embutido no WAR, de -Dchat.config=... ou de -Dchat.&lt;chave&gt;
 * definidos na JVM do GlassFish (asadmin create-jvm-options).
 */
public final class Util {
    private Util() {
    }

    /** Serviço web dos middlewares, principal primeiro (failover automático). */
    public static List<String> middlewares() {
        String host = Configuracao.global().texto("host", null);
        if (host != null) {
            return List.of(host + ":6663", host + ":7663");
        }
        return Configuracao.global().lista("middleware.web", "127.0.0.1:6663,127.0.0.1:7663");
    }
}
