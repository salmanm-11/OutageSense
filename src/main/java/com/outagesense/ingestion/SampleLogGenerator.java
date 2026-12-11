package com.outagesense.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/**
 * Generates realistic synthetic logs for four services ({@code api-gateway},
 * {@code auth-service}, {@code order-service}, and {@code payment-db}) with injected
 * outage scenarios:
 * <ul>
 *   <li>An error burst on {@code payment-db} and downstream {@code order-service}</li>
 *   <li>A latency spike on {@code api-gateway} and {@code order-service}</li>
 *   <li>{@code auth-service} going silent near the end of the timeline</li>
 * </ul>
 */
public class SampleLogGenerator {

    private static final Logger log = LoggerFactory.getLogger(SampleLogGenerator.class);

    public static final List<String> DEFAULT_SERVICES = List.of(
            "api-gateway",
            "auth-service",
            "order-service",
            "payment-db"
    );

    private final Random random;

    /**
     * Creates a generator with a deterministic default seed.
     */
    public SampleLogGenerator() {
        this(new Random(42L));
    }

    /**
     * Creates a generator using the supplied {@link Random} instance.
     *
     * @param random pseudo-random number generator
     */
    public SampleLogGenerator(Random random) {
        this.random = Objects.requireNonNull(random, "random must not be null");
    }

    /**
     * Generates a 180-second timeline of realistic log entries across all 4 services
     * ending near {@code startTime.plusSeconds(180)}.
     *
     * @param startTime starting UTC timestamp for the generated timeline
     * @return chronologically sorted list of generated {@link LogEntry} records
     */
    public List<LogEntry> generateScenario(Instant startTime) {
        Objects.requireNonNull(startTime, "startTime must not be null");

        List<LogEntry> entries = new ArrayList<>();
        int totalSeconds = 180;

        for (int sec = 0; sec <= totalSeconds; sec += 5) {
            Instant ts = startTime.plusSeconds(sec);

            // 1. api-gateway: healthy baseline, then latency spike during seconds 90..125
            boolean gatewayLatencySpike = sec >= 90 && sec <= 125;
            long gatewayLatency = gatewayLatencySpike
                    ? 850 + random.nextInt(900)
                    : 25 + random.nextInt(35);
            LogLevel gatewayLevel = gatewayLatencySpike ? LogLevel.WARN : LogLevel.INFO;
            String gatewayMsg = gatewayLatencySpike
                    ? "Upstream request latency elevated on /v1/checkout"
                    : "GET /v1/orders completed 200 OK";
            entries.add(new LogEntry(ts, "api-gateway", gatewayLevel, gatewayMsg, gatewayLatency));

            // 2. auth-service: healthy until second 115, then goes completely silent (65s gap)
            if (sec <= 115) {
                long authLatency = 12 + random.nextInt(20);
                entries.add(new LogEntry(ts.plusMillis(200), "auth-service", LogLevel.INFO,
                        "JWT verification succeeded for session", authLatency));
            }

            // 3. order-service: healthy baseline, then latency spike + error burst during seconds 95..130
            boolean orderIncident = sec >= 95 && sec <= 130;
            if (orderIncident) {
                entries.add(new LogEntry(ts.plusMillis(350), "order-service", LogLevel.ERROR,
                        "Failed to persist order due to payment-db timeout", 1100 + random.nextInt(700)));
                entries.add(new LogEntry(ts.plusMillis(650), "order-service", LogLevel.ERROR,
                        "Circuit breaker OPEN for payment-db dependency", 950 + random.nextInt(400)));
            } else {
                entries.add(new LogEntry(ts.plusMillis(350), "order-service", LogLevel.INFO,
                        "Order placement pipeline healthy", 40 + random.nextInt(30)));
            }

            // 4. payment-db: healthy baseline, then error burst during seconds 90..125
            boolean dbBurst = sec >= 90 && sec <= 125;
            if (dbBurst) {
                entries.add(new LogEntry(ts.plusMillis(450), "payment-db", LogLevel.ERROR,
                        "Connection pool exhausted: 100/100 active connections", 1500 + random.nextInt(800)));
                entries.add(new LogEntry(ts.plusMillis(750), "payment-db", LogLevel.ERROR,
                        "Deadlock detected while updating ledger transaction", 1300 + random.nextInt(600)));
            } else {
                entries.add(new LogEntry(ts.plusMillis(450), "payment-db", LogLevel.INFO,
                        "Query executed within pool budget", 8 + random.nextInt(15)));
            }
        }

        entries.sort(Comparator.comparing(LogEntry::timestamp));
        return List.copyOf(entries);
    }

    /**
     * Generates a sample scenario and writes it to {@code outputFile}, creating parent directories
     * if needed.
     *
     * @param outputFile destination log file path
     * @param startTime  starting UTC timestamp
     * @return the generated list of {@link LogEntry} records
     * @throws IOException if writing to disk fails
     */
    public List<LogEntry> writeSampleFile(Path outputFile, Instant startTime) throws IOException {
        Objects.requireNonNull(outputFile, "outputFile must not be null");
        List<LogEntry> entries = generateScenario(startTime);

        Path parent = outputFile.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        List<String> lines = new ArrayList<>(entries.size() + 1);
        lines.add("# timestamp, service, level, message, latency_ms");
        for (LogEntry entry : entries) {
            lines.add(entry.toLogLine());
        }

        Files.write(outputFile, lines, StandardCharsets.UTF_8);
        log.info("Generated {} sample log lines at {}", entries.size(), outputFile);
        return entries;
    }
}
