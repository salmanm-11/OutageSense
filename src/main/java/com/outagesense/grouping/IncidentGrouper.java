package com.outagesense.grouping;

import com.outagesense.detection.Alert;
import com.outagesense.detection.Severity;
import com.outagesense.ingestion.LogEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Groups related {@link Alert}s into {@link Incident}s when they occur within a configurable
 * time window and share a service or dependency relationship.
 *
 * <p>Uses a {@link HashMap} to track active incidents by ID/service and a {@link PriorityQueue}
 * ordered by severity (highest first) to rank resulting incidents.
 */
public class IncidentGrouper {

    private static final Logger log = LoggerFactory.getLogger(IncidentGrouper.class);
    private static final int MAX_SAMPLE_LOGS = 15;

    /**
     * Comparator ordering incidents by severity descending, then alert count descending,
     * then earliest start time ascending.
     */
    public static final Comparator<Incident> SEVERITY_ORDER = Comparator
            .comparingInt((Incident incident) -> incident.severity().rank()).reversed()
            .thenComparing(Comparator.comparingInt((Incident incident) -> incident.alerts().size()).reversed())
            .thenComparing(Incident::startTime)
            .thenComparing(Incident::id);

    private final ServiceDependencyGraph dependencyGraph;
    private final long timeWindowSeconds;

    /**
     * Creates a grouper with the default topology and a 120-second grouping window.
     */
    public IncidentGrouper() {
        this(ServiceDependencyGraph.defaultTopology(), 120L);
    }

    /**
     * Creates a grouper with the specified dependency graph and grouping time window.
     *
     * @param dependencyGraph   service dependency topology
     * @param timeWindowSeconds maximum seconds between alerts to be merged into one incident
     */
    public IncidentGrouper(ServiceDependencyGraph dependencyGraph, long timeWindowSeconds) {
        this.dependencyGraph = Objects.requireNonNull(dependencyGraph, "dependencyGraph must not be null");
        if (timeWindowSeconds < 1) {
            throw new IllegalArgumentException("timeWindowSeconds must be >= 1");
        }
        this.timeWindowSeconds = timeWindowSeconds;
    }

    /**
     * Groups alerts into correlated incidents and returns them ordered by severity via a {@link PriorityQueue}.
     *
     * @param alerts alerts to correlate
     * @return incidents ordered from highest to lowest severity
     */
    public List<Incident> group(List<Alert> alerts) {
        Objects.requireNonNull(alerts, "alerts must not be null");
        if (alerts.isEmpty()) {
            return List.of();
        }

        List<Alert> sortedAlerts = alerts.stream()
                .sorted(Comparator.comparing(Alert::timestamp))
                .toList();

        Map<String, MutableIncident> incidentsById = new HashMap<>();
        Map<String, List<String>> incidentIdsByService = new HashMap<>();
        AtomicLong sequence = new AtomicLong(1);

        for (Alert alert : sortedAlerts) {
            List<MutableIncident> matches = findMatchingIncidents(alert, incidentsById, incidentIdsByService);
            MutableIncident target;
            if (matches.isEmpty()) {
                String id = "INC-" + sequence.getAndIncrement();
                target = new MutableIncident(id, alert);
                incidentsById.put(id, target);
            } else {
                target = matches.get(0);
                for (int i = 1; i < matches.size(); i++) {
                    MutableIncident secondary = matches.get(i);
                    mergeIncidents(target, secondary, incidentsById, incidentIdsByService);
                }
                target.addAlert(alert);
            }

            incidentIdsByService
                    .computeIfAbsent(alert.service(), ignored -> new ArrayList<>());
            if (!incidentIdsByService.get(alert.service()).contains(target.id)) {
                incidentIdsByService.get(alert.service()).add(target.id);
            }
        }

        PriorityQueue<Incident> queue = new PriorityQueue<>(SEVERITY_ORDER);
        for (MutableIncident builder : incidentsById.values()) {
            queue.add(builder.toIncident());
        }

        List<Incident> ordered = new ArrayList<>(queue.size());
        while (!queue.isEmpty()) {
            ordered.add(queue.poll());
        }

        log.info("Grouped {} alert(s) into {} incident(s)", sortedAlerts.size(), ordered.size());
        return List.copyOf(ordered);
    }

    private List<MutableIncident> findMatchingIncidents(
            Alert alert,
            Map<String, MutableIncident> incidentsById,
            Map<String, List<String>> incidentIdsByService
    ) {
        Map<String, MutableIncident> matchedById = new HashMap<>();

        for (Map.Entry<String, List<String>> entry : incidentIdsByService.entrySet()) {
            String knownService = entry.getKey();
            if (!dependencyGraph.areRelated(knownService, alert.service())) {
                continue;
            }
            for (String candidateId : entry.getValue()) {
                MutableIncident candidate = incidentsById.get(candidateId);
                if (candidate == null) {
                    continue;
                }
                long secondsSinceLastUpdate = Duration.between(candidate.lastUpdatedTime, alert.timestamp()).getSeconds();
                if (secondsSinceLastUpdate <= timeWindowSeconds) {
                    matchedById.putIfAbsent(candidate.id, candidate);
                }
            }
        }

        List<MutableIncident> matches = new ArrayList<>(matchedById.values());
        matches.sort(Comparator.comparing(incident -> incident.startTime));
        return matches;
    }

    private void mergeIncidents(
            MutableIncident primary,
            MutableIncident secondary,
            Map<String, MutableIncident> incidentsById,
            Map<String, List<String>> incidentIdsByService
    ) {
        for (Alert alert : secondary.alerts) {
            primary.addAlert(alert);
        }
        incidentsById.remove(secondary.id);
        for (String svc : secondary.affectedServices) {
            List<String> ids = incidentIdsByService.get(svc);
            if (ids != null) {
                ids.remove(secondary.id);
                if (!ids.contains(primary.id)) {
                    ids.add(primary.id);
                }
            }
        }
    }

    private static final class MutableIncident {
        private final String id;
        private final Set<String> affectedServices = new TreeSet<>();
        private final List<Alert> alerts = new ArrayList<>();
        private final Set<LogEntry> evidenceLogs = new LinkedHashSet<>();
        private Severity severity;
        private Instant startTime;
        private Instant lastUpdatedTime;

        private MutableIncident(String id, Alert firstAlert) {
            this.id = id;
            this.severity = firstAlert.severity();
            this.startTime = firstAlert.timestamp();
            this.lastUpdatedTime = firstAlert.timestamp();
            addAlert(firstAlert);
        }

        private void addAlert(Alert alert) {
            alerts.add(alert);
            affectedServices.add(alert.service());
            severity = Severity.max(severity, alert.severity());
            if (alert.timestamp().isBefore(startTime)) {
                startTime = alert.timestamp();
            }
            if (alert.timestamp().isAfter(lastUpdatedTime)) {
                lastUpdatedTime = alert.timestamp();
            }
            evidenceLogs.addAll(alert.evidenceLogs());
        }

        private Incident toIncident() {
            List<LogEntry> prioritizedLogs = evidenceLogs.stream()
                    .sorted(Comparator
                            .comparing((LogEntry entry) -> !entry.isError())
                            .thenComparing(LogEntry::timestamp))
                    .limit(MAX_SAMPLE_LOGS)
                    .toList();

            return new Incident(
                    id,
                    buildTitle(),
                    severity,
                    startTime,
                    lastUpdatedTime,
                    affectedServices,
                    alerts,
                    prioritizedLogs,
                    null
            );
        }

        private String buildTitle() {
            String services = String.join(", ", affectedServices);
            if (affectedServices.size() > 1) {
                return "Multi-service incident impacting " + services;
            }
            Alert primary = alerts.get(0);
            return switch (primary.type()) {
                case SERVICE_SILENT -> primary.service() + " went silent";
                case ERROR_BURST -> primary.service() + " error burst";
                case LATENCY_SPIKE -> primary.service() + " latency spike";
            };
        }
    }
}
