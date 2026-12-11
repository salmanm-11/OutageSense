package com.outagesense.explanation;

import java.util.regex.Pattern;

/**
 * Redacts personal data (PII) and credentials/secrets from log text before it is included
 * in prompts sent to external AI models.
 */
public final class LogRedactor {

    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)(Bearer\\s+)[A-Za-z0-9._\\-+/=]+");
    private static final Pattern JWT_PATTERN =
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\b");
    private static final Pattern SECRET_KV_PATTERN =
            Pattern.compile("(?i)\\b(api[_-]?key|apikey|token|secret|password|passwd|pwd|access[_-]?key|client[_-]?secret)\\s*([=:])\\s*([^\\s,;\"']+)");
    private static final Pattern KNOWN_KEY_PREFIX_PATTERN =
            Pattern.compile("\\b(?:AIza[0-9A-Za-z\\-_]{20,}|AQ\\.[0-9A-Za-z\\-_]{16,}|sk-[0-9A-Za-z\\-_]{16,})\\b");
    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern IPV4_PATTERN =
            Pattern.compile("\\b(?:(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\.){3}(?:25[0-5]|2[0-4]\\d|[01]?\\d\\d?)\\b");
    private static final Pattern SSN_PATTERN =
            Pattern.compile("\\b\\d{3}-\\d{2}-\\d{4}\\b");
    private static final Pattern CARD_PATTERN =
            Pattern.compile("\\b\\d(?:[ -]?\\d){12,18}\\b");

    private LogRedactor() {
    }

    /**
     * Scrubs secrets, tokens, emails, IPv4 addresses, SSNs, and payment card numbers from {@code input}.
     *
     * @param input raw log message or prompt fragment
     * @return redacted string safe to send to an external AI model (empty string if {@code input} is null)
     */
    public static String redact(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String result = input;
        result = BEARER_PATTERN.matcher(result).replaceAll("$1[REDACTED_TOKEN]");
        result = JWT_PATTERN.matcher(result).replaceAll("[REDACTED_JWT]");
        result = SECRET_KV_PATTERN.matcher(result).replaceAll("$1$2[REDACTED]");
        result = KNOWN_KEY_PREFIX_PATTERN.matcher(result).replaceAll("[REDACTED_SECRET]");
        result = EMAIL_PATTERN.matcher(result).replaceAll("[REDACTED_EMAIL]");
        result = IPV4_PATTERN.matcher(result).replaceAll("[REDACTED_IP]");
        result = SSN_PATTERN.matcher(result).replaceAll("[REDACTED_PII]");
        result = CARD_PATTERN.matcher(result).replaceAll("[REDACTED_CARD]");
        return result;
    }
}
