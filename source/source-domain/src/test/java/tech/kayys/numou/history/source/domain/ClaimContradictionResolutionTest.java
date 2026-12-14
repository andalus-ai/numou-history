package tech.kayys.numou.history.source.domain;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class ClaimContradictionResolutionTest {
    @Test void preservesUnresolvedAndPluralOutcomesAsExplicitEditorialDecisions() {
        UUID relation=UUID.randomUUID();
        var unresolved=new ClaimContradictionResolution(relation,1,ClaimContradictionDecision.UNRESOLVED,
                "Evidence is inconclusive","editor:1",Instant.EPOCH);
        var plural=new ClaimContradictionResolution(relation,2,ClaimContradictionDecision.BOTH_REMAIN_PLAUSIBLE,
                "Independent sources support different accounts","editor:2",Instant.EPOCH.plusSeconds(1));
        assertEquals(ClaimContradictionDecision.UNRESOLVED,unresolved.decision());
        assertEquals(ClaimContradictionDecision.BOTH_REMAIN_PLAUSIBLE,plural.decision());
        assertThrows(IllegalArgumentException.class,()->new ClaimContradictionResolution(
                relation,0,ClaimContradictionDecision.UNRESOLVED,"reason","editor",Instant.EPOCH));
    }
}
