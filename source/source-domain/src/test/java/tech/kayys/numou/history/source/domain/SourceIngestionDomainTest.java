package tech.kayys.numou.history.source.domain;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

class SourceIngestionDomainTest {
    private static final Instant NOW = Instant.parse("2026-11-18T00:00:00Z");
    private static final String HASH = "A".repeat(64);

    @Test
    void requestKeepsImmutableDocumentReferenceAndNormalizesChecksum() {
        var request = SourceIngestionRequest.create(
                HistoricalSourceId.generate(), "ingestion:archive:7",
                "document://archive/7/version/3", HASH, "Application/PDF",
                "ocr-engine", "5.4", "config:sha256:abc", "actor:researcher", NOW);

        assertEquals("document://archive/7/version/3", request.originalDocumentRef());
        assertEquals("a".repeat(64), request.originalSha256());
        assertEquals("application/pdf", request.mediaType());
        assertEquals("ingestion:archive:7", request.idempotencyKey());
        assertThrows(IllegalArgumentException.class, () -> SourceIngestionRequest.create(
                request.sourceId(), "ingestion:bad", request.originalDocumentRef(),
                "not-a-checksum", "application/pdf", "ocr-engine", "5.4",
                "config:sha256:abc", "actor:researcher", NOW));
    }

    @Test
    void extractionArtifactRequiresVersionedOutputAndValidChecksums() {
        var request = SourceIngestionRequest.create(
                HistoricalSourceId.generate(), "ingestion:archive:8",
                "document://archive/8/version/1", HASH, "application/pdf",
                "ocr-engine", "5.4", "config:sha256:def", "actor:researcher", NOW);
        var artifact = SourceExtractionArtifact.create(
                request.id(), request.sourceId(), 1, SourceExtractionStatus.SUCCEEDED,
                "document://derived/8/version/1", "b".repeat(64), "text/plain",
                "id-ID", "page:4", null, null, NOW, NOW.plusSeconds(2));

        assertEquals(request.id(), artifact.requestId());
        assertEquals(request.sourceId(), artifact.sourceId());
        assertEquals("b".repeat(64), artifact.extractedSha256());
        assertEquals("document://derived/8/version/1", artifact.extractedDocumentRef());
        assertThrows(IllegalArgumentException.class, () -> SourceExtractionArtifact.create(
                request.id(), request.sourceId(), 2, SourceExtractionStatus.SUCCEEDED,
                "document://derived/8/version/2", "bad", "text/plain",
                "id-ID", "page:4", null, null, NOW, NOW.plusSeconds(2)));
    }

    @Test
    void failedExtractionRequiresFailureCodeAndCannotPublishContent() {
        var request = SourceIngestionRequest.create(
                HistoricalSourceId.generate(), "ingestion:archive:9",
                "document://archive/9/version/1", HASH, "application/pdf",
                "ocr-engine", "5.4", "config:sha256:ghi", "actor:researcher", NOW);
        assertThrows(IllegalArgumentException.class, () -> SourceExtractionArtifact.create(
                request.id(), request.sourceId(), 1, SourceExtractionStatus.FAILED,
                null, null, null, null, null, null, "OCR failed", NOW, NOW.plusSeconds(1)));
    }
}
