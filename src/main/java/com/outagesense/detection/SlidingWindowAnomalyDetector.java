package com.outagesense.detection;

import com.outagesense.ingestion.LogEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sliding-window anomaly detector per service using {@link ArrayDeque}-backed rolling statistics.
 *
 * <p>Detects three classes of anomalies:
 * <ol>
 *   <li>{@link AlertType#LATENCY_SPIKE}: request latency exceeding the rolling baseline z-score threshold</li>
 *   <li>{@link AlertType#ERROR_BURST}: time-bucketed error count exceeding the rolling baseline z-score threshold</li>
 *   <li>{@link AlertType#SERVICE_SILENT}: a previously seen service emitting no logs for {@code silenceSeconds}</li>
 * </ol>
 */
public class SlidingWindowAnomalyDetector {

    private static final Logger log = LoggerFactory.getLogger(SlidingWindowAnomalyDetector.class);

    private final DetectorConfig config;
    private final Map<String, ServiceState> serviceStates = new HashMap<>();
    private final AtomicLong alertSequence = new AtomicLong(1);
    private Instant latestObservedTimestamp;

    /**
     * Creates a detector with default configuration.
     */
    public SlidingWindowAnomalyDetector() {
        this(DetectorConfig.defaults());
    }

    /**
     * Creates a detector with the supplied configuration.
     *
     * @param config detector thresholds and window sizing
     */
    public SlidingWindowAnomalyDetector(DetectorConfig config) {
        this.config = Objects.requireNonNull(config, "config must not be null");
    }

    /**
     * Processes a batch of log entries in chronological order and returns all detected alerts,
     * including silent-service alerts evaluated against the latest timestamp in the batch.
     *
     * @param entries log entries to inspect
     * @return list of raised {@link Alert} items in detection order
     */
    public List<Alert> detectAll(List<LogEntry> entries) {
        Objects.requireNonNull(entries, "entries must not be null");
        if (entries.isEmpty()) {
            return List.of();
        }

        List<LogEntry> sorted = entries.stream()
                .sorted(Comparator.comparing(LogEntry::timestamp))
                .toList();

        List<Alert> alerts = new ArrayList<>();
        for (LogEntry entry : sorted) {
            alerts.addAll(processEntry(entry));
        }

        if (latestObservedTimestamp != null) {
            alerts.addAll(detectSilentServices(latestObservedTimestamp));
        }

        log.info("Processed {} log entries across {} services; raised {} alerts",
                sorted.size(), serviceStates.size(), alerts.size());
        return List.copyOf(alerts);
    }

    /**
     * Ingests a single log entry into its service's sliding windows and returns any immediate
     * latency-spike or error-burst alerts.
     *
     * @param entry log entry to evaluate
     * @return alerts triggered by this entry (possibly empty)
     */
    public List<Alert> processEntry(LogEntry entry) {
        Objects.requireNonNull(entry, "entry must not be null");

        if (latestObservedTimestamp == null || entry.timestamp().isAfter(latestObservedTimestamp)) {
            latestObservedTimestamp = entry.timestamp();
        }

        ServiceState state = serviceStates.computeIfAbsent(
                entry.service(),
                ignored -> new ServiceState(config.windowSize())
        );

        state.lastSeenTimestamp = entry.timestamp();
        state.recordRecentLog(entry);

        List<Alert> raised = new ArrayList<>();

        // 1. Evaluate latency against prior rolling baseline before updating the window
        double latency = entry.latencyMs();
        if (state.latencyWindow.size() >= config.minSamples()) {
            double mean = state.latencyWindow.mean();
            double stdDev = state.latencyWindow.standardDeviation();
            double zScore = state.latencyWindow.positiveZScore(latency, config.minLatencyStdDev());
            if (zScore >= config.zScoreThreshold()) {
                Severity severity = zScore >= config.zScoreThreshold() * 2.0 ? Severity.HIGH : Severity.MEDIUM;
                raised.add(new Alert(
                        nextAlertId(),
                        entry.service(),
                        AlertType.LATENCY_SPIKE,
                        severity,
                        entry.timestamp(),
                        latency,
                        mean,
                        stdDev,
                        zScore,
                        String.format("%s latency spike: %.0f ms (baseline mean %.1f ms, z=%.2f)",
                                entry.service(), latency, mean, zScore),
                        state.snapshotRecentLogs()
                ));
            } else {
                state.latencyWindow.add(latency);
            }
        } else {
            state.latencyWindow.add(latency);
        }

        // 2. Bucketed error-count sliding window
        long bucketIndex = entry.timestamp().getEpochSecond() / config.errorBucketSeconds();
        if (state.currentBucketIndex == Long.MIN_VALUE) {
            state.currentBucketIndex = bucketIndex;
            state.currentBucketTimestamp = entry.timestamp();
        } else if (bucketIndex > state.currentBucketIndex) {
            // Finalize the completed bucket (and any intermediate zero-error buckets)
            finalizeCompletedBuckets(state, bucketIndex);
            state.currentBucketIndex = bucketIndex;
            state.currentBucketTimestamp = entry.timestamp();
            state.currentBucketErrors = 0;
            state.currentBucketAlerted = false;
            state.currentBucketSeverity = null;
        }

        if (entry.isError()) {
            state.currentBucketErrors++;
            state.currentBucketTimestamp = entry.timestamp();
            if (state.errorCountWindow.size() >= config.minSamples()) {
                double mean = state.errorCountWindow.mean();
                double stdDev = state.errorCountWindow.standardDeviation();
                double zScore = state.errorCountWindow.positiveZScore(
                        state.currentBucketErrors, config.minErrorStdDev());
                if (zScore >= config.zScoreThreshold()) {
                    Severity severity = zScore >= config.zScoreThreshold() * 2.0
                            ? Severity.CRITICAL
                            : Severity.HIGH;
                    if (state.currentBucketSeverity == null || severity.rank() > state.currentBucketSeverity.rank()) {
                        state.currentBucketAlerted = true;
                        state.currentBucketSeverity = severity;
                        raised.add(new Alert(
                                nextAlertId(),
                                entry.service(),
                                AlertType.ERROR_BURST,
                                severity,
                                entry.timestamp(),
                                state.currentBucketErrors,
                                mean,
                                stdDev,
                                zScore,
                                String.format("%s error burst: %d errors in %ds bucket (baseline mean %.2f, z=%.2f)",
                                        entry.service(), state.currentBucketErrors, config.errorBucketSeconds(),
                                        mean, zScore),
                                state.snapshotRecentErrors()
                        ));
                    }
                }
            }
        }

        return raised;
    }

    /**
     * Checks all seen services against {@code referenceTime} and emits {@link AlertType#SERVICE_SILENT}
     * alerts for any service whose last log arrived at or before {@code silenceSeconds} ago.
     *
     * @param referenceTime timestamp to measure silence against
     * @return list of silent-service alerts
     */
    public List<Alert> detectSilentServices(Instant referenceTime) {
        Objects.requireNonNull(referenceTime, "referenceTime must not be null");
        List<Alert> silentAlerts = new ArrayList<>();

        for (Map.Entry<String, ServiceState> entry : serviceStates.entrySet()) {
            String service = entry.getKey();
            ServiceState state = entry.getValue();
            if (state.lastSeenTimestamp == null || state.silenceAlertEmitted) {
                continue;
            }
            long silentFor = Duration.between(state.lastSeenTimestamp, referenceTime).getSeconds();
            if (silentFor >= config.silenceSeconds()) {
                state.silenceAlertEmitted = true;
                Severity severity = silentFor >= config.silenceSeconds() * 2L
                        ? Severity.CRITICAL
                        : Severity.HIGH;
                silentAlerts.add(new Alert(
                        nextAlertId(),
                        service,
                        AlertType.SERVICE_SILENT,
                        severity,
                        referenceTime,
                        silentFor,
                        0.0,
                        0.0,
                        0.0,
                        String.format("%s went silent: no logs for %d seconds (last seen %s)",
                                service, silentFor, state.lastSeenTimestamp),
                        state.snapshotRecentLogs()
                ));
            }
        }

        return silentAlerts;
    }

    private void finalizeCompletedBuckets(ServiceState state, long newBucketIndex) {
        // Record the just-finished bucket if it was normal (avoid poisoning baseline with burst buckets)
        if (!state.currentBucketAlerted) {
            state.errorCountWindow.add(state.currentBucketErrors);
        }
        long skippedQuietBuckets = Math.min(newBucketIndex - state.currentBucketIndex - 1, config.windowSize());
        for (long i = 0; i < skippedQuietBuckets; i++) {
            state.errorCountWindow.add(0.0);
        }
    }

    private String nextAlertId() {
        return "ALT-" + alertSequence.getAndIncrement();
    }

    private static final class ServiceState {
        private final RollingStatsWindow latencyWindow;
        private final RollingStatsWindow errorCountWindow;
        private final Deque<LogEntry> recentLogs;
        private final int maxRecentLogs;

        private Instant lastSeenTimestamp;
        private long currentBucketIndex = Long.MIN_VALUE;
        private Instant currentBucketTimestamp;
        private int currentBucketErrors;
        private boolean currentBucketAlerted;
        private Severity currentBucketSeverity;
        private boolean silenceAlertEmitted;

        private ServiceState(int windowSize) {
            this.latencyWindow = new RollingStatsWindow(windowSize);
            this.errorCountWindow = new RollingStatsWindow(windowSize);
            this.maxRecentLogs = Math.min(windowSize, 10);
            this.recentLogs = new ArrayDeque<>(this.maxRecentLogs);
        }

        private void recordRecentLog(LogEntry entry) {
            if (recentLogs.size() >= maxRecentLogs) {
                recentLogs.pollFirst();
            }
            recentLogs.addLast(entry);
            silenceAlertEmitted = false;
        }

        private List<LogEntry> snapshotRecentLogs() {
            return List.copyOf(recentLogs);
        }

        private List<LogEntry> snapshotRecentErrors() {
            List<LogEntry> errors = recentLogs.stream().filter(LogEntry::isError).toList();
            return errors.isEmpty() ? List.copyOf(recentLogs) : errors;
        }
    }
}
