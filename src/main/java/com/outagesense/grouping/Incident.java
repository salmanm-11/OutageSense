package com.outagesense.grouping;

import com.outagesense.detection.Alert;
import com.outagesense.detection.Severity;
import com.outagesense.explanation.IncidentExplanation;
import com.outagesense.ingestion.LogEntry;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable representation of a grouped outage incident combining correlated {@link Alert}s
 * and an optional {@link IncidentExplanation}.
 *
 * @param id               unique incident identifier (for example, {@code INC-1})
 * @param title            concise incident headline
 * @param severity         highest severity among grouped alerts
 * @param startTime        timestamp of the earliest alert in the incident
 * @param lastUpdatedTime  timestamp of the most recent alert in the incident
 * @param affectedServices distinct services impacted by this incident
 * @param alerts           alerts grouped into this incident
 * @param sampleLogs       relevant deduplicated log lines associated with this incident
 * @param explanation      AI or rule-based explanation (may be {@code null} prior to explanation)
 */
public record Incident(
        String id,
        String title,
        Severity severity,
        Instant startTime,
        Instant lastUpdatedTime,
        Set<String> affectedServices,
        List<Alert> alerts,
        List<LogEntry> sampleLogs,
        IncidentExplanation explanation
) {
    public Incident {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id must not be null or blank");
        }
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title must not be null or blank");
        }
        Objects.requireNonNull(severity, "severity must not be null");
        Objects.requireNonNull(startTime, "startTime must not be null");
        Objects.requireNonNull(lastUpdatedTime, "lastUpdatedTime must not be null");
        affectedServices = affectedServices == null ? Set.of() : Set.copyOf(affectedServices);
        alerts = alerts == null ? List.of() : List.copyOf(alerts);
        sampleLogs = sampleLogs == null ? List.of() : List.copyOf(sampleLogs);
    }

    /**
     * Returns a copy of this incident enriched with the given {@link IncidentExplanation}.
     *
     * @param newExplanation generated explanation
     * @return new {@link Incident} instance with {@code explanation} populated
     */
    public Incident withExplanation(IncidentExplanation newExplanation) {
        return new Incident(
                id,
                title,
                severity,
                startTime,
                lastUpdatedTime,
                affectedServices,
                alerts,
                sampleLogs,
                newExplanation
        );
    }
}
