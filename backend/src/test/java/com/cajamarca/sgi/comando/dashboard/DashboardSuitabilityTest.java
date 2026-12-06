package com.cajamarca.sgi.comando.dashboard;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DashboardSuitabilityTest {
    @Test void coverageIsOneHundredWhenEveryEvaluatedPointComplies() {
        var result=new DashboardResource.Suitability(0,4,0d,0,3,0d);
        assertEquals(4,result.pointsMeetingIdMinimum());
        assertEquals(100d,result.idCoveragePct());
        assertEquals(3,result.pointsWithFullCompatibility());
        assertEquals(100d,result.icCoveragePct());
    }

    @Test void eachCoverageUsesItsOwnNumeratorAndDenominator() {
        var result=new DashboardResource.Suitability(1,3,33.3,2,4,50d);
        assertEquals(2,result.pointsMeetingIdMinimum());
        assertEquals(66.7,result.idCoveragePct());
        assertEquals(2,result.pointsWithFullCompatibility());
        assertEquals(50d,result.icCoveragePct());
        var failed=new DashboardResource.Suitability(3,3,100d,4,4,100d);
        assertEquals(0d,failed.idCoveragePct());
        assertEquals(0d,failed.icCoveragePct());
    }

    @Test void missingEvaluationsAreNotReportedAsZeroOrPerfectCoverage() {
        var result=new DashboardResource.Suitability(0,0,null,0,0,null);
        assertNull(result.idCoveragePct());
        assertNull(result.icCoveragePct());
        var onlyId=new DashboardResource.Suitability(0,2,0d,0,0,null);
        assertEquals(100d,onlyId.idCoveragePct());
        assertNull(onlyId.icCoveragePct());
    }
}
