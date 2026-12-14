package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.spi.HistoricalClaimQuery;
import tech.kayys.numou.history.source.spi.HistoricalClaimQueryHit;
import java.util.List;
import java.util.Objects;

/** Immutable page; nextCursor is present only when another page is available. */
public record HistoricalClaimQueryPage(List<HistoricalClaimQueryHit> items, HistoricalClaimQuery.Cursor nextCursor) {
    public HistoricalClaimQueryPage {
        items = List.copyOf(Objects.requireNonNull(items, "items"));
    }
}
