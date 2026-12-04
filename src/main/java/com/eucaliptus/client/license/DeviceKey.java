package com.eucaliptus.client.license;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Set;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Per-install P-256 proof-of-possession key.
 *
 * <p>The worker no longer trusts a self-reported HWID on its own. On first
 * {@code /verify} it binds both the HWID <em>and</em> the SPKI of this key to the
 * license. Every later request carries a fresh ECDSA signature over the exact
 * request values, made with the private half that never leaves this machine. A
 * copied {@code license.json} (or a spoofed HWID) therefore cannot be used from
 * another machine: the caller would need the private key too.
 *
 * <p>The signature covers the license key, HWID, nonce and gate digest, so it is
 * also bound to the specific request - a captured signature cannot be replayed
 * with a different nonce.
 *
 * <p>The private key is stored next to {@code license.json} in
 * {@code config/eucaliptus/device.key} with owner-only permissions where the OS
 * supports them. The file is <b>encrypted with a key derived from this machine's
 * HWID</b>: copying {@code device.key} together with {@code license.json} to
 * another machine does not work, because the copy cannot decrypt the private key
 * there. It is deliberately not inside {@code license.json}, because that file is
 * cleared by logout / key changes and losing the key would need an admin re-bind.
 *
 * <p>This is still software key storage. An attacker running as the user on the
 * <em>original</em> machine can read the decrypted key from memory, and a patched
 * client can skip signing entirely. The point is that the cheap clone - copy two
 * files to another PC - no longer passes verification.
 */
final class DeviceKey {
    private static final Logger LOG = LoggerFactory.getLogger("Eucaliptus License");
    private static final String FILE_NAME = "device.key";
    private static final String VERSION = "euca-device-v2";
    /** Must match {@code deviceMessage()} in licensing/worker/src/routes/verify.ts. */
    private static final String PROBE = "euca-device-probe";
    /** Domain-separates the at-rest key from every other HWID-derived value. */
    private static final String STORAGE_DOMAIN = "eucaliptus-device-key-v1|";
    private static final byte[] AAD = "euca-device-key".getBytes(StandardCharsets.UTF_8);
    private static final SecureRandom RANDOM = new SecureRandom();

    private static volatile DeviceKey instance;
    private static volatile boolean failed;

    private final PrivateKey privateKey;
    private final String publicSpki;

    private DeviceKey(PrivateKey privateKey, String publicSpki) {
        this.privateKey = privateKey;
        this.publicSpki = publicSpki;
    }

    /** The bound key, or {@code null} if key generation/storage failed. */
    static DeviceKey get() {
        DeviceKey local = instance;
        if (local == null && !failed) {
            synchronized (DeviceKey.class) {
                if (instance == null && !failed) {
                    try {
                        instance = loadOrCreate();
                    } catch (Throwable t) {
                        failed = true;
                        LOG.error("Could not initialise the device key; the license service will reject this install.", t);
                    }
                }
                local = instance;
            }
        }
        return local;
    }

    /** base64url SPKI of the public key - what the worker binds. */
    String publicKey() {
        return publicSpki;
    }

    /** base64url raw {@code R||S} ECDSA signature over the request message. */
    String signRequest(String licenseKey, String hwid, String nonce, String gateDigest) {
        try {
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initSign(privateKey);
            signature.update(message(licenseKey, hwid, nonce, gateDigest).getBytes(StandardCharsets.UTF_8));
            return base64Url(derToRaw(signature.sign()));
        } catch (Exception e) {
            throw new IllegalStateException("device signature failed", e);
        }
    }

    /** The exact bytes the worker verifies. Keep in sync with verify.ts. */
    static String message(String licenseKey, String hwid, String nonce, String gateDigest) {
        return String.join("\n", "euca-device-v1", licenseKey, hwid, nonce, gateDigest);
    }

    // --------------------------------------------------------------- key storage

    private static DeviceKey loadOrCreate() throws Exception {
        Path file = file();
        if (Files.exists(file)) {
            DeviceKey loaded = read(file);
            if (loaded != null) return loaded;
            LOG.warn("The stored device key is unreadable; generating a new one. The license will need an admin re-bind.");
        }
        DeviceKey created = generate();
        write(file, created);
        return created;
    }

    private static DeviceKey read(Path file) {
        try {
            String[] lines = Files.readString(file, StandardCharsets.UTF_8).split("\\R");
            if (lines.length < 3 || !VERSION.equals(lines[0].trim())) return null;

            byte[] iv = Base64.getUrlDecoder().decode(lines[1].trim());
            byte[] sealed = Base64.getUrlDecoder().decode(lines[2].trim());

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, storageKey(), new GCMParameterSpec(128, iv));
            cipher.updateAAD(AAD);
            byte[] plain;
            try {
                plain = cipher.doFinal(sealed);
            } catch (javax.crypto.AEADBadTagException e) {
                // Wrong machine (HWID changed / files copied) or a corrupted file.
                LOG.warn("The device key does not belong to this machine (or is corrupt); "
                        + "a new key will be created and the license may need an admin re-bind.");
                return null;
            }

            String[] parts = new String(plain, StandardCharsets.UTF_8).split("\\R");
            if (parts.length < 2) return null;
            byte[] pkcs8 = Base64.getUrlDecoder().decode(parts[0].trim());
            byte[] spki = Base64.getUrlDecoder().decode(parts[1].trim());

            KeyFactory factory = KeyFactory.getInstance("EC");
            PrivateKey privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            PublicKey publicKey = factory.generatePublic(new X509EncodedKeySpec(spki));

            // Make sure the pair really belongs together before it is used to
            // identify this install - a half-copied file must not silently produce
            // signatures the worker will reject forever.
            Signature probe = Signature.getInstance("SHA256withECDSA");
            probe.initSign(privateKey);
            probe.update(PROBE.getBytes(StandardCharsets.UTF_8));
            byte[] sig = probe.sign();

            Signature check = Signature.getInstance("SHA256withECDSA");
            check.initVerify(publicKey);
            check.update(PROBE.getBytes(StandardCharsets.UTF_8));
            if (!check.verify(sig)) return null;

            return new DeviceKey(privateKey, base64Url(spki));
        } catch (Throwable t) {
            LOG.debug("device key read failed: {}", t.toString());
            return null;
        }
    }

    private static DeviceKey generate() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        return new DeviceKey(pair.getPrivate(), base64Url(pair.getPublic().getEncoded()));
    }

    private static void write(Path file, DeviceKey key) throws Exception {
        byte[] plain = (base64Url(key.privateKey.getEncoded()) + "\n" + key.publicSpki + "\n")
                .getBytes(StandardCharsets.UTF_8);
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, storageKey(), new GCMParameterSpec(128, iv));
        cipher.updateAAD(AAD);
        byte[] sealed = cipher.doFinal(plain);

        String body = VERSION + "\n" + base64Url(iv) + "\n" + base64Url(sealed) + "\n";
        Files.createDirectories(file.getParent());
        Files.writeString(file, body);
        try {
            Set<PosixFilePermission> ownerOnly = EnumSet.of(
                    PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
            Files.setPosixFilePermissions(file, ownerOnly);
        } catch (UnsupportedOperationException | java.io.IOException ignored) {
            // Windows / non-POSIX: best effort only.
        }
    }

    /**
     * AES-256 key for the on-disk key file, derived from the machine fingerprint.
     * A copy of {@code device.key} on another machine derives a different key and
     * the GCM tag fails, so the private key cannot be cloned by copying files.
     */
    private static SecretKeySpec storageKey() throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] key = digest.digest((STORAGE_DOMAIN + HwidProvider.get()).getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(key, "AES");
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("eucaliptus").resolve(FILE_NAME);
    }

    // ------------------------------------------------------------------ encoding

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Converts a DER {@code SEQUENCE { INTEGER r, INTEGER s }} to the JOSE 64-byte form. */
    private static byte[] derToRaw(byte[] der) {
        int[] cursor = {0};
        if (der[cursor[0]++] != 0x30) throw new IllegalArgumentException("not a DER sequence");
        int length = readLength(der, cursor);
        if (length <= 0 || cursor[0] + length > der.length) throw new IllegalArgumentException("bad DER length");

        byte[] raw = new byte[64];
        readInteger(der, cursor, raw, 0);
        readInteger(der, cursor, raw, 32);
        return raw;
    }

    private static int readLength(byte[] der, int[] cursor) {
        int first = der[cursor[0]++] & 0xff;
        if (first < 0x80) return first;
        int count = first & 0x7f;
        if (count <= 0 || count > 3) throw new IllegalArgumentException("bad DER length");
        int length = 0;
        for (int i = 0; i < count; i++) length = (length << 8) | (der[cursor[0]++] & 0xff);
        return length;
    }

    private static void readInteger(byte[] der, int[] cursor, byte[] out, int offset) {
        if (der[cursor[0]++] != 0x02) throw new IllegalArgumentException("not a DER integer");
        int length = readLength(der, cursor);
        int start = cursor[0];
        cursor[0] += length;
        if (length <= 0 || start + length > der.length) throw new IllegalArgumentException("bad DER integer");
        // Strip the DER sign byte, then left-pad to 32 bytes.
        int valueStart = start;
        int valueLength = length;
        while (valueLength > 32 && der[valueStart] == 0) {
            valueStart++;
            valueLength--;
        }
        if (valueLength > 32) throw new IllegalArgumentException("ECDSA component too large");
        System.arraycopy(der, valueStart, out, offset + (32 - valueLength), valueLength);
    }
}
