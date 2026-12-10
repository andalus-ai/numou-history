package tech.kayys.numou.history.source.postgres;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.SourceIngestionRepository;

import javax.sql.DataSource;
import java.sql.*;
import java.util.*;

/** PostgreSQL persistence for idempotent ingestion requests and immutable extraction attempts. */
public final class JdbcSourceIngestionRepository implements SourceIngestionRepository {
    private final DataSource dataSource;

    public JdbcSourceIngestionRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public Optional<SourceIngestionRequest> findRequestByIdempotencyKey(
            UUID tenantId, HistoricalSourceId sourceId, String idempotencyKey) {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        return read(tenantId, connection -> {
            String sql = "select ingestion_id,source_id,idempotency_key,original_document_ref,original_sha256,"
                    + "media_type,extractor_id,extractor_version,configuration_fingerprint,requested_by,requested_at "
                    + "from historical_source_ingestion where tenant_id=? and source_id=? and idempotency_key=?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, tenantId);
                statement.setObject(2, sourceId.value());
                statement.setString(3, idempotencyKey);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(mapRequest(result)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public boolean appendRequest(UUID tenantId, SourceIngestionRequest request) {
        Objects.requireNonNull(request, "request");
        return write(tenantId, connection -> {
            String sql = "insert into historical_source_ingestion "
                    + "(tenant_id,ingestion_id,source_id,idempotency_key,original_document_ref,original_sha256,"
                    + "media_type,extractor_id,extractor_version,configuration_fingerprint,requested_by,requested_at) "
                    + "values (?,?,?,?,?,?,?,?,?,?,?,?)";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, tenantId);
                statement.setObject(2, request.id());
                statement.setObject(3, request.sourceId().value());
                statement.setString(4, request.idempotencyKey());
                statement.setString(5, request.originalDocumentRef());
                statement.setString(6, request.originalSha256());
                statement.setString(7, request.mediaType());
                statement.setString(8, request.extractorId());
                statement.setString(9, request.extractorVersion());
                statement.setString(10, request.configurationFingerprint());
                statement.setString(11, request.requestedBy());
                statement.setTimestamp(12, Timestamp.from(request.requestedAt()));
                statement.executeUpdate();
                return true;
            }
        });
    }

    @Override
    public Optional<SourceIngestionRequest> findRequest(UUID tenantId, UUID requestId) {
        Objects.requireNonNull(requestId, "requestId");
        return read(tenantId, connection -> {
            String sql = "select ingestion_id,source_id,idempotency_key,original_document_ref,original_sha256,"
                    + "media_type,extractor_id,extractor_version,configuration_fingerprint,requested_by,requested_at "
                    + "from historical_source_ingestion where tenant_id=? and ingestion_id=? and idempotency_key is not null";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, tenantId);
                statement.setObject(2, requestId);
                try (ResultSet result = statement.executeQuery()) {
                    return result.next() ? Optional.of(mapRequest(result)) : Optional.empty();
                }
            }
        });
    }

    @Override
    public boolean appendExtraction(UUID tenantId, SourceExtractionArtifact artifact) {
        Objects.requireNonNull(artifact, "artifact");
        return write(tenantId, connection -> {
            try (PreparedStatement owner = connection.prepareStatement(
                    "select source_id from historical_source_ingestion where tenant_id=? and ingestion_id=? for share")) {
                owner.setObject(1, tenantId);
                owner.setObject(2, artifact.requestId());
                try (ResultSet result = owner.executeQuery()) {
                    if (!result.next()) throw new IllegalArgumentException("Source ingestion request not found");
                    if (!artifact.sourceId().value().equals(result.getObject(1, UUID.class)))
                        throw new IllegalArgumentException("Extraction source does not match its ingestion request");
                }
            }
            String sql = "insert into historical_source_extraction "
                    + "(tenant_id,extraction_id,ingestion_id,attempt,status,extracted_document_ref,extracted_sha256,"
                    + "extracted_media_type,language_tag,locator,failure_code,failure_detail,started_at,completed_at) "
                    + "values (?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, tenantId);
                statement.setObject(2, artifact.id());
                statement.setObject(3, artifact.requestId());
                statement.setInt(4, artifact.attempt());
                statement.setString(5, artifact.status().name());
                statement.setString(6, artifact.extractedDocumentRef());
                statement.setString(7, artifact.extractedSha256());
                statement.setString(8, artifact.extractedMediaType());
                statement.setString(9, artifact.languageTag());
                statement.setString(10, artifact.locator());
                statement.setString(11, artifact.failureCode());
                statement.setString(12, artifact.failureDetail());
                statement.setTimestamp(13, Timestamp.from(artifact.startedAt()));
                statement.setTimestamp(14, Timestamp.from(artifact.completedAt()));
                statement.executeUpdate();
                return true;
            }
        });
    }

    @Override
    public List<SourceExtractionArtifact> listExtractions(UUID tenantId, UUID requestId, int limit) {
        checkLimit(limit);
        Objects.requireNonNull(requestId, "requestId");
        return read(tenantId, connection -> {
            String sql = "select e.extraction_id,e.ingestion_id,i.source_id,e.attempt,e.status,"
                    + "e.extracted_document_ref,e.extracted_sha256,e.extracted_media_type,e.language_tag,"
                    + "e.locator,e.failure_code,e.failure_detail,e.started_at,e.completed_at "
                    + "from historical_source_extraction e join historical_source_ingestion i "
                    + "on i.tenant_id=e.tenant_id and i.ingestion_id=e.ingestion_id "
                    + "where e.tenant_id=? and e.ingestion_id=? and e.attempt is not null "
                    + "order by e.attempt,e.extraction_id limit ?";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setObject(1, tenantId);
                statement.setObject(2, requestId);
                statement.setInt(3, limit);
                try (ResultSet result = statement.executeQuery()) {
                    List<SourceExtractionArtifact> artifacts = new ArrayList<>();
                    while (result.next()) artifacts.add(mapExtraction(result));
                    return List.copyOf(artifacts);
                }
            }
        });
    }

    private static SourceIngestionRequest mapRequest(ResultSet result) throws SQLException {
        return new SourceIngestionRequest(
                result.getObject(1, UUID.class),
                new HistoricalSourceId(result.getObject(2, UUID.class)),
                result.getString(3), result.getString(4), result.getString(5),
                result.getString(6), result.getString(7), result.getString(8),
                result.getString(9), result.getString(10), result.getTimestamp(11).toInstant());
    }

    private static SourceExtractionArtifact mapExtraction(ResultSet result) throws SQLException {
        return new SourceExtractionArtifact(
                result.getObject(1, UUID.class),
                result.getObject(2, UUID.class),
                new HistoricalSourceId(result.getObject(3, UUID.class)),
                result.getInt(4),
                SourceExtractionStatus.valueOf(result.getString(5)),
                result.getString(6), result.getString(7), result.getString(8),
                result.getString(9), result.getString(10), result.getString(11), result.getString(12),
                result.getTimestamp(13).toInstant(), result.getTimestamp(14).toInstant());
    }

    private static void checkLimit(int limit) {
        if (limit < 1 || limit > 200) throw new IllegalArgumentException("limit must be between 1 and 200");
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T read(UUID tenantId, SqlWork<T> work) {
        return execute(tenantId, work, true);
    }

    private boolean write(UUID tenantId, SqlWork<Boolean> work) {
        try {
            return execute(tenantId, work, false);
        } catch (IllegalStateException failure) {
            if (failure.getCause() instanceof SQLException sql && "23505".equals(sql.getSQLState())) return false;
            throw failure;
        }
    }

    private <T> T execute(UUID tenantId, SqlWork<T> work, boolean readOnly) {
        Objects.requireNonNull(tenantId, "tenantId");
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setReadOnly(readOnly);
            try (PreparedStatement tenantSetting = connection.prepareStatement(
                    "select set_config('numou.tenant_id', ?, true)")) {
                tenantSetting.setString(1, tenantId.toString());
                tenantSetting.execute();
            }
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (SQLException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Source ingestion persistence failed", failure);
        }
    }
}
