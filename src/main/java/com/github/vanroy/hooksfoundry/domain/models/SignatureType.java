package com.github.vanroy.hooksfoundry.domain.models;

/**
 * Standard Webhooks signature schemes.
 */
public enum SignatureType {
    /** HMAC-SHA256 with a shared {@code whsec_} secret; signature identifier {@code v1}. */
    SYMMETRIC,
    /** Ed25519 over SHA-256 of the content; {@code whsk_} private / {@code whpk_} public key; identifier {@code v2a}. */
    ASYMMETRIC
}
