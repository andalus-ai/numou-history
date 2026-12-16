package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.spi.HistoricalClaimQueryHit;
import java.util.List;
import java.util.Objects;

/** Transport-ready query page with an opaque authenticated continuation token. */
public record HistoricalClaimQueryTokenPage(List<HistoricalClaimQueryHit> items, String nextCursorToken) {
    public HistoricalClaimQueryTokenPage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
        if (nextCursorToken != null && nextCursorToken.isBlank()) {
            throw new IllegalArgumentException("nextCursorToken must be null or non-blank");
        }
    }
}
