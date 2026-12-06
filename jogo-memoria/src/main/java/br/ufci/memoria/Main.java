package br.ufci.memoria;

import br.ufci.memoria.gateway.WebGateway;
import br.ufci.memoria.server.FrmPainelServidor;
import br.ufci.memoria.server.MemoryGameServer;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Ponto de entrada único do JAR.
 * <pre>
 *   java -jar memoria-rmi.jar                (sem argumentos) abre o PAINEL do servidor (Swing)
 *   java -jar memoria-rmi.jar server  [--ip IP] [--port 1099] [--obj-port 1100]
 *   java -jar memoria-rmi.jar gateway --server IP_DO_SERVIDOR [--ip MEU_IP] [--http 8080] [--cb-port 1101]
 *   java -jar memoria-rmi.jar all     [--ip IP] [--http 8080]      (servidor + gateway no mesmo host)
 * </pre>
 * --ip é o endereço DESTA máquina que os outros hosts enxergam (IP da rede local ou da VPN).
 */
public class Main {

    /** Porta fixa em que o gateway exporta os objetos de callback (liberar no firewall). */
    public static final int PORTA_CALLBACK = 1101;

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args[0].equalsIgnoreCase("painel")) {
            FrmPainelServidor.abrirPainel();
            return;
        }
        String mode = args[0].toLowerCase();
        Map<String, String> o = options(args);

        String ip = o.getOrDefault("ip", detectIp());
        configurarRmi(ip);

        int regPort = Integer.parseInt(o.getOrDefault("port", "1099"));
        int objPort = Integer.parseInt(o.getOrDefault("obj-port", "1100"));
        int cbPort = Integer.parseInt(o.getOrDefault("cb-port", String.valueOf(PORTA_CALLBACK)));
        int httpPort = Integer.parseInt(o.getOrDefault("http", "8080"));

        System.out.println("=== Jogo da Memória — Java RMI ===");
        System.out.println("IP anunciado por este host: " + ip + "   (interfaces: " + allIps() + ")");

        switch (mode) {
            case "server":
                MemoryGameServer.start(regPort, objPort);
                System.out.println("Servidor pronto. Nos outros hosts rode o gateway com --server " + ip);
                break;
            case "gateway":
                String server = o.get("server");
                if (server == null) { System.out.println("Informe --server IP_DO_SERVIDOR"); return; }
                int portaGateway = new WebGateway(server, regPort, cbPort).start(httpPort);
                System.out.println("Abra no navegador: http://localhost:" + portaGateway);
                break;
            case "all":
                MemoryGameServer.start(regPort, objPort);
                int portaTudo = new WebGateway(ip, regPort, cbPort).start(httpPort);
                System.out.println("Abra no navegador: http://localhost:" + portaTudo + "  (ou http://" + ip + ":" + portaTudo + " de outro host)");
                break;
            default:
                usage();
                return;
        }
        Thread.currentThread().join(); // mantém o processo vivo
    }

    /**
     * Endereço que vai dentro dos stubs RMI exportados por este processo. Sem isso o RMI pode
     * anunciar 127.0.0.1 e os outros hosts não conseguem chamar de volta. Também limita o tempo
     * que uma chamada para um cliente caído pode prender uma thread.
     */
    public static void configurarRmi(String ip) {
        System.setProperty("java.rmi.server.hostname", ip);
        System.setProperty("sun.rmi.transport.tcp.responseTimeout", "8000");
        System.setProperty("sun.rmi.transport.proxy.connectTimeout", "4000");
    }

    private static void usage() {
        System.out.println("Uso:\n"
                + "  java -jar memoria-rmi.jar                  (painel do servidor)\n"
                + "  java -jar memoria-rmi.jar server  [--ip IP] [--port 1099] [--obj-port 1100]\n"
                + "  java -jar memoria-rmi.jar gateway --server IP_DO_SERVIDOR [--ip MEU_IP] [--http 8080] [--cb-port 1101]\n"
                + "  java -jar memoria-rmi.jar all     [--ip IP] [--http 8080]");
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> m = new HashMap<>();
        for (int i = 1; i < args.length - 1; i++) {
            if (args[i].startsWith("--")) m.put(args[i].substring(2), args[++i]);
        }
        return m;
    }

    /** Prefere um IPv4 de rede privada (192.168.x, 10.x, 172.16-31.x). */
    public static String detectIp() {
        String vpn = zeroTierIp();
        if (vpn != null) return vpn; // hosts em cidades diferentes: o IP da VPN é o que os outros enxergam
        List<String> ips = allIps();
        for (String ip : ips) if (ip.startsWith("192.168.")) return ip;
        for (String ip : ips) if (ip.startsWith("10.") || ip.matches("172\\.(1[6-9]|2\\d|3[01])\\..*")) return ip;
        return ips.isEmpty() ? "127.0.0.1" : ips.get(0);
    }

    /** IPv4 da interface do ZeroTier (Linux: "zt…"; Windows: "ZeroTier One …"), ou null se não houver. */
    static String zeroTierIp() {
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String nome = ni.getName() + " " + ni.getDisplayName();
                if (!ni.isUp() || !(ni.getName().startsWith("zt") || nome.contains("ZeroTier"))) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address) return a.getHostAddress();
            }
        } catch (Exception ignored) { }
        return null;
    }

    public static List<String> allIps() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses()))
                    if (a instanceof Inet4Address) out.add(a.getHostAddress());
            }
        } catch (Exception ignored) { }
        return out;
    }
}
