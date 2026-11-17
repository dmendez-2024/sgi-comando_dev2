package com.cajamarca.sgi.comando.reporting;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;

/**
 * Internal integration seam for approved source contracts, not a browser write API.
 * Implementations supply per-company ndoInputs (M01…M10: x,d,formallyNotApplicable),
 * criticalGapAtLeast15Minutes, reconciled coverage/consignments and evidence IDs.
 * They must resolve definitive decisions as of cutoff and exclude simulated facts.
 */
public interface ReportingEvidenceProvider {
    void contribute(ObjectNode snapshot,ReportingPeriod period,Instant cutoff);
}
