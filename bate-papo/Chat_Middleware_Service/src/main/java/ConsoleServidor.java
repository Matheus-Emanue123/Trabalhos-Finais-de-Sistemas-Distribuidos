import java.util.Scanner;

/** Operação do middleware sem interface gráfica (modo --cli). */
public final class ConsoleServidor {
    private static final String AJUDA = """
            Comandos:
              status                              estado do banco, par, serviços e publicidade
              start|stop desktop|web|terceiros    liga/desliga o atendimento de um tipo de cliente
              publicidade on|off                  liga/desliga o envio multicast
              anuncio                             envia o próximo anúncio imediatamente
              banco off|on                        simula queda/retorno do banco de dados
              sessoes                             lista clientes conectados
              erro <servico>                      grava um erro intencional no log do serviço
              sair                                encerra o middleware""";

    private ConsoleServidor() {
    }

    public static void executar() {
        System.out.println(AJUDA);
        try (Scanner entrada = new Scanner(System.in)) {
            while (entrada.hasNextLine()) {
                String[] cmd = entrada.nextLine().trim().split("\\s+");
                if (cmd[0].isEmpty()) {
                    continue;
                }
                if (cmd[0].equals("sair")) {
                    break;
                }
                try {
                    switch (cmd[0]) {
                        case "status" -> System.out.println(Util.status());
                        case "sessoes" -> Central.descricaoSessoes().forEach(System.out::println);
                        case "anuncio" -> Publicidade.anunciarAgora();
                        case "ajuda", "help" -> System.out.println(AJUDA);
                        case "start" -> Util.iniciar(argumento(cmd));
                        case "stop" -> Util.parar(argumento(cmd));
                        case "publicidade" -> Publicidade.ativar("on".equals(argumento(cmd)));
                        case "banco" -> {
                            boolean falhar = "off".equals(argumento(cmd));
                            Util.banco().simularFalha(falhar);
                            Eventos.registrar(falhar ? "Banco DESLIGADO (simulação)" : "Banco religado");
                        }
                        case "erro" -> RegistroErros.servidor(argumento(cmd), null, null, "ConsoleServidor:executar",
                                new java.io.IOException("Erro intencional para demonstração"));
                        default -> System.out.println("Comando desconhecido. Digite 'ajuda'.");
                    }
                } catch (Exception e) {
                    RegistroErros.servidor(RegistroErros.INTERNAL, null, null, "ConsoleServidor:executar", e);
                    System.err.println(e.getMessage());
                }
            }
        } finally {
            Util.encerrar();
        }
    }

    private static String argumento(String[] cmd) {
        if (cmd.length < 2) {
            throw new IllegalArgumentException("Falta o argumento de '" + cmd[0] + "'");
        }
        return cmd[1];
    }
}
