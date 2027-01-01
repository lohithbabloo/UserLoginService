package learning.project.userloginservice.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public final class GithubTokenCipher {
    private static final int NONCE_BYTES = 12;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec current;
    private final SecretKeySpec previous;

    public GithubTokenCipher(@Value("${GITHUB_TOKEN_KEY:}") String key,
                             @Value("${GITHUB_TOKEN_PREVIOUS_KEY:}") String oldKey) {
        current = parseKey(key);
        previous = oldKey.isBlank() ? null : parseKey(oldKey);
    }

    private static SecretKeySpec parseKey(String value) {
        try {
            byte[] bytes = Base64.getDecoder().decode(value);
            try {
                if (bytes.length == 32) return new SecretKeySpec(bytes, "AES");
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (IllegalArgumentException invalid) {
            // Never include the supplied value in a configuration error.
        }
        throw new IllegalStateException("GitHub token encryption requires a Base64-encoded 32-byte key");
    }

    private Cipher cipher(int mode, SecretKeySpec key, byte[] nonce, String userId, String providerId)
            throws GeneralSecurityException {
        if (userId == null || userId.isBlank() || providerId == null || providerId.isBlank()) {
            throw new CredentialUnavailable();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, nonce));
        cipher.updateAAD(("github:v1:" + userId.length() + ":" + userId + providerId)
                .getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    public String encrypt(String userId, String providerId, String token) {
        if (token == null || token.isBlank()) throw new CredentialUnavailable();
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        byte[] plain = token.getBytes(StandardCharsets.UTF_8);
        try {
            byte[] sealed = cipher(Cipher.ENCRYPT_MODE, current, nonce, userId, providerId).doFinal(plain);
            return "v1." + Base64.getEncoder().encodeToString(nonce) + "." + Base64.getEncoder().encodeToString(sealed);
        } catch (GeneralSecurityException ex) {
            throw new CredentialUnavailable();
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    String decrypt(String userId, String providerId, String envelope) {
        if (envelope == null) throw new CredentialUnavailable();
        String[] fields = envelope.split("\\.", -1);
        if (fields.length != 3 || !"v1".equals(fields[0])) throw new CredentialUnavailable();
        try {
            byte[] nonce = Base64.getDecoder().decode(fields[1]);
            byte[] sealed = Base64.getDecoder().decode(fields[2]);
            if (nonce.length != NONCE_BYTES || sealed.length <= 16) throw new CredentialUnavailable();
            byte[] plain;
            try {
                plain = cipher(Cipher.DECRYPT_MODE, current, nonce, userId, providerId).doFinal(sealed);
            } catch (javax.crypto.AEADBadTagException invalid) {
                if (previous == null) throw invalid;
                plain = cipher(Cipher.DECRYPT_MODE, previous, nonce, userId, providerId).doFinal(sealed);
            }
            try {
                return new String(plain, StandardCharsets.UTF_8);
            } finally {
                Arrays.fill(plain, (byte) 0);
            }
        } catch (GeneralSecurityException | IllegalArgumentException invalid) {
            throw new CredentialUnavailable();
        }
    }

    public static final class CredentialUnavailable extends RuntimeException {
        public CredentialUnavailable() {
            super("GitHub credential unavailable");
        }
    }
}
