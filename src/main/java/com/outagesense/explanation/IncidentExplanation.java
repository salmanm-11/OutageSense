package com.outagesense.explanation;

/**
 * Structured explanation describing an {@link com.outagesense.grouping.Incident}.
 *
 * @param summary           concise description of what happened
 * @param likelyRootCause   probable underlying cause
 * @param suggestedNextStep concrete action for an engineer to investigate or mitigate
 * @param source            origin of the explanation (for example, {@code "gemini"} or {@code "rule-based-fallback"})
 */
public record IncidentExplanation(
        String summary,
        String likelyRootCause,
        String suggestedNextStep,
        String source
) {
    public IncidentExplanation {
        if (summary == null || summary.isBlank()) {
            throw new IllegalArgumentException("summary must not be null or blank");
        }
        if (likelyRootCause == null || likelyRootCause.isBlank()) {
            throw new IllegalArgumentException("likelyRootCause must not be null or blank");
        }
        if (suggestedNextStep == null || suggestedNextStep.isBlank()) {
            throw new IllegalArgumentException("suggestedNextStep must not be null or blank");
        }
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("source must not be null or blank");
        }
    }
}
