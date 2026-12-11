package com.outagesense.config;

import com.outagesense.detection.DetectorConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalized configuration properties bound from {@code outagesense.*} in {@code application.yml}.
 */
@ConfigurationProperties(prefix = "outagesense")
public class OutageSenseProperties {

    private String logsDir = "logs";
    private boolean generateSampleLogsOnEmpty = true;
    private Detector detector = new Detector();
    private Grouping grouping = new Grouping();
    private Gemini gemini = new Gemini();

    public String getLogsDir() {
        return logsDir;
    }

    public void setLogsDir(String logsDir) {
        if (logsDir == null || logsDir.isBlank()) {
            throw new IllegalArgumentException("outagesense.logs-dir must not be blank");
        }
        this.logsDir = logsDir.trim();
    }

    public boolean isGenerateSampleLogsOnEmpty() {
        return generateSampleLogsOnEmpty;
    }

    public void setGenerateSampleLogsOnEmpty(boolean generateSampleLogsOnEmpty) {
        this.generateSampleLogsOnEmpty = generateSampleLogsOnEmpty;
    }

    public Detector getDetector() {
        return detector;
    }

    public void setDetector(Detector detector) {
        this.detector = detector == null ? new Detector() : detector;
    }

    public Grouping getGrouping() {
        return grouping;
    }

    public void setGrouping(Grouping grouping) {
        this.grouping = grouping == null ? new Grouping() : grouping;
    }

    public Gemini getGemini() {
        return gemini;
    }

    public void setGemini(Gemini gemini) {
        this.gemini = gemini == null ? new Gemini() : gemini;
    }

    /**
     * Converts bound detector properties into an immutable {@link DetectorConfig}.
     *
     * @return validated detector configuration
     */
    public DetectorConfig toDetectorConfig() {
        return new DetectorConfig(
                detector.getWindowSize(),
                detector.getZScoreThreshold(),
                detector.getMinSamples(),
                detector.getSilenceSeconds(),
                detector.getErrorBucketSeconds(),
                5.0,
                0.5
        );
    }

    public static class Detector {
        private int windowSize = 20;
        private double zScoreThreshold = 2.5;
        private int minSamples = 5;
        private long silenceSeconds = 45;
        private long errorBucketSeconds = 10;

        public int getWindowSize() {
            return windowSize;
        }

        public void setWindowSize(int windowSize) {
            this.windowSize = windowSize;
        }

        public double getZScoreThreshold() {
            return zScoreThreshold;
        }

        public void setZScoreThreshold(double zScoreThreshold) {
            this.zScoreThreshold = zScoreThreshold;
        }

        public int getMinSamples() {
            return minSamples;
        }

        public void setMinSamples(int minSamples) {
            this.minSamples = minSamples;
        }

        public long getSilenceSeconds() {
            return silenceSeconds;
        }

        public void setSilenceSeconds(long silenceSeconds) {
            this.silenceSeconds = silenceSeconds;
        }

        public long getErrorBucketSeconds() {
            return errorBucketSeconds;
        }

        public void setErrorBucketSeconds(long errorBucketSeconds) {
            this.errorBucketSeconds = errorBucketSeconds;
        }
    }

    public static class Grouping {
        private long timeWindowSeconds = 120;

        public long getTimeWindowSeconds() {
            return timeWindowSeconds;
        }

        public void setTimeWindowSeconds(long timeWindowSeconds) {
            if (timeWindowSeconds < 1) {
                throw new IllegalArgumentException("outagesense.grouping.time-window-seconds must be >= 1");
            }
            this.timeWindowSeconds = timeWindowSeconds;
        }
    }

    public static class Gemini {
        private String model = "gemini-2.5-flash";
        private long timeoutSeconds = 10;

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public long getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(long timeoutSeconds) {
            if (timeoutSeconds < 1) {
                throw new IllegalArgumentException("outagesense.gemini.timeout-seconds must be >= 1");
            }
            this.timeoutSeconds = timeoutSeconds;
        }
    }
}
