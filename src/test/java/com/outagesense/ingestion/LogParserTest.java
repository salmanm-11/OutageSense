package com.outagesense.ingestion;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogParserTest {

    private final LogParser parser = new LogParser();

    @Test
    void parsesValidStandardLine() {
        String line = "2026-12-11T10:15:30Z, auth-service, INFO, User login succeeded, 24";

        LogEntry entry = parser.parseLine(line);

        assertEquals(Instant.parse("2026-12-11T10:15:30Z"), entry.timestamp());
        assertEquals("auth-service", entry.service());
        assertEquals(LogLevel.INFO, entry.level());
        assertEquals("User login succeeded", entry.message());
        assertEquals(24L, entry.latencyMs());
        assertFalse(entry.isError());
    }

    @Test
    void parsesQuotedMessageContainingCommasAndOffsetTimestamp() {
        String line = "2026-12-11T15:45:30+05:30, payment-db, warning, \"Pool near limit, retrying\", 310";

        LogEntry entry = parser.parseLine(line);

        assertEquals(Instant.parse("2026-12-11T10:15:30Z"), entry.timestamp());
        assertEquals("payment-db", entry.service());
        assertEquals(LogLevel.WARN, entry.level());
        assertEquals("Pool near limit, retrying", entry.message());
        assertEquals(310L, entry.latencyMs());
    }

    @Test
    void parsesUnquotedMessageWithCommas() {
        String line = "2026-12-11T10:15:30Z, order-service, ERROR, Timeout calling payment-db, circuit open, 1250";

        LogEntry entry = parser.parseLine(line);

        assertEquals(LogLevel.ERROR, entry.level());
        assertTrue(entry.isError());
        assertEquals("Timeout calling payment-db, circuit open", entry.message());
        assertEquals(1250L, entry.latencyMs());
    }

    @Test
    void rejectsNegativeLatency() {
        String line = "2026-12-11T10:15:30Z, api-gateway, INFO, Health check, -5";

        assertThrows(IllegalArgumentException.class, () -> parser.parseLine(line));
    }

    @Test
    void rejectsMalformedLinesAndUnclosedQuotes() {
        assertThrows(IllegalArgumentException.class, () -> parser.parseLine("   "));
        assertThrows(IllegalArgumentException.class, () -> parser.parseLine("2026-12-11T10:15:30Z, svc, INFO, missing latency"));
        assertThrows(IllegalArgumentException.class, () -> parser.parseLine("not-a-timestamp, svc, INFO, msg, 10"));
        assertThrows(IllegalArgumentException.class, () -> parser.parseLine("2026-12-11T10:15:30Z, svc, TRACE, msg, 10"));
        assertThrows(IllegalArgumentException.class, () -> parser.parseLine("2026-12-11T10:15:30Z, svc, INFO, \"unclosed, 10"));
    }

    @Test
    void tryParseLineSkipsCommentsBlanksAndMalformedLinesSafely() {
        assertTrue(parser.tryParseLine("# header comment").isEmpty());
        assertTrue(parser.tryParseLine("   ").isEmpty());
        assertTrue(parser.tryParseLine("bad-line").isEmpty());

        Optional<LogEntry> valid = parser.tryParseLine("2026-12-11T10:15:30Z, api-gateway, ERROR, Bad gateway, 900");
        assertTrue(valid.isPresent());
        assertEquals("api-gateway", valid.get().service());
    }
}
