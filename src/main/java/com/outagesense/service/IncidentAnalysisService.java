package com.outagesense.service;

import com.outagesense.config.OutageSenseProperties;
import com.outagesense.detection.Alert;
import com.outagesense.detection.DetectorConfig;
import com.outagesense.detection.Severity;
import com.outagesense.detection.SlidingWindowAnomalyDetector;
import com.outagesense.explanation.GeminiIncidentExplainer;
import com.outagesense.explanation.IncidentExplainer;
import com.outagesense.explanation.IncidentExplanation;
import com.outagesense.explanation.RuleBasedFallbackExplainer;
import com.outagesense.grouping.Incident;
import com.outagesense.grouping.IncidentGrouper;
import com.outagesense.grouping.ServiceDependencyGraph;
import com.outagesense.ingestion.LogEntry;
import com.outagesense.ingestion.LogFileReader;
import com.outagesense.ingestion.SampleLogGenerator;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Orchestrates the OutageSense pipeline: log ingestion, sliding-window anomaly detection,
 * incident grouping, and AI/fallback explanation generation.
 */
@Service
public class IncidentAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(IncidentAnalysisService.class);

    private final OutageSenseProperties properties;
    private final LogFileReader logFileReader;
    private final SampleLogGenerator sampleLogGenerator;
    private final IncidentExplainer incidentExplainer;
    private final AtomicReference<AnalysisSnapshot> snapshotRef = new AtomicReference<>(AnalysisSnapshot.empty());

    /**
     * Constructs the analysis service with Spring-managed properties and explainer.
     *
     * @param properties        application configuration
     * @param incidentExplainer AI or fallback incident explainer
     */
    @Autowired
    public IncidentAnalysisService(
            OutageSenseProperties properties,
            IncidentExplainer incidentExplainer
    ) {
        this(properties, new LogFileReader(), new SampleLogGenerator(), incidentExplainer);
    }

    /**
     * Package/test-friendly constructor for injecting custom ingestion collaborators.
     *
     * @param properties         application configuration
     * @param logFileReader      reader for log files
     * @param sampleLogGenerator synthetic log generator
     * @param incidentExplainer  AI or fallback incident explainer
     */
    public IncidentAnalysisService(
            OutageSenseProperties properties,
            LogFileReader logFileReader,
            SampleLogGenerator sampleLogGenerator,
            IncidentExplainer incidentExplainer
    ) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.logFileReader = Objects.requireNonNull(logFileReader, "logFileReader must not be null");
        this.sampleLogGenerator = Objects.requireNonNull(sampleLogGenerator, "sampleLogGenerator must not be null");
        this.incidentExplainer = Objects.requireNonNull(incidentExplainer, "incidentExplainer must not be null");
    }

    /**
     * Runs initial log ingestion and incident analysis on application startup.
     */
    @PostConstruct
    public void initialize() {
        refreshAnalysis();
    }

    /**
     * Re-reads log files from the configured directory, detects anomalies, groups incidents,
     * and generates explanations for each incident.
     *
     * @return number of incidents identified
     */
    public int refreshAnalysis() {
        Path logsDirectory = Path.of(properties.getLogsDir());
        List<LogEntry> entries = logFileReader.readDirectory(logsDirectory);

        if (entries.isEmpty() && properties.isGenerateSampleLogsOnEmpty()) {
            Path sampleFile = logsDirectory.resolve("sample-outage.log");
            try {
                log.info("No log files found in {}; generating sample outage logs at {}",
                        logsDirectory, sampleFile);
                entries = sampleLogGenerator.writeSampleFile(sampleFile, Instant.now().minusSeconds(180));
            } catch (IOException ex) {
                log.warn("Could not write sample log file to {} ({}); falling back to in-memory scenario",
                        sampleFile, ex.getMessage());
                entries = sampleLogGenerator.generateScenario(Instant.now().minusSeconds(180));
            }
        }

        DetectorConfig detectorConfig = properties.toDetectorConfig();
        SlidingWindowAnomalyDetector detector = new SlidingWindowAnomalyDetector(detectorConfig);
        List<Alert> alerts = detector.detectAll(entries);

        IncidentGrouper grouper = new IncidentGrouper(
                ServiceDependencyGraph.defaultTopology(),
                properties.getGrouping().getTimeWindowSeconds()
        );
        List<Incident> grouped = grouper.group(alerts);

        Map<String, Incident> byId = new LinkedHashMap<>();
        List<Incident> explained = grouped.stream()
                .map(incident -> {
                    IncidentExplanation explanation = incidentExplainer.explain(incident);
                    Incident enriched = incident.withExplanation(explanation);
                    byId.put(enriched.id(), enriched);
                    return enriched;
                })
                .toList();

        snapshotRef.set(new AnalysisSnapshot(
                entries.size(),
                alerts.size(),
                List.copyOf(explained),
                Map.copyOf(byId),
                Instant.now()
        ));

        log.info("Analysis complete: {} logs -> {} alerts -> {} incidents",
                entries.size(), alerts.size(), explained.size());
        return explained.size();
    }

    /**
     * Returns all analyzed incidents ordered by severity, optionally filtered by {@link Severity}.
     *
     * @param severityFilter optional severity filter (null returns all)
     * @return immutable list of incidents
     */
    public List<Incident> getIncidents(Severity severityFilter) {
        List<Incident> all = snapshotRef.get().incidents();
        if (severityFilter == null) {
            return all;
        }
        return all.stream()
                .filter(incident -> incident.severity() == severityFilter)
                .toList();
    }

    /**
     * Looks up a single incident by ID.
     *
     * @param id incident identifier (for example, {@code INC-1})
     * @return matching incident if found
     */
    public Optional<Incident> findIncidentById(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Incident ID must not be blank");
        }
        return Optional.ofNullable(snapshotRef.get().incidentsById().get(id.trim()));
    }

    /**
     * Returns current service health and pipeline summary metrics.
     *
     * @return immutable {@link HealthStatus} snapshot
     */
    public HealthStatus getHealthStatus() {
        AnalysisSnapshot snapshot = snapshotRef.get();
        String aiMode = (incidentExplainer instanceof GeminiIncidentExplainer gemini && gemini.isApiKeyConfigured())
                ? GeminiIncidentExplainer.SOURCE
                : RuleBasedFallbackExplainer.SOURCE;

        return new HealthStatus(
                "UP",
                properties.getLogsDir(),
                snapshot.totalLogsIngested(),
                snapshot.totalAlertsDetected(),
                snapshot.incidents().size(),
                aiMode,
                snapshot.lastAnalyzedAt()
        );
    }

    /**
     * Summary returned by {@code GET /health}.
     */
    public record HealthStatus(
            String status,
            String logsDirectory,
            int totalLogsIngested,
            int totalAlertsDetected,
            int totalIncidents,
            String aiMode,
            Instant lastAnalyzedAt
    ) {
    }

    private record AnalysisSnapshot(
            int totalLogsIngested,
            int totalAlertsDetected,
            List<Incident> incidents,
            Map<String, Incident> incidentsById,
            Instant lastAnalyzedAt
    ) {
        private static AnalysisSnapshot empty() {
            return new AnalysisSnapshot(0, 0, List.of(), Map.of(), Instant.EPOCH);
        }
    }
}
