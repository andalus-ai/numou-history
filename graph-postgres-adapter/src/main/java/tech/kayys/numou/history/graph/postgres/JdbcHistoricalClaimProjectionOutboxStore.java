package tech.kayys.numou.history.graph.postgres;

import tech.kayys.numou.history.graph.spi.HistoricalProjectionOutboxStore;
import tech.kayys.numou.history.graph.spi.HistoricalProjectionOutboxStore.*;
import javax.sql.DataSource;
import java.sql.*;
import java.time.Instant;
import java.util.*;

/**
 * Worker-side adapter for the source-owned claim projection outbox.
 * The source adapter owns event creation; this adapter only leases and advances delivery state.
 */
public final class JdbcHistoricalClaimProjectionOutboxStore implements HistoricalProjectionOutboxStore {
    private final DataSource source;
    public JdbcHistoricalClaimProjectionOutboxStore(DataSource source) { this.source=Objects.requireNonNull(source); }

    @Override public List<ClaimedProjectionEvent> claimDue(String worker,Instant now,Instant until,int limit) {
        Objects.requireNonNull(now); Objects.requireNonNull(until);
        if(worker==null||worker.isBlank()||worker.length()>160||!until.isAfter(now)||limit<1||limit>500)
            throw new IllegalArgumentException("invalid claim arguments");
        String sql="""
            WITH candidates AS (
                SELECT event_id FROM historical_claim_projection_outbox
                WHERE published_at IS NULL AND dead_lettered_at IS NULL AND available_at<=?
                  AND (lease_until IS NULL OR lease_until<=?)
                ORDER BY available_at,created_at,event_id
                LIMIT ? FOR UPDATE SKIP LOCKED
            )
            UPDATE historical_claim_projection_outbox o
               SET lease_owner=?,lease_until=?,lease_token=gen_random_uuid(),
                   attempts=attempts+1,retry_attempts=retry_attempts+1
              FROM candidates c WHERE o.event_id=c.event_id
            RETURNING o.event_id,o.event_key,o.event_type,o.schema_version,o.tenant_id,o.aggregate_id,
                o.aggregate_revision,o.payload::text,o.occurred_at,o.attempts,o.retry_attempts,o.lease_token,o.lease_until
            """;
        return transaction(c -> {
            try(PreparedStatement p=c.prepareStatement(sql)) {
                p.setTimestamp(1,Timestamp.from(now)); p.setTimestamp(2,Timestamp.from(now));
                p.setInt(3,limit); p.setString(4,worker); p.setTimestamp(5,Timestamp.from(until));
                try(ResultSet rs=p.executeQuery()) {
                    List<ClaimedProjectionEvent> out=new ArrayList<>();
                    while(rs.next()) out.add(new ClaimedProjectionEvent(rs.getObject(1,UUID.class),rs.getString(2),
                        rs.getString(3),rs.getInt(4),rs.getObject(5,UUID.class),rs.getObject(6,UUID.class),
                        rs.getLong(7),rs.getString(8),rs.getTimestamp(9).toInstant(),rs.getInt(10),
                        rs.getInt(11),rs.getObject(12,UUID.class),rs.getTimestamp(13).toInstant()));
                    return List.copyOf(out);
                }
            }
        });
    }

    @Override public boolean markPublished(UUID id,UUID token,Instant now) {
        return update("UPDATE historical_claim_projection_outbox SET published_at=?,lease_owner=NULL,lease_until=NULL,lease_token=NULL WHERE event_id=? AND lease_token=? AND published_at IS NULL AND dead_lettered_at IS NULL",
            p->{p.setTimestamp(1,Timestamp.from(now));p.setObject(2,id);p.setObject(3,token);});
    }
    @Override public boolean scheduleRetry(UUID id,UUID token,Instant at,String error,Instant now) {
        return update("UPDATE historical_claim_projection_outbox SET available_at=?,last_error=?,lease_owner=NULL,lease_until=NULL,lease_token=NULL WHERE event_id=? AND lease_token=? AND published_at IS NULL AND dead_lettered_at IS NULL",
            p->{p.setTimestamp(1,Timestamp.from(at));p.setString(2,safe(error));p.setObject(3,id);p.setObject(4,token);});
    }
    @Override public boolean markDead(UUID id,UUID token,String error,Instant now) {
        return update("UPDATE historical_claim_projection_outbox SET dead_lettered_at=?,last_error=?,lease_owner=NULL,lease_until=NULL,lease_token=NULL WHERE event_id=? AND lease_token=? AND published_at IS NULL AND dead_lettered_at IS NULL",
            p->{p.setTimestamp(1,Timestamp.from(now));p.setString(2,safe(error));p.setObject(3,id);p.setObject(4,token);});
    }

    @Override public List<DeadProjectionEvent> listDead(int limit) {
        if(limit<1||limit>200) throw new IllegalArgumentException("limit must be 1..200");
        return transaction(c->{
            String sql="SELECT event_id,event_key,event_type,schema_version,tenant_id,aggregate_id,aggregate_revision,payload::text,attempts,retry_attempts,last_error,dead_lettered_at FROM historical_claim_projection_outbox WHERE dead_lettered_at IS NOT NULL ORDER BY dead_lettered_at,event_id LIMIT ?";
            try(PreparedStatement p=c.prepareStatement(sql)) {
                p.setInt(1,limit);
                try(ResultSet rs=p.executeQuery()) {
                    List<DeadProjectionEvent> out=new ArrayList<>();
                    while(rs.next()) out.add(new DeadProjectionEvent(rs.getObject(1,UUID.class),rs.getString(2),
                        rs.getString(3),rs.getInt(4),rs.getObject(5,UUID.class),rs.getObject(6,UUID.class),
                        rs.getLong(7),rs.getString(8),rs.getInt(9),rs.getInt(10),rs.getString(11),
                        rs.getTimestamp(12).toInstant()));
                    return List.copyOf(out);
                }
            }
        });
    }

    @Override public boolean requeueDead(UUID id,UUID actor,Instant now) {
        Objects.requireNonNull(id); Objects.requireNonNull(actor); Objects.requireNonNull(now);
        return transaction(c->{
            int attempts;
            try(PreparedStatement p=c.prepareStatement("SELECT attempts FROM historical_claim_projection_outbox WHERE event_id=? AND dead_lettered_at IS NOT NULL FOR UPDATE")) {
                p.setObject(1,id);
                try(ResultSet rs=p.executeQuery()){if(!rs.next())return false;attempts=rs.getInt(1);}
            }
            try(PreparedStatement p=c.prepareStatement("INSERT INTO historical_claim_projection_replay_audit(event_id,actor_id,lifetime_attempts,replayed_at) VALUES(?,?,?,?)")) {
                p.setObject(1,id);p.setObject(2,actor);p.setInt(3,attempts);p.setTimestamp(4,Timestamp.from(now));p.executeUpdate();
            }
            try(PreparedStatement p=c.prepareStatement("UPDATE historical_claim_projection_outbox SET dead_lettered_at=NULL,available_at=?,retry_attempts=0,lease_owner=NULL,lease_until=NULL,lease_token=NULL WHERE event_id=? AND dead_lettered_at IS NOT NULL")) {
                p.setTimestamp(1,Timestamp.from(now));p.setObject(2,id);return p.executeUpdate()==1;
            }
        });
    }

    private boolean update(String sql,Binder binder) {
        return transaction(c->{try(PreparedStatement p=c.prepareStatement(sql)){binder.bind(p);return p.executeUpdate()==1;}});
    }
    private <T>T transaction(Work<T> work) {
        try(Connection c=source.getConnection()) {
            c.setAutoCommit(false);
            try(PreparedStatement p=c.prepareStatement("select set_config('numou.projection_worker','true',true)")){p.execute();}
            try {T value=work.run(c);c.commit();return value;}
            catch(SQLException|RuntimeException e){try{c.rollback();}catch(SQLException rollback){e.addSuppressed(rollback);}throw e;}
        } catch(SQLException e){throw new IllegalStateException("Unable to access historical claim projection outbox",e);}
    }
    private static String safe(String error){String s=Objects.toString(error,"projection failed").replaceAll("[\\r\\n\\t]+"," ");return s.length()>2000?s.substring(0,2000):s;}
    @FunctionalInterface private interface Binder{void bind(PreparedStatement p)throws SQLException;}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
}
