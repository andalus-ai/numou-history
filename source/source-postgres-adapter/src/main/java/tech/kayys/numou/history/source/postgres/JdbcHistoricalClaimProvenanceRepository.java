package tech.kayys.numou.history.source.postgres;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.*;
import javax.sql.DataSource;
import java.sql.*;
import java.util.*;

/** Resolves evidence to the exact immutable source edition and claim-revision review. */
public final class JdbcHistoricalClaimProvenanceRepository implements HistoricalClaimProvenanceRepository {
    private final DataSource dataSource;
    public JdbcHistoricalClaimProvenanceRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override public List<HistoricalClaimEvidenceProvenance> findEvidenceProvenance(
            UUID tenantId, HistoricalClaimId claimId, long claimRevision, int limit) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(claimId, "claimId");
        if (claimRevision < 1) throw new IllegalArgumentException("claimRevision must be positive");
        if (limit < 1 || limit > 101) throw new IllegalArgumentException("limit must be between 1 and 101");
        String sql = """
            select e.evidence_id,e.claim_id,e.source_id,e.source_revision,e.relation,e.locator_type,
                   e.locator,e.excerpt,e.recorded_at,
                   s.kind,s.status,s.title,s.subtitle,s.description,s.canonical_uri,s.publisher,
                   s.publication_date_text,s.language_tag,s.created_at,s.updated_at,
                   r.review_id,r.decision,r.rationale,r.reviewer_ref,r.reviewed_at
              from historical_claim_evidence e
              join historical_source_revision s
                on s.tenant_id=e.tenant_id and s.source_id=e.source_id and s.revision=e.source_revision
              left join lateral (
                  select x.review_id,x.decision,x.rationale,x.reviewer_ref,x.reviewed_at
                    from historical_claim_evidence_review x
                   where x.tenant_id=e.tenant_id and x.evidence_id=e.evidence_id
                     and x.claim_id=e.claim_id and x.claim_revision=?
                   order by x.review_sequence desc
                   limit 1
              ) r on true
             where e.tenant_id=? and e.claim_id=?
             order by e.recorded_at,e.evidence_id
             limit ?
            """;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setReadOnly(true);
            try (PreparedStatement tenant = connection.prepareStatement(
                    "select set_config('numou.tenant_id', ?, true)")) {
                tenant.setString(1, tenantId.toString());
                tenant.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, claimRevision);
                statement.setObject(2, tenantId);
                statement.setObject(3, claimId.value());
                statement.setInt(4, limit);
                try (ResultSet rs = statement.executeQuery()) {
                    List<HistoricalClaimEvidenceProvenance> result = new ArrayList<>();
                    while (rs.next()) result.add(map(rs, claimRevision));
                    connection.commit();
                    return List.copyOf(result);
                }
            } catch (SQLException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Historical claim provenance query failed", failure);
        }
    }

    private static HistoricalClaimEvidenceProvenance map(ResultSet rs, long claimRevision) throws SQLException {
        UUID evidenceId = rs.getObject(1, UUID.class);
        HistoricalClaimId claimId = new HistoricalClaimId(rs.getObject(2, UUID.class));
        HistoricalSourceId sourceId = new HistoricalSourceId(rs.getObject(3, UUID.class));
        ClaimEvidence evidence = new ClaimEvidence(evidenceId, claimId, sourceId, rs.getLong(4),
                EvidenceRelation.valueOf(rs.getString(5)), EvidenceLocatorType.valueOf(rs.getString(6)),
                rs.getString(7), rs.getString(8), rs.getTimestamp(9).toInstant());
        HistoricalSource source = new HistoricalSource(sourceId,
                HistoricalSourceKind.valueOf(rs.getString(10)), rs.getString(12), rs.getString(13),
                rs.getString(14), rs.getString(15), rs.getString(16), rs.getString(17),
                rs.getString(18), rs.getTimestamp(19).toInstant(), rs.getTimestamp(20).toInstant(),
                evidence.sourceRevision(), HistoricalSourceStatus.valueOf(rs.getString(11)));
        ClaimEvidenceReview review = null;
        UUID reviewId = rs.getObject(21, UUID.class);
        if (reviewId != null) {
            review = new ClaimEvidenceReview(reviewId, evidenceId, claimId,
                    // The lateral join is scoped to the selected revision.
                    claimRevision, EvidenceReviewDecision.valueOf(rs.getString(22)),
                    rs.getString(23), rs.getString(24), rs.getTimestamp(25).toInstant());
        }
        return new HistoricalClaimEvidenceProvenance(evidence, source, review);
    }
}
