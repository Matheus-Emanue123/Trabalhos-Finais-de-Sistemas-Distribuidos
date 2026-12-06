import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Senhas dos usuários: PBKDF2-HMAC-SHA256 com sal aleatório; só o hash vai para o banco
 * (coluna usuarios.senha_hash) e para o par na replicação. Formato: pbkdf2$iteracoes$sal$hash.
 * A senha em si só trafega dentro do canal AES-GCM (e, no navegador, por WSS).
 */
final class Senhas {
    static final int TAMANHO_MINIMO = 4;
    private static final int ITERACOES = 60000;
    private static final SecureRandom ALEATORIO = new SecureRandom();

    private Senhas() {
    }

    static String gerar(String senha) {
        byte[] sal = new byte[16];
        ALEATORIO.nextBytes(sal);
        return "pbkdf2$" + ITERACOES + "$" + b64(sal) + "$" + b64(derivar(senha, sal, ITERACOES));
    }

    static boolean confere(String senha, String armazenado) {
        if (senha == null || armazenado == null) {
            return false;
        }
        String[] partes = armazenado.split("\\$");
        if (partes.length != 4 || !"pbkdf2".equals(partes[0])) {
            return false;
        }
        try {
            byte[] esperado = Base64.getDecoder().decode(partes[3]);
            byte[] calculado = derivar(senha, Base64.getDecoder().decode(partes[2]), Integer.parseInt(partes[1]));
            return MessageDigest.isEqual(esperado, calculado); // comparação em tempo constante
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] derivar(String senha, byte[] sal, int iteracoes) {
        try {
            PBEKeySpec spec = new PBEKeySpec(senha.toCharArray(), sal, iteracoes, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2 indisponível", e);
        }
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
