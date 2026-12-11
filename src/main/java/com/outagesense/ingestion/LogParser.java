package com.outagesense.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Parses application log lines formatted as:
 * {@code timestamp, service, level, message, latency_ms}.
 *
 * <p>Supports ISO-8601 UTC instants and offset timestamps, as well as quoted messages
 * containing commas. Invalid or malformed lines fail fast in {@link #parseLine(String)}
 * and are safely skipped with a warning in {@link #tryParseLine(String)}.
 */
public class LogParser {

    private static final Logger log = LoggerFactory.getLogger(LogParser.class);
    private static final int EXPECTED_COLUMNS = 5;

    /**
     * Parses a single non-blank log line into a {@link LogEntry}.
     *
     * @param line raw log line
     * @return parsed {@link LogEntry}
     * @throws IllegalArgumentException if the line is blank or malformed
     */
    public LogEntry parseLine(String line) {
        if (line == null || line.isBlank()) {
            throw new IllegalArgumentException("Log line must not be null or blank");
        }

        List<String> tokens = splitCsvAware(line);
        if (tokens.size() < EXPECTED_COLUMNS) {
            throw new IllegalArgumentException(
                    "Expected at least " + EXPECTED_COLUMNS + " comma-separated fields, got " + tokens.size());
        }

        String rawTimestamp = tokens.get(0).trim();
        String service = tokens.get(1).trim();
        String rawLevel = tokens.get(2).trim();
        String rawLatency = tokens.get(tokens.size() - 1).trim();

        // Rejoin middle tokens if an unquoted message happened to contain commas.
        String message = String.join(",", tokens.subList(3, tokens.size() - 1)).trim();
        if (message.isEmpty()) {
            throw new IllegalArgumentException("Log message must not be empty");
        }

        Instant timestamp = parseTimestamp(rawTimestamp);
        LogLevel level = LogLevel.fromString(rawLevel);
        long latencyMs = parseLatency(rawLatency);

        return new LogEntry(timestamp, service, level, message, latencyMs);
    }

    /**
     * Attempts to parse a single log line, returning {@link Optional#empty()} for blank lines,
     * {@code #} comment lines, or malformed lines (which are logged at {@code WARN} level).
     *
     * @param line raw log line
     * @return parsed entry if valid, otherwise empty
     */
    public Optional<LogEntry> tryParseLine(String line) {
        if (line == null || line.isBlank() || line.trim().startsWith("#")) {
            return Optional.empty();
        }
        try {
            return Optional.of(parseLine(line));
        } catch (IllegalArgumentException ex) {
            log.warn("Skipping malformed log line [{}]: {}", summarizeLine(line), ex.getMessage());
            return Optional.empty();
        }
    }

    private Instant parseTimestamp(String raw) {
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("Timestamp must not be empty");
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException ignored) {
            try {
                return OffsetDateTime.parse(raw).toInstant();
            } catch (DateTimeParseException ex) {
                throw new IllegalArgumentException("Invalid ISO-8601 timestamp: " + raw, ex);
            }
        }
    }

    private long parseLatency(String raw) {
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("latency_ms must not be empty");
        }
        try {
            long value = Long.parseLong(raw);
            if (value < 0) {
                throw new IllegalArgumentException("latency_ms must be >= 0, got: " + value);
            }
            return value;
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Invalid numeric latency_ms: " + raw, ex);
        }
    }

    private List<String> splitCsvAware(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }

        if (inQuotes) {
            throw new IllegalArgumentException("Unclosed quote in log line");
        }
        fields.add(current.toString());
        return fields;
    }

    private String summarizeLine(String line) {
        String trimmed = line.trim();
        return trimmed.length() <= 80 ? trimmed : trimmed.substring(0, 77) + "...";
    }
}
