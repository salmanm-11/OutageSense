package com.outagesense.grouping;

import com.outagesense.detection.Alert;
import com.outagesense.detection.AlertType;
import com.outagesense.detection.Severity;
import com.outagesense.detection.SlidingWindowAnomalyDetector;
import com.outagesense.ingestion.LogEntry;
import com.outagesense.ingestion.LogLevel;
import com.outagesense.ingestion.SampleLogGenerator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncidentGrouperTest {

    @Test
    void groupsAlertsSharingDependencyWithinTimeWindow() {
        ServiceDependencyGraph graph = ServiceDependencyGraph.defaultTopology();
        IncidentGrouper grouper = new IncidentGrouper(graph, 60);
        Instant base = Instant.parse("2026-12-11T10:00:00Z");

        Alert dbAlert = alert("ALT-1", "payment-db", AlertType.ERROR_BURST, Severity.CRITICAL, base);
        Alert orderAlert = alert("ALT-2", "order-service", AlertType.ERROR_BURST, Severity.HIGH, base.plusSeconds(10));
        Alert gatewayAlert = alert("ALT-3", "api-gateway", AlertType.LATENCY_SPIKE, Severity.MEDIUM, base.plusSeconds(20));

        List<Incident> incidents = grouper.group(List.of(dbAlert, orderAlert, gatewayAlert));

        assertEquals(1, incidents.size());
        Incident incident = incidents.get(0);
        assertEquals(Severity.CRITICAL, incident.severity());
        assertEquals(Set.of("api-gateway", "order-service", "payment-db"), incident.affectedServices());
        assertEquals(3, incident.alerts().size());
    }

    @Test
    void separatesAlertsOutsideTimeWindowIntoDistinctIncidents() {
        IncidentGrouper grouper = new IncidentGrouper(ServiceDependencyGraph.defaultTopology(), 60);
        Instant base = Instant.parse("2026-12-11T10:00:00Z");

        Alert first = alert("ALT-1", "payment-db", AlertType.ERROR_BURST, Severity.HIGH, base);
        Alert second = alert("ALT-2", "payment-db", AlertType.ERROR_BURST, Severity.MEDIUM, base.plusSeconds(180));

        List<Incident> incidents = grouper.group(List.of(first, second));

        assertEquals(2, incidents.size());
        assertEquals(Severity.HIGH, incidents.get(0).severity());
        assertEquals(Severity.MEDIUM, incidents.get(1).severity());
    }

    @Test
    void ordersIncidentsBySeverityViaPriorityQueue() {
        IncidentGrouper grouper = new IncidentGrouper(ServiceDependencyGraph.defaultTopology(), 60);
        Instant base = Instant.parse("2026-12-11T10:00:00Z");

        Alert low = alert("ALT-1", "api-gateway", AlertType.LATENCY_SPIKE, Severity.LOW, base);
        Alert critical = alert("ALT-2", "auth-service", AlertType.SERVICE_SILENT, Severity.CRITICAL, base.plusSeconds(5));
        Alert high = alert("ALT-3", "payment-db", AlertType.ERROR_BURST, Severity.HIGH, base.plusSeconds(200));

        List<Incident> incidents = grouper.group(List.of(low, critical, high));

        assertEquals(3, incidents.size());
        assertEquals(Severity.CRITICAL, incidents.get(0).severity());
        assertEquals(Severity.HIGH, incidents.get(1).severity());
        assertEquals(Severity.LOW, incidents.get(2).severity());
    }

    @Test
    void mergesBridgedIncidentsWhenSharedIntermediaryAlertArrives() {
        ServiceDependencyGraph graph = ServiceDependencyGraph.defaultTopology();
        IncidentGrouper grouper = new IncidentGrouper(graph, 60);
        Instant base = Instant.parse("2026-12-11T10:00:00Z");

        // api-gateway and payment-db don't directly touch until order-service bridges them
        Alert gatewayAlert = alert("ALT-1", "api-gateway", AlertType.LATENCY_SPIKE, Severity.MEDIUM, base);
        Alert dbAlert = alert("ALT-2", "payment-db", AlertType.ERROR_BURST, Severity.CRITICAL, base.plusSeconds(1));
        Alert orderAlert = alert("ALT-3", "order-service", AlertType.ERROR_BURST, Severity.HIGH, base.plusSeconds(5));

        List<Incident> incidents = grouper.group(List.of(gatewayAlert, dbAlert, orderAlert));

        assertEquals(1, incidents.size());
        assertEquals(Set.of("api-gateway", "order-service", "payment-db"), incidents.get(0).affectedServices());
        assertEquals(Severity.CRITICAL, incidents.get(0).severity());
    }

    @Test
    void groupsSampleScenarioIntoCascadingOutageAndSilentAuthIncidents() {
        SampleLogGenerator generator = new SampleLogGenerator();
        List<LogEntry> logs = generator.generateScenario(Instant.parse("2026-12-11T10:00:00Z"));
        List<Alert> alerts = new SlidingWindowAnomalyDetector().detectAll(logs);

        List<Incident> incidents = new IncidentGrouper().group(alerts);

        assertEquals(2, incidents.size());
        assertEquals(Severity.CRITICAL, incidents.get(0).severity());
        assertTrue(incidents.get(0).affectedServices().containsAll(
                Set.of("api-gateway", "order-service", "payment-db")));
        assertEquals(Set.of("auth-service"), incidents.get(1).affectedServices());
    }

    private Alert alert(String id, String service, AlertType type, Severity severity, Instant ts) {
        LogEntry logEntry = new LogEntry(ts, service, LogLevel.ERROR, "Sample failure on " + service, 500);
        return new Alert(id, service, type, severity, ts, 500, 20, 5, 10.0,
                service + " " + type, List.of(logEntry));
    }
}
