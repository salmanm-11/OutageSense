package com.outagesense.ingestion;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable representation of a single parsed application log line.
 *
 * @param timestamp event timestamp in UTC
 * @param service   name of the emitting service (for example, {@code auth-service})
 * @param level     log severity level
 * @param message   log message text
 * @param latencyMs request or operation latency in milliseconds (non-negative)
 */
public record LogEntry(
        Instant timestamp,
        String service,
        LogLevel level,
        String message,
        long latencyMs
) {
    /**
     * Validates all required fields and normalizes string values.
     */
    public LogEntry {
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        if (service == null || service.isBlank()) {
            throw new IllegalArgumentException("service must not be null or blank");
        }
        Objects.requireNonNull(level, "level must not be null");
        if (message == null) {
            throw new IllegalArgumentException("message must not be null");
        }
        if (latencyMs < 0) {
            throw new IllegalArgumentException("latencyMs must be non-negative, got: " + latencyMs);
        }
        service = service.trim();
        message = message.trim();
    }

    /**
     * Returns {@code true} when this log entry represents an error.
     *
     * @return {@code true} if {@code level == LogLevel.ERROR}
     */
    public boolean isError() {
        return level == LogLevel.ERROR;
    }

    /**
     * Formats this entry in the standard {@code timestamp, service, level, message, latency_ms} line format.
     *
     * @return formatted log line
     */
    public String toLogLine() {
        String safeMessage = message.contains(",") || message.contains("\"")
                ? "\"" + message.replace("\"", "\"\"") + "\""
                : message;
        return String.format("%s, %s, %s, %s, %d", timestamp, service, level, safeMessage, latencyMs);
    }
}
