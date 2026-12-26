package tech.kayys.numou.history.source.spi;

import java.util.List;
import java.util.UUID;

/** Tenant-scoped, deterministic claim search persistence contract. */
public interface HistoricalClaimQueryRepository {
    /** Implementations return at most query.limit() + 1 rows to signal another page. */
    List<HistoricalClaimQueryHit> search(UUID tenantId, HistoricalClaimQuery query);
}
