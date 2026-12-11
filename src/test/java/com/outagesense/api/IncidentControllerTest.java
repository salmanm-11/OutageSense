package com.outagesense.api;

import com.outagesense.explanation.IncidentExplainer;
import com.outagesense.explanation.RuleBasedFallbackExplainer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Path;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class IncidentControllerTest {

    @TempDir
    static Path tempLogsDir;

    @DynamicPropertySource
    static void overrideProperties(DynamicPropertyRegistry registry) {
        registry.add("outagesense.logs-dir", () -> tempLogsDir.toAbsolutePath().toString());
        registry.add("outagesense.generate-sample-logs-on-empty", () -> "true");
    }

    @TestConfiguration
    static class MockExplainerConfig {
        @Bean
        @Primary
        IncidentExplainer deterministicTestExplainer() {
            return new RuleBasedFallbackExplainer();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void returnsHealthStatus() throws Exception {
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("UP")))
                .andExpect(jsonPath("$.totalLogsIngested", greaterThanOrEqualTo(100)))
                .andExpect(jsonPath("$.totalIncidents", greaterThanOrEqualTo(2)));
    }

    @Test
    void listsIncidentsWithExplanationsOrderedBySeverity() throws Exception {
        mockMvc.perform(get("/incidents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].severity", is("CRITICAL")))
                .andExpect(jsonPath("$[0].explanation.source", is(RuleBasedFallbackExplainer.SOURCE)))
                .andExpect(jsonPath("$[1].severity", is("HIGH")));
    }

    @Test
    void returnsIncidentByIdAnd404WhenMissingAnd400WhenInvalid() throws Exception {
        mockMvc.perform(get("/incidents/INC-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is("INC-1")));

        mockMvc.perform(get("/incidents/INC-9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("NOT_FOUND")));

        mockMvc.perform(get("/incidents/invalid$id"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("BAD_REQUEST")));
    }

    @Test
    void servesHtmlDashboardAtRootAndIndex() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));

        mockMvc.perform(get("/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("OutageSense")));
    }
}
