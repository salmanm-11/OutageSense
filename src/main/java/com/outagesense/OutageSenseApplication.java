package com.outagesense;

import com.outagesense.config.OutageSenseProperties;
import com.outagesense.explanation.GeminiIncidentExplainer;
import com.outagesense.explanation.IncidentExplainer;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

/**
 * Entry point for the OutageSense Spring Boot application.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class OutageSenseApplication {

    /**
     * Starts the OutageSense web server and runs log analysis.
     *
     * @param args CLI arguments
     */
    public static void main(String[] args) {
        SpringApplication.run(OutageSenseApplication.class, args);
    }

    /**
     * Registers the Gemini-backed {@link IncidentExplainer} with automatic rule-based fallback.
     *
     * @param properties externalized application properties
     * @return configured explainer bean
     */
    @Bean
    public IncidentExplainer incidentExplainer(OutageSenseProperties properties) {
        return new GeminiIncidentExplainer(
                properties.getGemini().getModel(),
                properties.getGemini().getTimeoutSeconds()
        );
    }
}
