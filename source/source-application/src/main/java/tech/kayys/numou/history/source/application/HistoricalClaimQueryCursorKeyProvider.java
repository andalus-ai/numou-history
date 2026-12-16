package tech.kayys.numou.history.source.application;

import java.util.Arrays;
import java.util.Objects;

/** Supplies rotating HMAC keys from the host secret manager, never from the database. */
public interface HistoricalClaimQueryCursorKeyProvider {
    SigningKey currentKey();
    SigningKey findVerificationKey(String keyId);

    record SigningKey(String keyId, byte[] secret) {
        public SigningKey {
            Objects.requireNonNull(keyId, "keyId");
            if (keyId.isBlank() || keyId.length() > 64) throw new IllegalArgumentException("keyId must be 1..64 characters");
            Objects.requireNonNull(secret, "secret");
            if (secret.length < 32) throw new IllegalArgumentException("cursor HMAC keys must contain at least 256 bits");
            secret = Arrays.copyOf(secret, secret.length);
        }
        @Override public byte[] secret() { return Arrays.copyOf(secret, secret.length); }
    }
}
