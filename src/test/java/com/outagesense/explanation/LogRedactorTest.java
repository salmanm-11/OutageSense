package com.outagesense.explanation;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogRedactorTest {

    @Test
    void redactsEmailsIpsTokensSecretsAndPii() {
        String raw = "User alice@example.com from 192.168.1.42 failed with Bearer abc.def.ghi "
                + "api_key=supersecret123 ssn=123-45-6789 card 4111-2222-3333-4444";

        String redacted = LogRedactor.redact(raw);

        assertFalse(redacted.contains("alice@example.com"));
        assertFalse(redacted.contains("192.168.1.42"));
        assertFalse(redacted.contains("abc.def.ghi"));
        assertFalse(redacted.contains("supersecret123"));
        assertFalse(redacted.contains("123-45-6789"));
        assertFalse(redacted.contains("4111-2222-3333-4444"));

        assertTrue(redacted.contains("[REDACTED_EMAIL]"));
        assertTrue(redacted.contains("[REDACTED_IP]"));
        assertTrue(redacted.contains("[REDACTED_TOKEN]"));
        assertTrue(redacted.contains("api_key=[REDACTED]"));
        assertTrue(redacted.contains("[REDACTED_PII]"));
        assertTrue(redacted.contains("[REDACTED_CARD]"));
    }

    @Test
    void handlesNullAndSafeOperationalMessages() {
        assertEquals("", LogRedactor.redact(null));
        String safe = "Connection pool exhausted on payment-db";
        assertEquals(safe, LogRedactor.redact(safe));
    }
}
