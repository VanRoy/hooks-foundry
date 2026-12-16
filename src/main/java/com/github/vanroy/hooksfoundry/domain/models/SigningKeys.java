package com.github.vanroy.hooksfoundry.domain.models;

import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidSigningKeyException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * Standard Webhooks key serialization and signature primitives.
 * <ul>
 *   <li>Symmetric: {@code whsec_<base64>}, 24 to 64 random bytes, HMAC-SHA256 over the content.</li>
 *   <li>Asymmetric: Ed25519; {@code whsk_<base64 32-byte seed>} / {@code whpk_<base64 32-byte public key>},
 *       pure Ed25519 over the raw SHA-256 digest of the content.</li>
 * </ul>
 */
public final class SigningKeys {

    public static final String SYMMETRIC_PREFIX = "whsec_";
    public static final String PRIVATE_KEY_PREFIX = "whsk_";
    public static final String PUBLIC_KEY_PREFIX = "whpk_";

    static final int MIN_SYMMETRIC_BYTES = 24;
    static final int MAX_SYMMETRIC_BYTES = 64;
    private static final int GENERATED_SYMMETRIC_BYTES = 32;
    private static final int ED25519_KEY_BYTES = 32;

    // DER prefixes turning a raw Ed25519 key into the encodings the JDK KeyFactory understands (RFC 8410)
    private static final byte[] PKCS8_ED25519_PREFIX = hex("302e020100300506032b657004220420");
    private static final byte[] X509_ED25519_PREFIX = hex("302a300506032b6570032100");

    private static final SecureRandom RANDOM = new SecureRandom();

    private SigningKeys() {
    }

    // ---- generation ----

    public static String generateSymmetricSecret() {
        byte[] secret = new byte[GENERATED_SYMMETRIC_BYTES];
        RANDOM.nextBytes(secret);
        return SYMMETRIC_PREFIX + base64(secret);
    }

    /** @return {@code [whsk_..., whpk_...]} */
    public static String[] generateKeyPair() {
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            byte[] seed = tail(pair.getPrivate().getEncoded(), PKCS8_ED25519_PREFIX.length);
            byte[] publicKey = tail(pair.getPublic().getEncoded(), X509_ED25519_PREFIX.length);
            return new String[]{PRIVATE_KEY_PREFIX + base64(seed), PUBLIC_KEY_PREFIX + base64(publicKey)};
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 is not available", e);
        }
    }

    // ---- validation / decoding ----

    public static byte[] decodeSymmetricSecret(String secret) {
        byte[] key = decode(secret, SYMMETRIC_PREFIX);
        if (key.length < MIN_SYMMETRIC_BYTES || key.length > MAX_SYMMETRIC_BYTES) {
            throw new InvalidSigningKeyException("A " + SYMMETRIC_PREFIX + " secret must decode to "
                    + MIN_SYMMETRIC_BYTES + " to " + MAX_SYMMETRIC_BYTES + " bytes, got " + key.length);
        }
        return key;
    }

    static byte[] decodePrivateKey(String privateKey) {
        return requireLength(decode(privateKey, PRIVATE_KEY_PREFIX), PRIVATE_KEY_PREFIX);
    }

    static byte[] decodePublicKey(String publicKey) {
        return requireLength(decode(publicKey, PUBLIC_KEY_PREFIX), PUBLIC_KEY_PREFIX);
    }

    // ---- signing / verification ----

    /** @return base64 HMAC-SHA256 of {@code content} */
    static String hmac(String secret, String content) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(decodeSymmetricSecret(secret), "HmacSHA256"));
            return base64(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to sign with HMAC-SHA256", e);
        }
    }

    /** @return base64 Ed25519 signature of SHA-256({@code content}) */
    static String ed25519(String privateKey, String content) {
        try {
            PrivateKey key = KeyFactory.getInstance("Ed25519")
                    .generatePrivate(new PKCS8EncodedKeySpec(concat(PKCS8_ED25519_PREFIX, decodePrivateKey(privateKey))));
            java.security.Signature signer = java.security.Signature.getInstance("Ed25519");
            signer.initSign(key);
            signer.update(sha256(content));
            return base64(signer.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to sign with Ed25519", e);
        }
    }

    /** Consumer-side check, used to make sure a generated key pair matches. */
    static boolean verifyEd25519(String publicKey, String content, String signature) {
        try {
            PublicKey key = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(concat(X509_ED25519_PREFIX, decodePublicKey(publicKey))));
            java.security.Signature verifier = java.security.Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(sha256(content));
            return verifier.verify(Base64.getDecoder().decode(signature));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    // ---- helpers ----

    private static byte[] decode(String value, String prefix) {
        if (!value.startsWith(prefix)) {
            throw new InvalidSigningKeyException("Key must start with " + prefix);
        }
        try {
            return Base64.getDecoder().decode(value.substring(prefix.length()));
        } catch (IllegalArgumentException e) {
            throw new InvalidSigningKeyException("Key after " + prefix + " is not valid base64");
        }
    }

    private static byte[] requireLength(byte[] key, String prefix) {
        if (key.length != ED25519_KEY_BYTES) {
            throw new InvalidSigningKeyException("A " + prefix + " key must decode to "
                    + ED25519_KEY_BYTES + " bytes, got " + key.length);
        }
        return key;
    }

    private static byte[] sha256(String content) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private static byte[] tail(byte[] encoded, int prefixLength) {
        if (encoded.length != prefixLength + ED25519_KEY_BYTES) {
            throw new IllegalStateException("Unexpected Ed25519 key encoding of " + encoded.length + " bytes");
        }
        return Arrays.copyOfRange(encoded, prefixLength, encoded.length);
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] result = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, result, a.length, b.length);
        return result;
    }

    private static byte[] hex(String value) {
        return java.util.HexFormat.of().parseHex(value);
    }
}
