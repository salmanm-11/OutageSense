package com.outagesense.detection;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Bounded sliding window backed by {@link ArrayDeque} that computes a rolling mean,
 * standard deviation, and positive-tail z-score.
 */
public class RollingStatsWindow {

    private final int maxSize;
    private final Deque<Double> values;

    /**
     * Creates a sliding window retaining at most {@code maxSize} values.
     *
     * @param maxSize maximum capacity (must be {@code >= 2})
     */
    public RollingStatsWindow(int maxSize) {
        if (maxSize < 2) {
            throw new IllegalArgumentException("maxSize must be >= 2");
        }
        this.maxSize = maxSize;
        this.values = new ArrayDeque<>(maxSize);
    }

    /**
     * Appends a new sample, evicting the oldest sample if the window is full.
     *
     * @param value metric value to add
     */
    public void add(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException("Metric value must be finite");
        }
        if (values.size() >= maxSize) {
            values.pollFirst();
        }
        values.addLast(value);
    }

    /**
     * Number of samples currently in the window.
     *
     * @return current sample count
     */
    public int size() {
        return values.size();
    }

    /**
     * Computes the arithmetic mean of values currently in the window.
     *
     * @return rolling mean, or {@code 0.0} when empty
     */
    public double mean() {
        if (values.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        return sum / values.size();
    }

    /**
     * Computes the population standard deviation of values currently in the window.
     *
     * @return rolling standard deviation, or {@code 0.0} when fewer than 2 samples exist
     */
    public double standardDeviation() {
        if (values.size() < 2) {
            return 0.0;
        }
        double mean = mean();
        double squaredDiffSum = 0.0;
        for (double v : values) {
            double diff = v - mean;
            squaredDiffSum += diff * diff;
        }
        return Math.sqrt(squaredDiffSum / values.size());
    }

    /**
     * Computes how many standard deviations {@code candidate} lies above the current rolling mean.
     * Values at or below the mean return {@code 0.0}. A minimum standard deviation floor prevents
     * division by zero on constant baselines.
     *
     * @param candidate observed value to evaluate against the current window
     * @param minStdDev minimum standard deviation floor (must be {@code > 0})
     * @return non-negative z-score
     */
    public double positiveZScore(double candidate, double minStdDev) {
        if (minStdDev <= 0.0) {
            throw new IllegalArgumentException("minStdDev must be > 0");
        }
        if (values.isEmpty()) {
            return 0.0;
        }
        double mean = mean();
        if (candidate <= mean) {
            return 0.0;
        }
        double effectiveStdDev = Math.max(standardDeviation(), minStdDev);
        return (candidate - mean) / effectiveStdDev;
    }
}
