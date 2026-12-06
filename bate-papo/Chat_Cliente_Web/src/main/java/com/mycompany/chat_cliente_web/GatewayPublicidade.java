package com.mycompany.chat_cliente_web;

import chat.comum.Configuracao;
import chat.comum.Cripto;
import chat.comum.ReceptorPublicidade;
import com.google.gson.JsonObject;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

/**
 * Gateway multicast → WebSocket permitido pelo enunciado: o backend do GlassFish entra no
 * grupo multicast, decifra o aviso e o retransmite a todos os navegadores conectados.
 */
@WebListener
public class GatewayPublicidade implements ServletContextListener {
    private static volatile JsonObject ultimo;
    private ReceptorPublicidade receptor;

    @Override
    public void contextInitialized(ServletContextEvent evento) {
        receptor = new ReceptorPublicidade(Configuracao.global(), Cripto.global(), aviso -> {
            ultimo = aviso;
            GatewayChat.difundir(aviso.toString());
        });
        receptor.iniciar();
    }

    @Override
    public void contextDestroyed(ServletContextEvent evento) {
        if (receptor != null) {
            receptor.close();
        }
    }

    static JsonObject ultimo() {
        return ultimo;
    }
}
