package com.outagesense.detection;

import com.outagesense.ingestion.LogEntry;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Represents a single anomaly raised for a service.
 *
 * @param id             unique alert identifier
 * @param service        affected service name
 * @param type           category of anomaly
 * @param severity       computed severity
 * @param timestamp      when the anomaly was observed
 * @param observedValue  observed metric (latency in ms, error count, or silent seconds)
 * @param baselineMean   rolling baseline mean (0 for silence alerts)
 * @param baselineStdDev rolling baseline standard deviation (0 for silence alerts)
 * @param zScore         computed z-score (0 for silence alerts)
 * @param summary        human-readable summary of the alert
 * @param evidenceLogs   relevant recent log entries supporting this alert
 */
public record Alert(
        String id,
        String service,
        AlertType type,
        Severity severity,
        Instant timestamp,
        double observedValue,
        double baselineMean,
        double baselineStdDev,
        double zScore,
        String summary,
        List<LogEntry> evidenceLogs
) {
    public Alert {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id must not be null or blank");
        }
        if (service == null || service.isBlank()) {
            throw new IllegalArgumentException("service must not be null or blank");
        }
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(severity, "severity must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("summary must not be null or blank");
        }
        evidenceLogs = evidenceLogs == null ? List.of() : List.copyOf(evidenceLogs);
    }
}
