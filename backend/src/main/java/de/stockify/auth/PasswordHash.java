package de.stockify.auth;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

final class PasswordHash {
    private static final int ITERATIONS = 600_000;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private PasswordHash() {}

    static String create(String password) {
        byte[] salt = randomBytes(16);
        return ENCODER.encodeToString(salt) + "." + ENCODER.encodeToString(derive(password, salt));
    }

    static boolean matches(String password, String encoded) {
        String[] parts = encoded.split("\\.", -1);
        return MessageDigest.isEqual(derive(password, DECODER.decode(parts[0])), DECODER.decode(parts[1]));
    }

    static byte[] randomBytes(int size) {
        byte[] bytes = new byte[size];
        RANDOM.nextBytes(bytes);
        return bytes;
    }

    private static byte[] derive(String password, byte[] salt) {
        char[] chars = password.toCharArray();
        var spec = new PBEKeySpec(chars, salt, ITERATIONS, 256);
        Arrays.fill(chars, '\0');
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException error) {
            throw new IllegalStateException("Password hashing is not available", error);
        } finally {
            spec.clearPassword();
        }
    }
}
