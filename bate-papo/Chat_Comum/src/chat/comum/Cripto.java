package chat.comum;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Criptografia autenticada AES-256-GCM, usada por TODOS os canais com o middleware:
 * TCP dos três clientes, replicação A↔B, coletor de logs e multicast de publicidade.
 *
 * <p>Cada pacote JSON é transformado em um envelope:
 * <pre>{"v":1,"kid":"k1","iv":"&lt;12 bytes base64&gt;","ct":"&lt;cifra+tag base64&gt;"}</pre>
 * <ul>
 *     <li>IV de 96 bits aleatório por mensagem (SecureRandom); nunca reutilizado com a mesma chave.</li>
 *     <li>Tag de 128 bits: qualquer alteração no texto cifrado, no IV ou no AAD é detectada.</li>
 *     <li>AAD = "chat-sd|v1|&lt;canal&gt;|&lt;kid&gt;": um pacote de um canal (ex.: multicast)
 *     não é aceito em outro (ex.: replicação).</li>
 * </ul>
 * Gerenciamento de chave: chave simétrica de 256 bits gerada por
 * {@code scripts/gerar_chave.sh} (CSPRNG do SO), distribuída fora da rede aos hosts
 * autorizados e identificada por {@code kid} para permitir rotação.</p>
 */
public final class Cripto {
    public static final String CANAL_CHAT = "chat";
    public static final String CANAL_REPLICACAO = "replicacao";
    public static final String CANAL_PUBLICIDADE = "publicidade";
    public static final String CANAL_LOGS = "logs";

    private static final int TAMANHO_IV = 12;
    private static final int TAMANHO_TAG_BITS = 128;
    private static volatile Cripto global;

    private final SecretKeySpec chave;
    private final String kid;
    private final SecureRandom aleatorio = new SecureRandom();

    public Cripto(byte[] chave, String kid) {
        if (chave.length != 32) {
            throw new IllegalArgumentException("A chave AES deve ter 256 bits (32 bytes); recebido: " + chave.length);
        }
        this.chave = new SecretKeySpec(chave.clone(), "AES");
        this.kid = kid;
    }

    /** Carrega a chave indicada em chave.arquivo (padrão config/chave.aes) ou embutida no artefato. */
    public static Cripto global() {
        Cripto atual = global;
        if (atual == null) {
            synchronized (Cripto.class) {
                if (global == null) {
                    global = deConfiguracao(Configuracao.global());
                }
                atual = global;
            }
        }
        return atual;
    }

    public static Cripto deConfiguracao(Configuracao config) {
        String kid = config.texto("chave.id", "k1");
        String base64 = config.texto("chave.base64", null);
        try {
            if (base64 == null) {
                Path arquivo = Path.of(config.texto("chave.arquivo", "config/chave.aes"));
                if (Files.isRegularFile(arquivo)) {
                    base64 = Files.readString(arquivo, StandardCharsets.US_ASCII);
                } else {
                    try (InputStream embutida = Cripto.class.getResourceAsStream("/chave.aes")) {
                        if (embutida == null) {
                            throw new IllegalStateException("Chave AES não encontrada: gere com scripts/gerar_chave.sh");
                        }
                        base64 = new String(embutida.readAllBytes(), StandardCharsets.US_ASCII);
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Não foi possível ler a chave AES", e);
        }
        return new Cripto(Base64.getDecoder().decode(base64.trim()), kid);
    }

    public String kid() {
        return kid;
    }

    /** Serializa o JSON em UTF-8, cifra e devolve o envelope também em JSON. */
    public String cifrar(String textoClaro, String canal) {
        try {
            byte[] iv = new byte[TAMANHO_IV];
            aleatorio.nextBytes(iv);
            Cipher cifra = Cipher.getInstance("AES/GCM/NoPadding");
            cifra.init(Cipher.ENCRYPT_MODE, chave, new GCMParameterSpec(TAMANHO_TAG_BITS, iv));
            cifra.updateAAD(aad(canal, kid));
            byte[] cifrado = cifra.doFinal(textoClaro.getBytes(StandardCharsets.UTF_8));

            JsonObject envelope = new JsonObject();
            envelope.addProperty("v", 1);
            envelope.addProperty("kid", kid);
            envelope.addProperty("iv", Base64.getEncoder().encodeToString(iv));
            envelope.addProperty("ct", Base64.getEncoder().encodeToString(cifrado));
            return envelope.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Falha ao cifrar com AES-GCM", e);
        }
    }

    /** Valida versão, kid e tag de autenticação; lança SecurityException se adulterado. */
    public String decifrar(String envelopeJson, String canal) {
        try {
            JsonObject envelope = JsonParser.parseString(envelopeJson).getAsJsonObject();
            if (envelope.get("v").getAsInt() != 1) {
                throw new SecurityException("Versão de envelope não suportada");
            }
            String kidRecebido = envelope.get("kid").getAsString();
            if (!kid.equals(kidRecebido)) {
                throw new SecurityException("Chave desconhecida: " + kidRecebido);
            }
            byte[] iv = Base64.getDecoder().decode(envelope.get("iv").getAsString());
            byte[] cifrado = Base64.getDecoder().decode(envelope.get("ct").getAsString());
            if (iv.length != TAMANHO_IV) {
                throw new SecurityException("IV inválido");
            }
            Cipher cifra = Cipher.getInstance("AES/GCM/NoPadding");
            cifra.init(Cipher.DECRYPT_MODE, chave, new GCMParameterSpec(TAMANHO_TAG_BITS, iv));
            cifra.updateAAD(aad(canal, kidRecebido));
            return new String(cifra.doFinal(cifrado), StandardCharsets.UTF_8);
        } catch (AEADBadTagException e) {
            throw new SecurityException("Tag GCM inválida: pacote adulterado, chave errada ou canal errado", e);
        } catch (GeneralSecurityException | RuntimeException e) {
            if (e instanceof SecurityException se) {
                throw se;
            }
            throw new SecurityException("Envelope criptográfico inválido: " + e.getMessage(), e);
        }
    }

    private static byte[] aad(String canal, String kid) {
        return ("chat-sd|v1|" + canal + "|" + kid).getBytes(StandardCharsets.UTF_8);
    }
}
