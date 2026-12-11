package com.outagesense.detection;

/**
 * Configuration parameters for {@link SlidingWindowAnomalyDetector}.
 *
 * @param windowSize         maximum number of samples retained in each {@code ArrayDeque} sliding window
 * @param zScoreThreshold    z-score above which a metric is flagged as anomalous
 * @param minSamples         minimum baseline samples required before raising z-score alerts
 * @param silenceSeconds     seconds without logs after which a service is flagged as silent
 * @param errorBucketSeconds aggregation bucket duration in seconds for counting errors
 * @param minLatencyStdDev   floor applied to latency standard deviation to avoid division by zero
 * @param minErrorStdDev     floor applied to error-count standard deviation to avoid division by zero
 */
public record DetectorConfig(
        int windowSize,
        double zScoreThreshold,
        int minSamples,
        long silenceSeconds,
        long errorBucketSeconds,
        double minLatencyStdDev,
        double minErrorStdDev
) {
    public DetectorConfig {
        if (windowSize < 2) {
            throw new IllegalArgumentException("windowSize must be >= 2");
        }
        if (zScoreThreshold <= 0.0 || Double.isNaN(zScoreThreshold)) {
            throw new IllegalArgumentException("zScoreThreshold must be > 0");
        }
        if (minSamples < 2) {
            throw new IllegalArgumentException("minSamples must be >= 2");
        }
        if (silenceSeconds < 1) {
            throw new IllegalArgumentException("silenceSeconds must be >= 1");
        }
        if (errorBucketSeconds < 1) {
            throw new IllegalArgumentException("errorBucketSeconds must be >= 1");
        }
        if (minLatencyStdDev <= 0.0) {
            throw new IllegalArgumentException("minLatencyStdDev must be > 0");
        }
        if (minErrorStdDev <= 0.0) {
            throw new IllegalArgumentException("minErrorStdDev must be > 0");
        }
    }

    /**
     * Returns sensible defaults matching OutageSense's standard configuration.
     *
     * @return default detector configuration
     */
    public static DetectorConfig defaults() {
        return new DetectorConfig(20, 2.5, 5, 45, 10, 5.0, 0.5);
    }
}
