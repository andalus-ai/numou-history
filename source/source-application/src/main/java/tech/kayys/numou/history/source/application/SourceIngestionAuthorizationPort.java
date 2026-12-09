package tech.kayys.numou.history.source.application;

import tech.kayys.numou.history.source.domain.HistoricalSourceId;
import java.util.UUID;

/** Host-owned authorization for ingestion requests and access to their extraction provenance. */
public interface SourceIngestionAuthorizationPort {
    void requireCanIngestSource(UUID tenantId, HistoricalSourceId sourceId, String actorRef);
    void requireCanReadSourceIngestion(UUID tenantId, HistoricalSourceId sourceId);
}
