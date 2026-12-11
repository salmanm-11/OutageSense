package com.outagesense.explanation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.outagesense.grouping.Incident;
import com.outagesense.ingestion.LogEntry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Calls the Gemini API via {@link HttpClient} to summarize an {@link Incident}, identify
 * a likely root cause, and recommend a concrete next step.
 *
 * <p>All log lines are scrubbed through {@link LogRedactor} before leaving the application.
 * The API key is read from the {@code GEMINI_API_KEY} environment variable (never hardcoded),
 * and any missing key, HTTP error, timeout, or parse issue cleanly falls back to
 * {@link RuleBasedFallbackExplainer}.
 */
public class GeminiIncidentExplainer implements IncidentExplainer {

    private static final Logger log = LoggerFactory.getLogger(GeminiIncidentExplainer.class);

    public static final String DEFAULT_MODEL = "gemini-2.5-flash";
    public static final String SOURCE = "gemini";
    private static final String BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final int MAX_PROMPT_LOGS = 10;

    /**
     * Minimal HTTP transport abstraction over {@link HttpClient} so unit tests can mock
     * Gemini responses without JDK internal module instrumentation.
     */
    @FunctionalInterface
    public interface HttpSender {
        /**
         * Sends an HTTP request and returns status code + response body.
         *
         * @param request outgoing HTTP request
         * @return response status and body
         * @throws IOException          on network or timeout failure
         * @throws InterruptedException if interrupted while waiting
         */
        HttpResult send(HttpRequest request) throws IOException, InterruptedException;
    }

    /**
     * Immutable HTTP status and text body pair.
     *
     * @param statusCode HTTP response status code
     * @param body       response body text
     */
    public record HttpResult(int statusCode, String body) {
    }

    private final HttpSender httpSender;
    private final ObjectMapper objectMapper;
    private final Supplier<String> apiKeySupplier;
    private final String model;
    private final Duration timeout;
    private final RuleBasedFallbackExplainer fallbackExplainer;

    /**
     * Creates a Gemini explainer reading {@code GEMINI_API_KEY} from the environment.
     *
     * @param model          Gemini model name (for example, {@code gemini-2.5-flash})
     * @param timeoutSeconds HTTP connect and request timeout in seconds
     */
    public GeminiIncidentExplainer(String model, long timeoutSeconds) {
        this(
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(Math.max(1, timeoutSeconds)))
                        .build(),
                new ObjectMapper(),
                () -> System.getenv("GEMINI_API_KEY"),
                model,
                Duration.ofSeconds(Math.max(1, timeoutSeconds)),
                new RuleBasedFallbackExplainer()
        );
    }

    /**
     * Creates an explainer backed by the given {@link HttpClient}.
     *
     * @param httpClient        Java {@link HttpClient} instance
     * @param objectMapper      Jackson mapper
     * @param apiKeySupplier    supplier returning the Gemini API key (may return null/blank)
     * @param model             Gemini model name
     * @param timeout           per-request timeout
     * @param fallbackExplainer fallback explainer when API is unavailable
     */
    public GeminiIncidentExplainer(
            HttpClient httpClient,
            ObjectMapper objectMapper,
            Supplier<String> apiKeySupplier,
            String model,
            Duration timeout,
            RuleBasedFallbackExplainer fallbackExplainer
    ) {
        this(
                request -> {
                    HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                    return new HttpResult(response.statusCode(), response.body());
                },
                objectMapper,
                apiKeySupplier,
                model,
                timeout,
                fallbackExplainer
        );
        Objects.requireNonNull(httpClient, "httpClient must not be null");
    }

    /**
     * Test-friendly constructor accepting a custom {@link HttpSender}.
     *
     * @param httpSender        HTTP transport function
     * @param objectMapper      Jackson mapper
     * @param apiKeySupplier    supplier returning the Gemini API key (may return null/blank)
     * @param model             Gemini model name
     * @param timeout           per-request timeout
     * @param fallbackExplainer fallback explainer when API is unavailable
     */
    public GeminiIncidentExplainer(
            HttpSender httpSender,
            ObjectMapper objectMapper,
            Supplier<String> apiKeySupplier,
            String model,
            Duration timeout,
            RuleBasedFallbackExplainer fallbackExplainer
    ) {
        this.httpSender = Objects.requireNonNull(httpSender, "httpSender must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.apiKeySupplier = Objects.requireNonNull(apiKeySupplier, "apiKeySupplier must not be null");
        this.model = (model == null || model.isBlank()) ? DEFAULT_MODEL : model.trim();
        this.timeout = Objects.requireNonNull(timeout, "timeout must not be null");
        this.fallbackExplainer = Objects.requireNonNull(fallbackExplainer, "fallbackExplainer must not be null");
    }

    /**
     * Returns {@code true} when a non-blank Gemini API key is configured in the environment.
     *
     * @return whether live Gemini calls are enabled
     */
    public boolean isApiKeyConfigured() {
        String key = apiKeySupplier.get();
        return key != null && !key.isBlank();
    }

    @Override
    public IncidentExplanation explain(Incident incident) {
        Objects.requireNonNull(incident, "incident must not be null");

        String apiKey = apiKeySupplier.get();
        if (apiKey == null || apiKey.isBlank()) {
            log.info("GEMINI_API_KEY is not set; using rule-based fallback for incident {}", incident.id());
            return fallbackExplainer.explain(incident);
        }

        try {
            String prompt = buildSafePrompt(incident);
            String requestBody = buildRequestJson(prompt);
            URI endpoint = URI.create(String.format(BASE_URL, model));

            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", apiKey.trim())
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            HttpResult response = httpSender.send(request);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("Gemini API returned HTTP {} for incident {}; falling back to rules",
                        response.statusCode(), incident.id());
                return fallbackExplainer.explain(incident);
            }

            return parseGeminiResponse(response.body(), incident);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Gemini API call interrupted for incident {}; falling back to rules", incident.id());
            return fallbackExplainer.explain(incident);
        } catch (IOException ex) {
            log.warn("Gemini API request failed for incident {} ({}); falling back to rules",
                    incident.id(), ex.getMessage());
            return fallbackExplainer.explain(incident);
        } catch (RuntimeException ex) {
            log.warn("Unexpected error processing Gemini response for incident {} ({}); falling back to rules",
                    incident.id(), ex.getMessage());
            return fallbackExplainer.explain(incident);
        }
    }

    /**
     * Builds a compact, PII- and secret-redacted prompt for the given incident.
     *
     * @param incident incident to describe
     * @return redacted prompt string
     */
    public String buildSafePrompt(Incident incident) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are an SRE incident analyst. Analyze this production incident and respond ONLY with JSON ");
        sb.append("containing keys \"summary\", \"likelyRootCause\", and \"suggestedNextStep\".\n");
        sb.append("Incident ID: ").append(LogRedactor.redact(incident.id())).append('\n');
        sb.append("Severity: ").append(incident.severity()).append('\n');
        sb.append("Affected Services: ").append(String.join(", ", incident.affectedServices())).append('\n');
        sb.append("Window: ").append(incident.startTime()).append(" to ").append(incident.lastUpdatedTime()).append('\n');
        sb.append("Alert Count: ").append(incident.alerts().size()).append('\n');
        sb.append("Relevant Redacted Logs:\n");

        List<LogEntry> logs = incident.sampleLogs();
        int count = Math.min(logs.size(), MAX_PROMPT_LOGS);
        if (count == 0) {
            sb.append("- No log lines captured (service may have gone silent).\n");
        } else {
            for (int i = 0; i < count; i++) {
                LogEntry entry = logs.get(i);
                sb.append(String.format("- [%s] %s %s (%dms): %s%n",
                        entry.timestamp(),
                        LogRedactor.redact(entry.service()),
                        entry.level(),
                        entry.latencyMs(),
                        LogRedactor.redact(entry.message())));
            }
        }
        return sb.toString();
    }

    private String buildRequestJson(String prompt) throws IOException {
        Map<String, Object> payload = Map.of(
                "contents", List.of(
                        Map.of("parts", List.of(Map.of("text", prompt)))
                ),
                "generationConfig", Map.of(
                        "temperature", 0.2,
                        "responseMimeType", "application/json"
                )
        );
        return objectMapper.writeValueAsString(payload);
    }

    private IncidentExplanation parseGeminiResponse(String body, Incident incident) throws IOException {
        JsonNode root = objectMapper.readTree(body);
        JsonNode textNode = root.path("candidates").path(0).path("content").path("parts").path(0).path("text");
        if (textNode.isMissingNode() || textNode.asText().isBlank()) {
            log.warn("Gemini response missing text candidate for incident {}; falling back to rules", incident.id());
            return fallbackExplainer.explain(incident);
        }

        String rawJson = stripMarkdownFences(textNode.asText().trim());
        JsonNode parsed = objectMapper.readTree(rawJson);

        String summary = parsed.path("summary").asText("").trim();
        String rootCause = parsed.path("likelyRootCause").asText("").trim();
        String nextStep = parsed.path("suggestedNextStep").asText("").trim();

        if (summary.isEmpty() || rootCause.isEmpty() || nextStep.isEmpty()) {
            log.warn("Gemini JSON response incomplete for incident {}; falling back to rules", incident.id());
            return fallbackExplainer.explain(incident);
        }

        return new IncidentExplanation(summary, rootCause, nextStep, SOURCE);
    }

    private String stripMarkdownFences(String text) {
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            int lastFence = text.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return text.substring(firstNewline + 1, lastFence).trim();
            }
        }
        return text;
    }
}
