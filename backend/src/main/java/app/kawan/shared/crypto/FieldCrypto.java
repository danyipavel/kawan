package app.kawan.shared.crypto;

import app.kawan.shared.tenancy.PlatformTx;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Field encryption (REQ-WB-003): AES-256-GCM, a random 96-bit nonce per value, caller-supplied associated data
 * (use the record ID and tenant ID), and a per-tenant data key. Data keys are stored in {@code tenant_key}, wrapped
 * by the key-encryption key from {@code kawan.crypto.kek} (Base64, 32 bytes), which is never stored. Unwrapped keys
 * are cached in memory. Nothing here logs inputs or outputs.
 *
 * <p>Ciphertext layout: {@code version (1 byte) || nonce (12) || ciphertext || tag (16)}.
 *
 * <p>Also offers {@link #sealPlatform}/{@link #openPlatform} for platform secrets without a tenant (TOTP secrets),
 * under a key derived from the KEK.
 */
@Component
public class FieldCrypto {
    private static final byte VERSION = 1;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey kek;
    private final SecretKey platformKey;
    private final JdbcClient jdbc;
    private final PlatformTx platformTx;
    private final Clock clock;
    private final Map<UUID, SecretKey> dataKeys = new ConcurrentHashMap<>();

    public FieldCrypto(@Value("${kawan.crypto.kek}") String kekBase64, JdbcClient jdbc, PlatformTx platformTx, Clock clock) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(Objects.requireNonNull(kekBase64).trim());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalStateException("kawan.crypto.kek must be Base64 of 32 bytes");
        }
        if (raw.length != 32) throw new IllegalStateException("kawan.crypto.kek must be Base64 of 32 bytes");
        this.kek = new SecretKeySpec(raw, "AES");
        this.platformKey = new SecretKeySpec(derive(raw, "kawan-platform-secrets-v1"), "AES");
        this.jdbc = jdbc;
        this.platformTx = platformTx;
        this.clock = clock;
    }

    /** Encrypts {@code plaintext} with the tenant's data key; {@code aad} must be supplied again to decrypt. */
    public byte[] encrypt(UUID tenantId, byte[] plaintext, byte[] aad) {
        return seal(dataKey(tenantId), plaintext, aad);
    }

    public byte[] decrypt(UUID tenantId, byte[] ciphertext, byte[] aad) {
        return open(dataKey(tenantId), ciphertext, aad);
    }

    public byte[] encryptString(UUID tenantId, String plaintext, String aad) {
        return encrypt(tenantId, plaintext.getBytes(StandardCharsets.UTF_8), aad.getBytes(StandardCharsets.UTF_8));
    }

    public String decryptString(UUID tenantId, byte[] ciphertext, String aad) {
        return new String(decrypt(tenantId, ciphertext, aad.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8);
    }

    /** Associated data binding a value to its record and tenant: {@code "<tenantId>/<recordId>/<field>"}. */
    public static String aad(UUID tenantId, UUID recordId, String field) {
        return tenantId + "/" + recordId + "/" + field;
    }

    /** Encrypts a platform secret (no tenant), for example a TOTP secret. */
    public byte[] sealPlatform(byte[] plaintext, String aad) {
        return seal(platformKey, plaintext, aad.getBytes(StandardCharsets.UTF_8));
    }

    public byte[] openPlatform(byte[] ciphertext, String aad) {
        return open(platformKey, ciphertext, aad.getBytes(StandardCharsets.UTF_8));
    }

    /** Creates the tenant's data key if it does not exist yet (called when a tenant is created). */
    public void ensureDataKey(UUID tenantId) {
        dataKey(tenantId);
    }

    /** Destroys the tenant's data key: all its encrypted values become unreadable (crypto-shredding). */
    public void destroyDataKey(UUID tenantId) {
        platformTx.run(() -> jdbc.sql("delete from tenant_key where tenant_id = :t").param("t", tenantId).update());
        dataKeys.remove(tenantId);
    }

    private SecretKey dataKey(UUID tenantId) {
        Objects.requireNonNull(tenantId, "tenantId");
        return dataKeys.computeIfAbsent(tenantId, this::loadOrCreate);
    }

    private SecretKey loadOrCreate(UUID tenantId) {
        byte[] wrapped = platformTx.call(() -> {
            byte[] fresh = seal(kek, Tokens.randomBytes(32), wrapAad(tenantId));
            jdbc.sql("insert into tenant_key (tenant_id, wrapped_key, created_at) values (:t, :k, :at) on conflict (tenant_id) do nothing")
                .param("t", tenantId).param("k", fresh).param("at", OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC))
                .update();
            return jdbc.sql("select wrapped_key from tenant_key where tenant_id = :t").param("t", tenantId).query(byte[].class).single();
        });
        return new SecretKeySpec(open(kek, wrapped, wrapAad(tenantId)), "AES");
    }

    private static byte[] wrapAad(UUID tenantId) {
        return ("kawan-dek:" + tenantId).getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] seal(SecretKey key, byte[] plaintext, byte[] aad) {
        try {
            byte[] nonce = Tokens.randomBytes(NONCE_BYTES);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            if (aad != null) cipher.updateAAD(aad);
            byte[] ct = cipher.doFinal(plaintext);
            return ByteBuffer.allocate(1 + NONCE_BYTES + ct.length).put(VERSION).put(nonce).put(ct).array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("encryption failed");
        }
    }

    private static byte[] open(SecretKey key, byte[] sealed, byte[] aad) {
        if (sealed == null || sealed.length < 1 + NONCE_BYTES + TAG_BITS / 8 || sealed[0] != VERSION) {
            throw new IllegalStateException("decryption failed");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed, 1, NONCE_BYTES));
            if (aad != null) cipher.updateAAD(aad);
            return cipher.doFinal(sealed, 1 + NONCE_BYTES, sealed.length - 1 - NONCE_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("decryption failed");
        }
    }

    private static byte[] derive(byte[] key, String label) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(label.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("key derivation failed");
        }
    }
}
