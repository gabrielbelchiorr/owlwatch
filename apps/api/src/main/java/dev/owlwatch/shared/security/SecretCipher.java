package dev.owlwatch.shared.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/**
 * AES-256-GCM para segredos guardados no banco (TOTP e URLs de webhook), com a chave fora dele.
 *
 * <p>{@code purpose} entra como dado autenticado: um valor cifrado para um fim não pode ser usado
 * em outro. É nulo apenas para o MFA, cujo formato já existia sem esse dado.
 */
@Component
public class SecretCipher {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final byte[] key;

    public SecretCipher(
            @Value("${OWLWATCH_MFA_KEY:}") String configured,
            @Value("${OWLWATCH_MFA_KEY_FILE:}") String keyFile) {
        if (configured.isBlank() && !keyFile.isBlank())
            try {
                configured = java.nio.file.Files.readString(java.nio.file.Path.of(keyFile)).strip();
            } catch (java.io.IOException e) {
                throw new IllegalStateException("Arquivo de chave de criptografia indisponível.");
            }
        key = configured.isBlank() ? null : Base64.getDecoder().decode(configured);
        if (key != null && key.length != 32)
            throw new IllegalArgumentException("OWLWATCH_MFA_KEY deve conter 32 bytes em Base64.");
    }

    public boolean available() {
        return key != null;
    }

    public String encrypt(byte[] secret, String purpose) {
        try {
            byte[] nonce = new byte[12];
            RANDOM.nextBytes(nonce);
            byte[] sealed = cipher(Cipher.ENCRYPT_MODE, nonce, purpose).doFinal(secret);
            return Base64.getEncoder()
                    .encodeToString(
                            ByteBuffer.allocate(nonce.length + sealed.length)
                                    .put(nonce)
                                    .put(sealed)
                                    .array());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Não foi possível proteger o segredo.");
        }
    }

    public byte[] decrypt(String value, String purpose) throws GeneralSecurityException {
        byte[] bytes = Base64.getDecoder().decode(value);
        return cipher(Cipher.DECRYPT_MODE, Arrays.copyOf(bytes, 12), purpose)
                .doFinal(bytes, 12, bytes.length - 12);
    }

    private Cipher cipher(int mode, byte[] nonce, String purpose) throws GeneralSecurityException {
        if (key == null) throw new GeneralSecurityException("Chave ausente");
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        if (purpose != null) cipher.updateAAD(purpose.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
