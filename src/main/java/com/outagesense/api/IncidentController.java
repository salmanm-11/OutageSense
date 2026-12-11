package com.outagesense.api;

import com.outagesense.detection.Severity;
import com.outagesense.grouping.Incident;
import com.outagesense.service.IncidentAnalysisService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * REST endpoints exposing detected incidents, incident details, and service health.
 */
@RestController
public class IncidentController {

    private static final Pattern SAFE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

    private final IncidentAnalysisService analysisService;

    /**
     * Creates the REST controller backed by {@link IncidentAnalysisService}.
     *
     * @param analysisService incident analysis pipeline service
     */
    public IncidentController(IncidentAnalysisService analysisService) {
        this.analysisService = Objects.requireNonNull(analysisService, "analysisService must not be null");
    }

    /**
     * Lists detected incidents ordered by severity (highest first), with optional
     * {@code severity} query parameter filtering.
     *
     * @param severity optional severity filter (for example, {@code CRITICAL})
     * @return ordered list of incidents
     */
    @GetMapping("/incidents")
    public List<Incident> listIncidents(@RequestParam(name = "severity", required = false) String severity) {
        Severity filter = parseOptionalSeverity(severity);
        return analysisService.getIncidents(filter);
    }

    /**
     * Returns a single incident by ID, or HTTP 404 if no matching incident exists.
     *
     * @param id incident identifier (for example, {@code INC-1})
     * @return matching {@link Incident}
     */
    @GetMapping("/incidents/{id}")
    public Incident getIncident(@PathVariable("id") String id) {
        if (id == null || !SAFE_ID_PATTERN.matcher(id.trim()).matches()) {
            throw new IllegalArgumentException("Invalid incident ID format");
        }
        String normalized = id.trim();
        return analysisService.findIncidentById(normalized)
                .orElseThrow(() -> new IncidentNotFoundException(normalized));
    }

    /**
     * Returns service health and ingestion/detection summary metrics.
     *
     * @return {@link IncidentAnalysisService.HealthStatus}
     */
    @GetMapping("/health")
    public IncidentAnalysisService.HealthStatus health() {
        return analysisService.getHealthStatus();
    }

    private Severity parseOptionalSeverity(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Severity.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported severity filter: " + raw);
        }
    }
}
