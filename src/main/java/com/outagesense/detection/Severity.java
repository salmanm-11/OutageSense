package com.outagesense.detection;

/**
 * Alert and incident severity levels ordered from lowest to highest impact.
 */
public enum Severity {
    LOW(1),
    MEDIUM(2),
    HIGH(3),
    CRITICAL(4);

    private final int rank;

    Severity(int rank) {
        this.rank = rank;
    }

    /**
     * Numeric rank used for comparing severities ({@code CRITICAL} &gt; {@code HIGH} &gt; {@code MEDIUM} &gt; {@code LOW}).
     *
     * @return integer rank
     */
    public int rank() {
        return rank;
    }

    /**
     * Returns the higher severity between {@code a} and {@code b}.
     *
     * @param a first severity
     * @param b second severity
     * @return whichever severity has the higher rank
     */
    public static Severity max(Severity a, Severity b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.rank >= b.rank ? a : b;
    }
}
