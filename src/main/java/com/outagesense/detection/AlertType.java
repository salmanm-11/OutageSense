package com.outagesense.detection;

/**
 * Categories of anomalies detected by {@link SlidingWindowAnomalyDetector}.
 */
public enum AlertType {
    LATENCY_SPIKE,
    ERROR_BURST,
    SERVICE_SILENT
}
