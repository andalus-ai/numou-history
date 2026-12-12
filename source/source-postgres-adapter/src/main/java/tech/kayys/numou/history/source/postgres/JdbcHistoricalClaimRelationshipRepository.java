package tech.kayys.numou.history.source.postgres;

import tech.kayys.numou.history.source.domain.*;
import tech.kayys.numou.history.source.spi.HistoricalClaimRelationshipRepository;
import javax.sql.DataSource;
import java.sql.*;
import java.util.*;

/** PostgreSQL append-only relationship store with tenant RLS and revision fencing. */
public final class JdbcHistoricalClaimRelationshipRepository implements HistoricalClaimRelationshipRepository {
    private final DataSource dataSource;
    public JdbcHistoricalClaimRelationshipRepository(DataSource dataSource) { this.dataSource=Objects.requireNonNull(dataSource); }

    @Override public boolean appendRelation(UUID tenant, HistoricalClaimRelation x) {
        Objects.requireNonNull(tenant); Objects.requireNonNull(x);
        return write(tenant,c -> {
            List<HistoricalClaimId> ids=new ArrayList<>(List.of(x.fromClaimId(),x.toClaimId()));
            ids.sort(Comparator.comparing(id->id.value().toString()));
            for(HistoricalClaimId id:ids) {
                try(PreparedStatement p=c.prepareStatement("select current_revision from historical_claim_lifecycle_head where tenant_id=? and claim_id=? for update")) {
                    p.setObject(1,tenant); p.setObject(2,id.value());
                    try(ResultSet rs=p.executeQuery()) {
                        long expected=id.equals(x.fromClaimId())?x.fromRevision():x.toRevision();
                        if(!rs.next()||rs.getLong(1)!=expected) return false;
                    }
                }
            }
            try(PreparedStatement p=c.prepareStatement("insert into historical_claim_relation(tenant_id,relation_id,from_claim_id,from_revision,to_claim_id,to_revision,relation_type,rationale,actor_ref) values (?,?,?,?,?,?,?,?,?)")) {
                p.setObject(1,tenant);p.setObject(2,x.id());p.setObject(3,x.fromClaimId().value());p.setLong(4,x.fromRevision());
                p.setObject(5,x.toClaimId().value());p.setLong(6,x.toRevision());p.setString(7,x.type().name());
                p.setString(8,x.rationale());p.setString(9,x.actorRef());p.executeUpdate();return true;
            }
        });
    }

    @Override public Optional<HistoricalClaimRelation> findRelation(UUID tenant,UUID id) {
        return read(tenant,c->{try(PreparedStatement p=c.prepareStatement("select relation_id,from_claim_id,from_revision,to_claim_id,to_revision,relation_type,rationale,actor_ref from historical_claim_relation where tenant_id=? and relation_id=?")) {
            p.setObject(1,tenant);p.setObject(2,id);try(ResultSet rs=p.executeQuery()){return rs.next()?Optional.of(mapRelation(rs)):Optional.empty();}
        }});
    }

    @Override public List<HistoricalClaimRelation> listRelations(UUID tenant,HistoricalClaimId claimId,int limit) {
        checkLimit(limit);
        return read(tenant,c->{try(PreparedStatement p=c.prepareStatement("select relation_id,from_claim_id,from_revision,to_claim_id,to_revision,relation_type,rationale,actor_ref from historical_claim_relation where tenant_id=? and (from_claim_id=? or to_claim_id=?) order by recorded_at,relation_id limit ?")) {
            p.setObject(1,tenant);p.setObject(2,claimId.value());p.setObject(3,claimId.value());p.setInt(4,limit);
            try(ResultSet rs=p.executeQuery()){List<HistoricalClaimRelation> out=new ArrayList<>();while(rs.next())out.add(mapRelation(rs));return List.copyOf(out);}
        }});
    }

    @Override public boolean appendResolution(UUID tenant,ClaimContradictionResolution x) {
        return write(tenant,c->{
            try(PreparedStatement lock=c.prepareStatement("select relation_type from historical_claim_relation where tenant_id=? and relation_id=? for update")) {
                lock.setObject(1,tenant);lock.setObject(2,x.relationId());
                try(ResultSet rs=lock.executeQuery()){if(!rs.next())return false;if(!"CONTRADICTS".equals(rs.getString(1)))throw new IllegalArgumentException("Only contradictions can be resolved");}
            }
            long next;
            try(PreparedStatement p=c.prepareStatement("select coalesce(max(sequence),0)+1 from historical_claim_contradiction_resolution where tenant_id=? and relation_id=?")) {
                p.setObject(1,tenant);p.setObject(2,x.relationId());try(ResultSet rs=p.executeQuery()){rs.next();next=rs.getLong(1);}
            }
            if(next!=x.sequence())return false;
            try(PreparedStatement p=c.prepareStatement("insert into historical_claim_contradiction_resolution(tenant_id,relation_id,sequence,decision,rationale,actor_ref) values (?,?,?,?,?,?)")) {
                p.setObject(1,tenant);p.setObject(2,x.relationId());p.setLong(3,x.sequence());p.setString(4,x.decision().name());p.setString(5,x.rationale());p.setString(6,x.actorRef());p.executeUpdate();return true;
            }
        });
    }

    @Override public List<ClaimContradictionResolution> listResolutions(UUID tenant,UUID relationId,int limit) {
        checkLimit(limit);
        return read(tenant,c->{try(PreparedStatement p=c.prepareStatement("select relation_id,sequence,decision,rationale,actor_ref,recorded_at from historical_claim_contradiction_resolution where tenant_id=? and relation_id=? order by sequence limit ?")) {
            p.setObject(1,tenant);p.setObject(2,relationId);p.setInt(3,limit);
            try(ResultSet rs=p.executeQuery()){List<ClaimContradictionResolution> out=new ArrayList<>();while(rs.next())out.add(new ClaimContradictionResolution(rs.getObject(1,UUID.class),rs.getLong(2),ClaimContradictionDecision.valueOf(rs.getString(3)),rs.getString(4),rs.getString(5),rs.getTimestamp(6).toInstant()));return List.copyOf(out);}
        }});
    }

    private static HistoricalClaimRelation mapRelation(ResultSet rs)throws SQLException {
        return new HistoricalClaimRelation(rs.getObject(1,UUID.class),new HistoricalClaimId(rs.getObject(2,UUID.class)),rs.getLong(3),
                new HistoricalClaimId(rs.getObject(4,UUID.class)),rs.getLong(5),HistoricalClaimRelationType.valueOf(rs.getString(6)),rs.getString(7),rs.getString(8));
    }
    private static void checkLimit(int n){if(n<1||n>200)throw new IllegalArgumentException("limit must be between 1 and 200");}
    @FunctionalInterface private interface Work<T>{T run(Connection c)throws SQLException;}
    private <T>T read(UUID tenant,Work<T> work){return execute(tenant,work,true);}
    private <T>T write(UUID tenant,Work<T> work){return execute(tenant,work,false);}
    private <T>T execute(UUID tenant,Work<T> work,boolean readOnly){
        Objects.requireNonNull(tenant);
        try(Connection c=dataSource.getConnection()){
            c.setAutoCommit(false);c.setReadOnly(readOnly);
            try(PreparedStatement p=c.prepareStatement("select set_config('numou.tenant_id', ?, true)")){p.setString(1,tenant.toString());p.execute();}
            try{T result=work.run(c);c.commit();return result;}
            catch(SQLException e){c.rollback();if("23505".equals(e.getSQLState()))return (T)Boolean.FALSE;throw e;}
        }catch(SQLException e){throw new IllegalStateException("Historical claim relationship persistence failed",e);}
    }
}
