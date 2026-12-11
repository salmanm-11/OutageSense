package com.outagesense.explanation;

import com.outagesense.grouping.Incident;

/**
 * Produces a structured explanation for a detected {@link Incident}.
 */
public interface IncidentExplainer {

    /**
     * Explains the given incident with a summary, likely root cause, and suggested next step.
     *
     * @param incident incident to explain
     * @return non-null {@link IncidentExplanation}
     */
    IncidentExplanation explain(Incident incident);
}
