package tech.kayys.numou.history.source.postgres;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.*;
import javax.sql.DataSource;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/**
 * Runs the complete historical query read on one PostgreSQL REPEATABLE READ snapshot.
 * The same connection and transaction are used for claim selection and provenance hydration.
 */
public final class JdbcHistoricalClaimQueryReadUnitOfWork implements HistoricalClaimQueryReadUnitOfWork {
    private final DataSource dataSource;

    public JdbcHistoricalClaimQueryReadUnitOfWork(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override
    public <T> T execute(UUID tenantId, java.util.function.Function<Session, T> work) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(work, "work");
        try (Connection connection = dataSource.getConnection()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setReadOnly(true);
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement tenant = connection.prepareStatement(
                        "select set_config('numou.tenant_id', ?, true)")) {
                    tenant.setString(1, tenantId.toString());
                    tenant.execute();
                }
                T result = work.apply(new JdbcSession(connection, tenantId));
                connection.commit();
                return result;
            } catch (RuntimeException | Error failure) {
                rollback(connection, failure);
                throw failure;
            } catch (SQLException failure) {
                rollback(connection, failure);
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Historical claim snapshot transaction failed", failure);
        }
    }

    private static void rollback(Connection connection, Throwable original) {
        try {
            connection.rollback();
        } catch (SQLException rollbackFailure) {
            original.addSuppressed(rollbackFailure);
        }
    }

    private static final class JdbcSession implements Session {
        private static final int MAX_EVIDENCE_LIMIT = 101;
        private final Connection connection;
        private final UUID tenantId;

        private JdbcSession(Connection connection, UUID tenantId) {
            this.connection = connection;
            this.tenantId = tenantId;
        }

        @Override
        public long highWaterMark() {
            try (PreparedStatement statement = connection.prepareStatement(
                    "select coalesce(max(record_sequence), 0) from historical_claim_revision where tenant_id=?")) {
                statement.setObject(1, tenantId);
                try (ResultSet rs = statement.executeQuery()) {
                    if (!rs.next()) throw new IllegalStateException("Could not read claim query snapshot watermark");
                    return rs.getLong(1);
                }
            } catch (SQLException failure) {
                throw new IllegalStateException("Historical claim snapshot watermark lookup failed", failure);
            }
        }

        @Override
        public List<HistoricalClaimQueryHit> search(HistoricalClaimQuery query, long snapshotSequence) {
            Objects.requireNonNull(query, "query");
            if (snapshotSequence < 1) return List.of();
            StringBuilder sql = new StringBuilder("""
                select c.claim_id,c.subject_kind,c.subject_id,c.created_at,
                       r.revision,r.statement,r.status,r.change_reason,r.actor_ref,r.recorded_at,r.superseded_by_claim_id
                  from historical_claim c
                  join lateral (
                      select x.claim_id,x.revision,x.statement,x.status,x.change_reason,x.actor_ref,x.recorded_at,x.superseded_by_claim_id
                        from historical_claim_revision x
                       where x.tenant_id=c.tenant_id and x.claim_id=c.claim_id
                         and x.record_sequence <= ?
                """);
            List<Object> args = new ArrayList<>();
            args.add(snapshotSequence);
            if (query.recordedAtOrBefore() != null) {
                sql.append(" and x.recorded_at <= ?");
                args.add(Timestamp.from(query.recordedAtOrBefore()));
            }
            sql.append("""
                       order by x.record_sequence desc
                       limit 1
                  ) r on true
                 where c.tenant_id=?
                """);
            args.add(tenantId);
            if (query.subjectKind() != null) { sql.append(" and c.subject_kind=?"); args.add(query.subjectKind()); }
            if (query.subjectId() != null) { sql.append(" and c.subject_id=?"); args.add(query.subjectId()); }
            if (query.status() != null) { sql.append(" and r.status=?"); args.add(query.status().name()); }
            if (query.text() != null) {
                sql.append(" and r.statement ilike ?");
                args.add("%" + escapeLike(query.text()) + "%");
            }
            if (query.predicateCode() != null || query.validAt() != null) {
                sql.append("""
                     and exists (select 1 from historical_claim_assertion a
                                  where a.tenant_id=c.tenant_id and a.claim_id=c.claim_id
                                    and a.claim_revision=r.revision
                    """);
                if (query.predicateCode() != null) {
                    sql.append(" and a.predicate_code=?");
                    args.add(query.predicateCode());
                }
                if (query.validAt() != null) {
                    var date = query.validAt();
                    sql.append("""
                         and a.valid_from_year is not null and a.valid_from_calendar=?
                         and (a.valid_from_year < ? or (a.valid_from_year = ? and
                              (a.valid_from_precision='YEAR' or a.valid_from_month < ? or
                               (a.valid_from_month = ? and (a.valid_from_precision='MONTH' or a.valid_from_day <= ?)))))
                         and (a.valid_through_year > ? or (a.valid_through_year = ? and
                              (a.valid_through_precision='YEAR' or a.valid_through_month > ? or
                               (a.valid_through_month = ? and (a.valid_through_precision='MONTH' or a.valid_through_day >= ?)))))
                        """);
                    args.add(date.calendarSystem().value());
                    args.add(date.astronomicalYear()); args.add(date.astronomicalYear());
                    args.add(date.month()); args.add(date.month()); args.add(date.day());
                    args.add(date.astronomicalYear()); args.add(date.astronomicalYear());
                    args.add(date.month()); args.add(date.month()); args.add(date.day());
                }
                sql.append(")");
            }
            if (query.after() != null) {
                sql.append(" and (r.recorded_at < ? or (r.recorded_at = ? and c.claim_id < ?))");
                Timestamp cursorTime = Timestamp.from(query.after().recordedAt());
                args.add(cursorTime); args.add(cursorTime); args.add(query.after().claimId());
            }
            sql.append(" order by r.recorded_at desc,c.claim_id desc limit ?");
            args.add(query.limit() + 1);
            try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {
                for (int i = 0; i < args.size(); i++) statement.setObject(i + 1, args.get(i));
                try (ResultSet rs = statement.executeQuery()) {
                    List<HistoricalClaimQueryHit> hits = new ArrayList<>();
                    while (rs.next()) hits.add(mapHit(rs));
                    return List.copyOf(hits);
                }
            } catch (SQLException failure) {
                throw new IllegalStateException("Historical claim selection failed", failure);
            }
        }

        @Override
        public Map<HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>> findEvidenceProvenance(
                List<HistoricalClaimQueryHit> claims, int limitPerClaim) {
            Objects.requireNonNull(claims, "claims");
            if (claims.isEmpty()) return Map.of();
            if (claims.size() > 100) throw new IllegalArgumentException("claims must not exceed 100");
            if (limitPerClaim < 1 || limitPerClaim > MAX_EVIDENCE_LIMIT)
                throw new IllegalArgumentException("limitPerClaim must be between 1 and " + MAX_EVIDENCE_LIMIT);

            StringJoiner values = new StringJoiner(",");
            List<Object> args = new ArrayList<>();
            Set<HistoricalClaimId> uniqueClaims = new HashSet<>();
            for (HistoricalClaimQueryHit hit : claims) {
                Objects.requireNonNull(hit, "claim hit");
                HistoricalClaimId claimId = hit.claim().id();
                if (!uniqueClaims.add(claimId))
                    throw new IllegalArgumentException("claims must not contain duplicate identities");
                values.add("(?,?)");
                args.add(claimId.value());
                args.add(hit.revision().revision());
            }
            String sql = """
                with selected_claims(claim_id,claim_revision) as (values %s),
                ranked as (
                    select e.evidence_id,e.claim_id,e.source_id,e.source_revision,e.relation,e.locator_type,
                           e.locator,e.excerpt,e.recorded_at,
                           s.kind,s.status,s.title,s.subtitle,s.description,s.canonical_uri,s.publisher,
                           s.publication_date_text,s.language_tag,s.created_at,s.updated_at,
                           r.review_id,r.decision,r.rationale,r.reviewer_ref,r.reviewed_at,
                           sc.claim_revision,
                           row_number() over (partition by e.claim_id order by e.recorded_at,e.evidence_id) as evidence_rank
                      from selected_claims sc
                      join historical_claim_evidence e
                        on e.tenant_id=? and e.claim_id=sc.claim_id
                      join historical_source_revision s
                        on s.tenant_id=e.tenant_id and s.source_id=e.source_id and s.revision=e.source_revision
                      left join lateral (
                          select x.review_id,x.decision,x.rationale,x.reviewer_ref,x.reviewed_at
                            from historical_claim_evidence_review x
                           where x.tenant_id=e.tenant_id and x.evidence_id=e.evidence_id
                             and x.claim_id=e.claim_id and x.claim_revision=sc.claim_revision
                           order by x.review_sequence desc
                           limit 1
                      ) r on true
                )
                select evidence_id,claim_id,source_id,source_revision,relation,locator_type,
                       locator,excerpt,recorded_at,kind,status,title,subtitle,description,canonical_uri,publisher,
                       publication_date_text,language_tag,created_at,updated_at,
                       review_id,decision,rationale,reviewer_ref,reviewed_at,claim_revision
                  from ranked
                 where evidence_rank <= ?
                 order by claim_id,evidence_rank
                """.formatted(values);
            args.add(tenantId);
            args.add(limitPerClaim);
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < args.size(); i++) statement.setObject(i + 1, args.get(i));
                try (ResultSet rs = statement.executeQuery()) {
                    Map<HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>> result = new LinkedHashMap<>();
                    while (rs.next()) {
                        HistoricalClaimId claimId = new HistoricalClaimId(rs.getObject(2, UUID.class));
                        result.computeIfAbsent(claimId, ignored -> new ArrayList<>())
                                .add(mapProvenance(rs, rs.getLong(26)));
                    }
                    Map<HistoricalClaimId, List<HistoricalClaimEvidenceProvenance>> immutable = new LinkedHashMap<>();
                    result.forEach((claimId, items) -> immutable.put(claimId, List.copyOf(items)));
                    return Map.copyOf(immutable);
                }
            } catch (SQLException failure) {
                throw new IllegalStateException("Historical claim provenance hydration failed", failure);
            }
        }

        private static HistoricalClaimQueryHit mapHit(ResultSet rs) throws SQLException {
            UUID id = rs.getObject(1, UUID.class);
            HistoricalClaimId claimId = new HistoricalClaimId(id);
            Instant createdAt = rs.getTimestamp(4).toInstant();
            long revision = rs.getLong(5);
            HistoricalClaim claim = new HistoricalClaim(claimId, rs.getString(2), rs.getString(3),
                    rs.getString(6), createdAt, revision);
            UUID replacement = rs.getObject(11, UUID.class);
            HistoricalClaimRevision selected = new HistoricalClaimRevision(claimId, revision,
                    rs.getString(6), HistoricalClaimStatus.valueOf(rs.getString(7)),
                    rs.getString(8), rs.getString(9), rs.getTimestamp(10).toInstant(),
                    replacement == null ? null : new HistoricalClaimId(replacement));
            return new HistoricalClaimQueryHit(claim, selected);
        }

        private static HistoricalClaimEvidenceProvenance mapProvenance(ResultSet rs, long claimRevision)
                throws SQLException {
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
                review = new ClaimEvidenceReview(reviewId, evidenceId, claimId, claimRevision,
                        EvidenceReviewDecision.valueOf(rs.getString(22)), rs.getString(23),
                        rs.getString(24), rs.getTimestamp(25).toInstant());
            }
            return new HistoricalClaimEvidenceProvenance(evidence, source, review);
        }

        private static String escapeLike(String value) {
            return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        }
    }
}
