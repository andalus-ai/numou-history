package tech.kayys.numou.history.source.application;

import org.junit.jupiter.api.Test;
import tech.kayys.numou.history.source.spi.HistoricalClaimQuery;
import java.time.*;
import java.util.Map;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalClaimQueryCursorCodecTest {
    private static final UUID TENANT = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CLAIM = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final Instant NOW = Instant.parse("2026-12-16T00:00:00Z");
    private static final byte[] SECRET = new byte[32];

    @Test void roundTripsTenantAndFilterBoundCursor() {
        var codec = codec(Clock.fixed(NOW, ZoneOffset.UTC), "k1", SECRET);
        var query = query("archive", 20);
        var cursor = new HistoricalClaimQuery.Cursor(NOW.minusSeconds(60), CLAIM, 900);
        String token = codec.encode(TENANT, query, cursor);
        assertEquals(cursor, codec.decode(TENANT, query, token));
    }

    @Test void rejectsCrossTenantAndChangedFilters() {
        var codec = codec(Clock.fixed(NOW, ZoneOffset.UTC), "k1", SECRET);
        var query = query("archive", 20);
        String token = codec.encode(TENANT, query,
                new HistoricalClaimQuery.Cursor(NOW, CLAIM, 900));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(UUID.randomUUID(), query, token));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(TENANT, query("different", 20), token));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(TENANT, query("archive", 10), token));
    }

    @Test void rejectsTamperedExpiredAndMalformedTokens() {
        var codec = codec(Clock.fixed(NOW, ZoneOffset.UTC), "k1", SECRET);
        var query = query("archive", 20);
        String token = codec.encode(TENANT, query,
                new HistoricalClaimQuery.Cursor(NOW, CLAIM, 900));
        char replacement = token.charAt(token.length() - 1) == 'A' ? 'B' : 'A';
        String tampered = token.substring(0, token.length() - 1) + replacement;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(TENANT, query, tampered));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(TENANT, query, "not-a-token"));

        var expired = codec(Clock.fixed(NOW.plus(Duration.ofHours(2)), ZoneOffset.UTC), "k1", SECRET);
        assertThrows(IllegalArgumentException.class, () -> expired.decode(TENANT, query, token));
    }

    @Test void acceptsPreviousKeyDuringRotationAndRejectsUnknownKey() {
        byte[] previous = new byte[32]; previous[0] = 7;
        byte[] current = new byte[32]; current[0] = 9;
        var oldCodec = codec(Clock.fixed(NOW, ZoneOffset.UTC), "old", previous);
        String token = oldCodec.encode(TENANT, query("archive", 20),
                new HistoricalClaimQuery.Cursor(NOW, CLAIM, 900));
        var rotating = new HistoricalClaimQueryCursorCodec(new HistoricalClaimQueryCursorKeyProvider() {
            public SigningKey currentKey() { return new SigningKey("new", current); }
            public SigningKey findVerificationKey(String id) {
                return "old".equals(id) ? new SigningKey("old", previous) : null;
            }
        }, Clock.fixed(NOW.plusSeconds(1), ZoneOffset.UTC), Duration.ofHours(1));
        assertEquals(900, rotating.decode(TENANT, query("archive", 20), token).snapshotSequence());
    }

    @Test void rejectsWeakSigningKeysAndInvalidLifetime() {
        assertThrows(IllegalArgumentException.class, () -> new HistoricalClaimQueryCursorKeyProvider.SigningKey("weak", new byte[16]));
        assertThrows(IllegalArgumentException.class, () -> new HistoricalClaimQueryCursorCodec(
                provider("k1", SECRET), Clock.systemUTC(), Duration.ofDays(8)));
    }

    private static HistoricalClaimQueryCursorCodec codec(Clock clock, String keyId, byte[] secret) {
        return new HistoricalClaimQueryCursorCodec(provider(keyId, secret), clock, Duration.ofHours(1));
    }
    private static HistoricalClaimQueryCursorKeyProvider provider(String keyId, byte[] secret) {
        return new HistoricalClaimQueryCursorKeyProvider() {
            public SigningKey currentKey() { return new SigningKey(keyId, secret); }
            public SigningKey findVerificationKey(String id) {
                return keyId.equals(id) ? new SigningKey(keyId, secret) : null;
            }
        };
    }
    private static HistoricalClaimQuery query(String text, int limit) {
        return new HistoricalClaimQuery(text, null, null, null, null, null, null, null, limit);
    }
}
