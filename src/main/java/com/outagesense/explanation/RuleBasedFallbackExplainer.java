package com.outagesense.explanation;

import com.outagesense.detection.Alert;
import com.outagesense.detection.AlertType;
import com.outagesense.grouping.Incident;
import com.outagesense.ingestion.LogEntry;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Deterministic rule-based {@link IncidentExplainer} used whenever the Gemini API key is
 * unavailable or an external API call fails/times out.
 */
public class RuleBasedFallbackExplainer implements IncidentExplainer {

    public static final String SOURCE = "rule-based-fallback";

    @Override
    public IncidentExplanation explain(Incident incident) {
        Objects.requireNonNull(incident, "incident must not be null");

        Set<AlertType> types = incident.alerts().stream()
                .map(Alert::type)
                .collect(Collectors.toSet());

        String services = String.join(", ", incident.affectedServices());
        String combinedLogs = incident.sampleLogs().stream()
                .map(LogEntry::message)
                .map(LogRedactor::redact)
                .collect(Collectors.joining(" | "))
                .toLowerCase(Locale.ROOT);

        if (types.contains(AlertType.SERVICE_SILENT) && types.size() == 1) {
            return new IncidentExplanation(
                    String.format("%s stopped emitting logs during the observed window (%s severity).",
                            services, incident.severity()),
                    "The service process likely crashed, deadlocked, lost network connectivity, or its log shipper stopped.",
                    String.format("Check container/process health, liveness probes, and recent deployments for %s.", services),
                    SOURCE
            );
        }

        if (combinedLogs.contains("pool") || combinedLogs.contains("deadlock") || combinedLogs.contains("payment-db")) {
            return new IncidentExplanation(
                    String.format("%s incident affecting %s with %d correlated alerts.",
                            incident.severity(), services, incident.alerts().size()),
                    "Downstream database contention (connection pool exhaustion or deadlocks) triggered timeouts and cascading upstream failures.",
                    "Inspect database connection pool saturation, active locks/slow queries, and verify circuit breaker thresholds.",
                    SOURCE
            );
        }

        if (types.contains(AlertType.ERROR_BURST)) {
            return new IncidentExplanation(
                    String.format("Error burst detected across %s (%d alerts, max severity %s).",
                            services, incident.alerts().size(), incident.severity()),
                    "A sudden spike in application errors indicates a failing dependency, bad configuration, or resource exhaustion.",
                    String.format("Review the top ERROR log stack traces for %s and correlate with recent releases or dependency health.", services),
                    SOURCE
            );
        }

        return new IncidentExplanation(
                String.format("Anomalous latency spike detected on %s (%d alerts).",
                        services, incident.alerts().size()),
                "Elevated response times suggest downstream slowness, CPU/GC pressure, or thread-pool queuing.",
                String.format("Check p95/p99 latency traces, CPU/memory metrics, and downstream timeouts for %s.", services),
                SOURCE
        );
    }
}
