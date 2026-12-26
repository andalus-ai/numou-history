package tech.kayys.numou.history.source.postgres;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.*;
import javax.sql.DataSource;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/** PostgreSQL-authoritative, tenant-scoped keyset query adapter. */
public final class JdbcHistoricalClaimQueryRepository implements HistoricalClaimQueryRepository {
    private final DataSource dataSource;
    public JdbcHistoricalClaimQueryRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    @Override public List<HistoricalClaimQueryHit> search(UUID tenantId, HistoricalClaimQuery query) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(query, "query");
        StringBuilder sql = new StringBuilder("""
            select c.claim_id,c.subject_kind,c.subject_id,c.created_at,
                   r.revision,r.statement,r.status,r.change_reason,r.actor_ref,r.recorded_at,r.superseded_by_claim_id
              from historical_claim c
              join lateral (
                  select x.claim_id,x.revision,x.statement,x.status,x.change_reason,x.actor_ref,x.recorded_at,x.superseded_by_claim_id
                    from historical_claim_revision x
                   where x.tenant_id=c.tenant_id and x.claim_id=c.claim_id
            """);
        List<Object> args = new ArrayList<>();
        if (query.recordedAtOrBefore() != null) {
            sql.append(" and x.recorded_at <= ?");
            args.add(Timestamp.from(query.recordedAtOrBefore()));
        }
        sql.append("""
                   order by x.revision desc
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

        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            connection.setReadOnly(true);
            try (PreparedStatement tenant = connection.prepareStatement(
                    "select set_config('numou.tenant_id', ?, true)")) {
                tenant.setString(1, tenantId.toString());
                tenant.execute();
            }
            try (PreparedStatement statement = connection.prepareStatement(sql.toString())) {
                for (int i = 0; i < args.size(); i++) statement.setObject(i + 1, args.get(i));
                try (ResultSet rs = statement.executeQuery()) {
                    List<HistoricalClaimQueryHit> hits = new ArrayList<>();
                    while (rs.next()) hits.add(map(rs));
                    connection.commit();
                    return List.copyOf(hits);
                }
            } catch (SQLException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("Historical claim query failed", failure);
        }
    }

    private static HistoricalClaimQueryHit map(ResultSet rs) throws SQLException {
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

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
