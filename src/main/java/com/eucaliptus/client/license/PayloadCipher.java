package com.eucaliptus.client.license;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM for the payload blob.
 *
 * <p>The 32-byte key is the per-session key the worker derived for this token;
 * the 12-byte IV comes with the blob. Both are delivered over TLS and are only
 * ever held in memory - the plaintext payload is never written to disk.
 */
public final class PayloadCipher {
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;

    /** Decrypt a sealed payload. Returns null when the key or blob is invalid. */
    public static byte[] decrypt(byte[] key, byte[] iv, byte[] ciphertext) {
        if (key == null || key.length != 32) return null;
        if (iv == null || iv.length != IV_LENGTH) return null;
        if (ciphertext == null || ciphertext.length == 0) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
            return cipher.doFinal(ciphertext);
        } catch (Throwable t) {
            return null;
        }
    }

    public static byte[] decryptBase64(byte[] key, String ivBase64, String ciphertextBase64) {
        try {
            return decrypt(key, Base64.getUrlDecoder().decode(ivBase64), Base64.getUrlDecoder().decode(ciphertextBase64));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Used by the payload generator tooling, not by the shipped client. */
    public static Sealed seal(byte[] key, byte[] plaintext) throws Exception {
        byte[] iv = new byte[IV_LENGTH];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, iv));
        byte[] ciphertext = cipher.doFinal(plaintext);
        return new Sealed(
                Base64.getUrlEncoder().withoutPadding().encodeToString(iv),
                Base64.getUrlEncoder().withoutPadding().encodeToString(ciphertext));
    }

    public record Sealed(String iv, String ciphertext) {}

    public static String utf8(byte[] bytes) {
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    private PayloadCipher() {}
}
