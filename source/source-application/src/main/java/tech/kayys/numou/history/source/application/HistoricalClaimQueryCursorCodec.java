package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.spi.HistoricalClaimQuery;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Versioned, tenant- and filter-bound continuation tokens. Key material is supplied by
 * the host (for example a secret manager); old key IDs remain verifiable during rotation.
 */
public final class HistoricalClaimQueryCursorCodec {
    private static final int MAGIC = 0x4E484351; // NH CQ
    private static final int VERSION = 1;
    private static final int MAC_BYTES = 32;
    private static final int MAX_TOKEN_LENGTH = 2048;
    private static final long FUTURE_CLOCK_SKEW_SECONDS = 60;

    private final HistoricalClaimQueryCursorKeyProvider keys;
    private final Clock clock;
    private final Duration lifetime;

    public HistoricalClaimQueryCursorCodec(HistoricalClaimQueryCursorKeyProvider keys, Clock clock, Duration lifetime) {
        this.keys = Objects.requireNonNull(keys, "keys");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.lifetime = Objects.requireNonNull(lifetime, "lifetime");
        if (lifetime.compareTo(Duration.ofSeconds(1)) < 0 || lifetime.compareTo(Duration.ofDays(7)) > 0)
            throw new IllegalArgumentException("cursor lifetime must be between 1 second and 7 days");
    }

    public String encode(UUID tenantId, HistoricalClaimQuery query, HistoricalClaimQuery.Cursor cursor) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(cursor, "cursor");
        var key = Objects.requireNonNull(keys.currentKey(), "current cursor signing key");
        Instant issued = clock.instant();
        Instant expires = issued.plus(lifetime);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                out.writeInt(MAGIC);
                out.writeByte(VERSION);
                out.writeUTF(key.keyId());
                writeUuid(out, tenantId);
                out.write(filterFingerprint(query));
                out.writeLong(cursor.recordedAt().getEpochSecond());
                out.writeInt(cursor.recordedAt().getNano());
                writeUuid(out, cursor.claimId());
                out.writeLong(cursor.snapshotSequence());
                out.writeLong(issued.getEpochSecond());
                out.writeLong(expires.getEpochSecond());
            }
            byte[] payload = bytes.toByteArray();
            byte[] signature = hmac(key.secret(), payload);
            ByteArrayOutputStream token = new ByteArrayOutputStream(payload.length + signature.length);
            token.write(payload);
            token.write(signature);
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(token.toByteArray());
            if (encoded.length() > MAX_TOKEN_LENGTH) throw new IllegalStateException("encoded cursor exceeds size limit");
            return encoded;
        } catch (IOException impossible) {
            throw new IllegalStateException("Could not encode query cursor", impossible);
        }
    }

    public HistoricalClaimQuery.Cursor decode(UUID expectedTenant, HistoricalClaimQuery query, String token) {
        Objects.requireNonNull(expectedTenant, "expectedTenant");
        Objects.requireNonNull(query, "query");
        if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH)
            throw invalid("missing or oversized cursor");
        final byte[] all;
        try {
            all = Base64.getUrlDecoder().decode(token);
            if (!Base64.getUrlEncoder().withoutPadding().encodeToString(all).equals(token))
                throw invalid("non-canonical cursor encoding");
        } catch (IllegalArgumentException malformed) {
            throw invalid("malformed cursor");
        }
        if (all.length <= MAC_BYTES) throw invalid("truncated cursor");
        byte[] payload = java.util.Arrays.copyOf(all, all.length - MAC_BYTES);
        byte[] suppliedMac = java.util.Arrays.copyOfRange(all, all.length - MAC_BYTES, all.length);
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload))) {
            if (in.readInt() != MAGIC || in.readUnsignedByte() != VERSION) throw invalid("unsupported cursor format");
            String keyId = in.readUTF();
            if (keyId.isBlank() || keyId.length() > 64) throw invalid("invalid cursor key identifier");
            var key = keys.findVerificationKey(keyId);
            if (key == null || !key.keyId().equals(keyId)) throw invalid("unknown cursor signing key");
            if (!MessageDigest.isEqual(hmac(key.secret(), payload), suppliedMac)) throw invalid("invalid cursor signature");
            UUID tenant = readUuid(in);
            byte[] fingerprint = in.readNBytes(32);
            if (fingerprint.length != 32) throw invalid("truncated cursor fingerprint");
            if (!tenant.equals(expectedTenant)) throw invalid("cursor tenant mismatch");
            if (!MessageDigest.isEqual(fingerprint, filterFingerprint(query))) throw invalid("cursor query mismatch");
            Instant recordedAt = Instant.ofEpochSecond(in.readLong(), in.readInt());
            UUID claimId = readUuid(in);
            long snapshot = in.readLong();
            long issued = in.readLong();
            long expires = in.readLong();
            if (in.available() != 0 || snapshot < 1 || expires <= issued
                    || expires - issued > lifetime.getSeconds()) throw invalid("invalid cursor payload");
            Instant now = clock.instant();
            if (issued > now.plusSeconds(FUTURE_CLOCK_SKEW_SECONDS).getEpochSecond()) throw invalid("cursor issued in the future");
            if (now.getEpochSecond() >= expires) throw invalid("cursor expired");
            return new HistoricalClaimQuery.Cursor(recordedAt, claimId, snapshot);
        } catch (EOFException malformed) {
            throw invalid("truncated cursor");
        } catch (IOException malformed) {
            throw invalid("malformed cursor");
        }
    }

    private static byte[] filterFingerprint(HistoricalClaimQuery q) {
        String canonical = field(q.text()) + field(q.subjectKind()) + field(q.subjectId())
                + field(q.predicateCode()) + field(q.status() == null ? null : q.status().name())
                + field(q.recordedAtOrBefore() == null ? null : q.recordedAtOrBefore().toString())
                + field(q.validAt() == null ? null : q.validAt().toString())
                + q.limit();
        try { return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static String field(String value) {
        return value == null ? "-1:" : value.length() + ":" + value;
    }
    private static void writeUuid(DataOutputStream out, UUID value) throws IOException {
        out.writeLong(value.getMostSignificantBits()); out.writeLong(value.getLeastSignificantBits());
    }
    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }
    private static byte[] hmac(byte[] secret, byte[] payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(payload);
        } catch (Exception failure) {
            throw new IllegalStateException("Could not authenticate query cursor", failure);
        }
    }
    private static IllegalArgumentException invalid(String reason) {
        return new IllegalArgumentException("Invalid historical query cursor: " + reason);
    }
}
