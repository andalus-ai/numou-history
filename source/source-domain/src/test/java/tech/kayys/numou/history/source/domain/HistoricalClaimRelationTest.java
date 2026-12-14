package tech.kayys.numou.history.source.domain;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class HistoricalClaimRelationTest {
    @Test void relatesExactImmutableRevisionsAndKeepsDirection() {
        var from=new HistoricalClaimId(UUID.randomUUID());
        var to=new HistoricalClaimId(UUID.randomUUID());
        var relation=new HistoricalClaimRelation(UUID.randomUUID(),from,2,to,4,
                HistoricalClaimRelationType.CONTRADICTS,"Conflicting accounts","editor:1");
        assertEquals(2,relation.fromRevision());
        assertEquals(4,relation.toRevision());
        assertEquals(HistoricalClaimRelationType.CONTRADICTS,relation.type());
    }
    @Test void rejectsSelfReferenceToSameRevision() {
        var id=new HistoricalClaimId(UUID.randomUUID());
        assertThrows(IllegalArgumentException.class,()->new HistoricalClaimRelation(UUID.randomUUID(),
                id,3,id,3,HistoricalClaimRelationType.SUPPORTS,"self","editor:1"));
    }
    @Test void rejectsMissingEditorialAttribution() {
        var from=new HistoricalClaimId(UUID.randomUUID());
        var to=new HistoricalClaimId(UUID.randomUUID());
        assertThrows(IllegalArgumentException.class,()->new HistoricalClaimRelation(UUID.randomUUID(),
                from,1,to,1,HistoricalClaimRelationType.QUALIFIES,"reason"," "));
    }
}
