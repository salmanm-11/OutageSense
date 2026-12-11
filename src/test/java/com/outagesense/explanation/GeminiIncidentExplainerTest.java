package com.outagesense.explanation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.outagesense.detection.Alert;
import com.outagesense.detection.AlertType;
import com.outagesense.detection.Severity;
import com.outagesense.grouping.Incident;
import com.outagesense.ingestion.LogEntry;
import com.outagesense.ingestion.LogLevel;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiIncidentExplainerTest {

    @Test
    void callsGeminiHttpTransportWithRedactedPromptAndParsesResponse() {
        String geminiJson = """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "{\\"summary\\":\\"Payment DB pool exhaustion cascaded to orders.\\",\\"likelyRootCause\\":\\"Unbounded DB connection wait during traffic burst.\\",\\"suggestedNextStep\\":\\"Inspect active DB locks and cap connection timeout.\\"}"
                          }
                        ]
                      }
                    }
                  ]
                }
                """;

        AtomicReference<HttpRequest> capturedRequest = new AtomicReference<>();
        GeminiIncidentExplainer.HttpSender mockSender = request -> {
            capturedRequest.set(request);
            return new GeminiIncidentExplainer.HttpResult(200, geminiJson);
        };

        GeminiIncidentExplainer explainer = new GeminiIncidentExplainer(
                mockSender,
                new ObjectMapper(),
                () -> "test-dummy-key",
                "gemini-2.5-flash",
                Duration.ofSeconds(5),
                new RuleBasedFallbackExplainer()
        );

        Incident incident = sampleIncidentWithSensitiveLog();
        IncidentExplanation explanation = explainer.explain(incident);

        assertEquals(GeminiIncidentExplainer.SOURCE, explanation.source());
        assertEquals("Payment DB pool exhaustion cascaded to orders.", explanation.summary());
        assertTrue(explanation.likelyRootCause().contains("DB connection"));
        assertTrue(explanation.suggestedNextStep().contains("DB locks"));

        HttpRequest sent = capturedRequest.get();
        assertEquals("test-dummy-key", sent.headers().firstValue("x-goog-api-key").orElse(""));
        assertTrue(sent.uri().toString().contains("gemini-2.5-flash:generateContent"));

        String prompt = explainer.buildSafePrompt(incident);
        assertFalse(prompt.contains("secret-pass-99"));
        assertFalse(prompt.contains("bob@example.com"));
        assertTrue(prompt.contains("[REDACTED]"));
        assertTrue(prompt.contains("[REDACTED_EMAIL]"));
    }

    @Test
    void usesFallbackWhenApiKeyMissingWithoutMakingHttpCall() {
        AtomicInteger calls = new AtomicInteger();
        GeminiIncidentExplainer.HttpSender mockSender = request -> {
            calls.incrementAndGet();
            return new GeminiIncidentExplainer.HttpResult(200, "{}");
        };

        GeminiIncidentExplainer explainer = new GeminiIncidentExplainer(
                mockSender,
                new ObjectMapper(),
                () -> null,
                "gemini-2.5-flash",
                Duration.ofSeconds(5),
                new RuleBasedFallbackExplainer()
        );

        IncidentExplanation explanation = explainer.explain(sampleIncidentWithSensitiveLog());

        assertEquals(RuleBasedFallbackExplainer.SOURCE, explanation.source());
        assertFalse(explanation.summary().isBlank());
        assertFalse(explanation.likelyRootCause().isBlank());
        assertFalse(explanation.suggestedNextStep().isBlank());
        assertEquals(0, calls.get());
    }

    @Test
    void usesFallbackWhenGeminiApiErrorsOrTimesOut() {
        GeminiIncidentExplainer.HttpSender failingSender = request -> {
            throw new IOException("Connection timed out");
        };

        GeminiIncidentExplainer explainer = new GeminiIncidentExplainer(
                failingSender,
                new ObjectMapper(),
                () -> "test-dummy-key",
                "gemini-2.5-flash",
                Duration.ofSeconds(2),
                new RuleBasedFallbackExplainer()
        );

        IncidentExplanation explanation = explainer.explain(sampleIncidentWithSensitiveLog());

        assertEquals(RuleBasedFallbackExplainer.SOURCE, explanation.source());
        assertTrue(explanation.likelyRootCause().toLowerCase().contains("database"));
    }

    @Test
    void usesFallbackOnHttpNon2xxResponse() {
        GeminiIncidentExplainer.HttpSender rateLimitedSender =
                request -> new GeminiIncidentExplainer.HttpResult(429, "{\"error\":\"rate limit\"}");

        GeminiIncidentExplainer explainer = new GeminiIncidentExplainer(
                rateLimitedSender,
                new ObjectMapper(),
                () -> "test-dummy-key",
                "gemini-2.5-flash",
                Duration.ofSeconds(2),
                new RuleBasedFallbackExplainer()
        );

        IncidentExplanation explanation = explainer.explain(sampleIncidentWithSensitiveLog());
        assertEquals(RuleBasedFallbackExplainer.SOURCE, explanation.source());
    }

    private Incident sampleIncidentWithSensitiveLog() {
        Instant ts = Instant.parse("2026-12-11T10:01:30Z");
        LogEntry entry = new LogEntry(
                ts,
                "payment-db",
                LogLevel.ERROR,
                "Connection pool exhausted for user bob@example.com password=secret-pass-99",
                1600
        );
        Alert alert = new Alert(
                "ALT-1",
                "payment-db",
                AlertType.ERROR_BURST,
                Severity.CRITICAL,
                ts,
                4,
                0.0,
                0.0,
                8.0,
                "payment-db error burst",
                List.of(entry)
        );
        return new Incident(
                "INC-1",
                "Multi-service incident impacting order-service, payment-db",
                Severity.CRITICAL,
                ts,
                ts,
                Set.of("order-service", "payment-db"),
                List.of(alert),
                List.of(entry),
                null
        );
    }
}
