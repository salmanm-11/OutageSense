package com.outagesense.ingestion;

import java.util.Locale;

/**
 * Supported severity levels for ingested application log lines.
 */
public enum LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR;

    /**
     * Parses a raw log level string (case-insensitive) into a {@link LogLevel}.
     *
     * @param raw the raw level text (for example, {@code "ERROR"} or {@code "warning"})
     * @return the matching {@link LogLevel}
     * @throws IllegalArgumentException if the input is null, blank, or unrecognized
     */
    public static LogLevel fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Log level must not be null or blank");
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if ("WARNING".equals(normalized)) {
            return WARN;
        }
        return switch (normalized) {
            case "DEBUG" -> DEBUG;
            case "INFO" -> INFO;
            case "WARN" -> WARN;
            case "ERROR" -> ERROR;
            default -> throw new IllegalArgumentException("Unknown log level: " + raw);
        };
    }
}
