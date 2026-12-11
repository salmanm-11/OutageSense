package com.outagesense.ingestion;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SampleLogGeneratorTest {

    @Test
    void generatesAllFourServicesWithInjectedFailuresAndRoundTripsViaReader(@TempDir Path tempDir) throws IOException {
        SampleLogGenerator generator = new SampleLogGenerator();
        Instant start = Instant.parse("2026-12-11T10:00:00Z");
        Path file = tempDir.resolve("sample.log");

        List<LogEntry> generated = generator.writeSampleFile(file, start);

        Map<String, List<LogEntry>> byService = generated.stream()
                .collect(Collectors.groupingBy(LogEntry::service));
        assertEquals(4, byService.size());
        for (String svc : SampleLogGenerator.DEFAULT_SERVICES) {
            assertTrue(byService.containsKey(svc), "Missing service: " + svc);
        }

        // Error burst exists in payment-db / order-service
        long errorCount = generated.stream().filter(LogEntry::isError).count();
        assertTrue(errorCount >= 10, "Expected error burst, got " + errorCount);

        // Latency spike exists on api-gateway
        long maxGatewayLatency = byService.get("api-gateway").stream()
                .mapToLong(LogEntry::latencyMs)
                .max()
                .orElse(0L);
        assertTrue(maxGatewayLatency >= 800, "Expected latency spike on api-gateway");

        // auth-service stops logging before the end (silent >= 60s)
        Instant lastAuth = byService.get("auth-service").stream()
                .map(LogEntry::timestamp)
                .max(Instant::compareTo)
                .orElseThrow();
        Instant lastOverall = generated.get(generated.size() - 1).timestamp();
        assertTrue(lastOverall.getEpochSecond() - lastAuth.getEpochSecond() >= 60,
                "Expected auth-service to go silent for >= 60s");

        // Round-trip through LogFileReader
        LogFileReader reader = new LogFileReader();
        List<LogEntry> loaded = reader.readDirectory(tempDir);
        assertEquals(generated, loaded);
    }
}
