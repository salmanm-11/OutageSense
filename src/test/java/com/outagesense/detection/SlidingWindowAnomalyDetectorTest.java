package com.outagesense.detection;

import com.outagesense.ingestion.LogEntry;
import com.outagesense.ingestion.LogLevel;
import com.outagesense.ingestion.SampleLogGenerator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SlidingWindowAnomalyDetectorTest {

    @Test
    void detectsLatencySpikeAboveZScoreThreshold() {
        DetectorConfig config = new DetectorConfig(10, 2.5, 5, 60, 10, 5.0, 0.25);
        SlidingWindowAnomalyDetector detector = new SlidingWindowAnomalyDetector(config);
        Instant base = Instant.parse("2026-12-11T10:00:00Z");

        List<LogEntry> entries = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            entries.add(new LogEntry(base.plusSeconds(i * 5L), "api-gateway", LogLevel.INFO,
                    "GET /orders 200", 30 + (i % 3) * 5L));
        }
        // Sudden 1500ms latency spike
        entries.add(new LogEntry(base.plusSeconds(45), "api-gateway", LogLevel.WARN,
                "Upstream slow", 1500));

        List<Alert> alerts = detector.detectAll(entries);

        assertEquals(1, alerts.size());
        Alert alert = alerts.get(0);
        assertEquals(AlertType.LATENCY_SPIKE, alert.type());
        assertEquals("api-gateway", alert.service());
        assertTrue(alert.zScore() >= 2.5);
        assertFalse(alert.evidenceLogs().isEmpty());
    }

    @Test
    void detectsErrorBurstAfterHealthyBaseline() {
        DetectorConfig config = new DetectorConfig(10, 2.5, 5, 120, 10, 5.0, 0.25);
        SlidingWindowAnomalyDetector detector = new SlidingWindowAnomalyDetector(config);
        Instant base = Instant.parse("2026-12-11T10:00:00Z");

        List<LogEntry> entries = new ArrayList<>();
        // 6 healthy 10-second buckets with 0 errors
        for (int bucket = 0; bucket < 6; bucket++) {
            entries.add(new LogEntry(base.plusSeconds(bucket * 10L), "payment-db", LogLevel.INFO,
                    "Query ok", 12));
        }
        // Error burst inside bucket 6
        Instant burstStart = base.plusSeconds(60);
        entries.add(new LogEntry(burstStart, "payment-db", LogLevel.ERROR, "Pool exhausted", 15));
        entries.add(new LogEntry(burstStart.plusSeconds(1), "payment-db", LogLevel.ERROR, "Timeout", 18));
        entries.add(new LogEntry(burstStart.plusSeconds(2), "payment-db", LogLevel.ERROR, "Deadlock", 16));

        List<Alert> alerts = detector.detectAll(entries);

        assertTrue(alerts.stream().anyMatch(a -> a.type() == AlertType.ERROR_BURST && "payment-db".equals(a.service())));
    }

    @Test
    void detectsServiceSilenceWhenNoLogsArriveForThresholdSeconds() {
        DetectorConfig config = new DetectorConfig(10, 2.5, 5, 30, 10, 5.0, 0.25);
        SlidingWindowAnomalyDetector detector = new SlidingWindowAnomalyDetector(config);
        Instant base = Instant.parse("2026-12-11T10:00:00Z");

        List<LogEntry> entries = List.of(
                new LogEntry(base, "auth-service", LogLevel.INFO, "Token issued", 15),
                new LogEntry(base.plusSeconds(5), "api-gateway", LogLevel.INFO, "OK", 20),
                new LogEntry(base.plusSeconds(45), "api-gateway", LogLevel.INFO, "OK", 22)
        );

        List<Alert> alerts = detector.detectAll(entries);

        assertEquals(1, alerts.size());
        assertEquals(AlertType.SERVICE_SILENT, alerts.get(0).type());
        assertEquals("auth-service", alerts.get(0).service());
        assertEquals(45.0, alerts.get(0).observedValue());
    }

    @Test
    void handlesZeroVarianceBaselineAndWindowEvictionWithoutNaN() {
        RollingStatsWindow window = new RollingStatsWindow(3);
        window.add(10.0);
        window.add(10.0);
        window.add(10.0);
        // Evict oldest 10.0 and push 20.0 -> window is [10, 10, 20]
        window.add(20.0);
        assertEquals(3, window.size());
        assertEquals(40.0 / 3.0, window.mean(), 1e-6);

        RollingStatsWindow flat = new RollingStatsWindow(5);
        for (int i = 0; i < 5; i++) {
            flat.add(25.0);
        }
        assertEquals(0.0, flat.standardDeviation());
        assertEquals(0.0, flat.positiveZScore(25.0, 5.0));
        assertTrue(flat.positiveZScore(100.0, 5.0) > 2.5);
    }

    @Test
    void detectsAllThreeAnomalyTypesInSampleLogScenario() {
        SampleLogGenerator generator = new SampleLogGenerator();
        List<LogEntry> logs = generator.generateScenario(Instant.parse("2026-12-11T10:00:00Z"));

        SlidingWindowAnomalyDetector detector = new SlidingWindowAnomalyDetector();
        List<Alert> alerts = detector.detectAll(logs);

        assertTrue(alerts.stream().anyMatch(a -> a.type() == AlertType.LATENCY_SPIKE));
        assertTrue(alerts.stream().anyMatch(a -> a.type() == AlertType.ERROR_BURST));
        assertTrue(alerts.stream().anyMatch(a -> a.type() == AlertType.SERVICE_SILENT
                && "auth-service".equals(a.service())));
    }
}
