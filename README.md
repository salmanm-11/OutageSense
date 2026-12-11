# OutageSense

OutageSense is a Java 17 + Spring Boot service that ingests structured application logs, detects latency spikes, error bursts, and silent services using per-service sliding windows, correlates related alerts into prioritized incidents, and explains each incident with Google Gemini (with a deterministic rule-based fallback).

---

## Architecture

```mermaid
flowchart LR
    L["logs/*.log<br/>(or SampleLogGenerator)"] --> R["LogFileReader & LogParser"]
    R --> D["SlidingWindowAnomalyDetector<br/>(ArrayDeque + z-score + silence)"]
    D --> G["IncidentGrouper<br/>(HashMap + PriorityQueue + DependencyGraph)"]
    G --> P["LogRedactor<br/>(PII & secret scrubbing)"]
    P --> E{"GEMINI_API_KEY set?"}
    E -- Yes --> GM["GeminiIncidentExplainer<br/>(java.net.http.HttpClient)"]
    E -- No / Error / Timeout --> FB["RuleBasedFallbackExplainer"]
    GM --> S["IncidentAnalysisService"]
    FB --> S
    S --> API["REST API<br/>/incidents, /incidents/{id}, /health"]
    API --> UI["Web Console (index.html)"]
```

### Core Packages

- **`com.outagesense.ingestion`**: Parses `timestamp, service, level, message, latency_ms` lines (`LogParser`), reads `logs/` chronologically (`LogFileReader`), and generates realistic 4-service outage logs (`SampleLogGenerator`).
- **`com.outagesense.detection`**: Maintains bounded `ArrayDeque`-backed `RollingStatsWindow`s per service, flags latency spikes and bucketed error bursts via z-score, and detects silent services (`SlidingWindowAnomalyDetector`).
- **`com.outagesense.grouping`**: Correlates alerts close in time that share a service or dependency (`ServiceDependencyGraph`, `HashMap`) and ranks incidents by severity (`PriorityQueue`) in `IncidentGrouper`.
- **`com.outagesense.explanation`**: Redacts PII/secrets (`LogRedactor`) and calls the Gemini API via `java.net.http.HttpClient` (`GeminiIncidentExplainer`) with automatic fallback to `RuleBasedFallbackExplainer`.
- **`com.outagesense.api` & `service`**: Exposes `/incidents`, `/incidents/{id}`, `/health`, and the static dashboard at `/`.

---

## Setup & Running Locally

### Prerequisites

- **Java 17** (`java -version` / `javac -version`)
- No global Maven install required—the Maven Wrapper (`mvnw` / `mvnw.cmd`) is included.

### 1. Run Tests

**Windows (PowerShell):**
```powershell
.\mvnw.cmd test
```

**macOS / Linux:**
```bash
chmod +x mvnw
./mvnw test
```

### 2. Configure Gemini API Key (Optional)

OutageSense reads the API key strictly from the `GEMINI_API_KEY` environment variable (never hardcoded). If unset, it automatically uses the rule-based fallback explainer.

**Windows (PowerShell):**
```powershell
$env:GEMINI_API_KEY = "YOUR_GEMINI_API_KEY"
```

**macOS / Linux:**
```bash
export GEMINI_API_KEY="YOUR_GEMINI_API_KEY"
```

### 3. Start the Application

If `logs/` is empty on startup, `SampleLogGenerator` creates `logs/sample-outage.log` for 4 services (`api-gateway`, `auth-service`, `order-service`, `payment-db`) with an injected error burst, latency spike, and silent service.

```powershell
.\mvnw.cmd spring-boot:run
```

Then open:
- Dashboard UI: `http://localhost:8080/`
- Incidents JSON: `http://localhost:8080/incidents`
- Single Incident: `http://localhost:8080/incidents/INC-1`
- Health Check: `http://localhost:8080/health`

### 4. Run with Docker

```bash
docker build -t outagesense .
docker run --rm -p 8080:8080 -e GEMINI_API_KEY="YOUR_GEMINI_API_KEY" outagesense
```

---

## Example Output

### `GET /health`

```json
{
  "status": "UP",
  "logsDirectory": "logs",
  "totalLogsIngested": 151,
  "totalAlertsDetected": 57,
  "totalIncidents": 2,
  "aiMode": "gemini",
  "lastAnalyzedAt": "2026-12-11T10:45:00Z"
}
```

### `GET /incidents` (abbreviated)

```json
[
  {
    "id": "INC-1",
    "title": "Multi-service incident impacting api-gateway, order-service, payment-db",
    "severity": "CRITICAL",
    "startTime": "2026-12-11T10:43:30Z",
    "lastUpdatedTime": "2026-12-11T10:44:10.750Z",
    "affectedServices": ["api-gateway", "order-service", "payment-db"],
    "explanation": {
      "summary": "Connection pool exhaustion and deadlocks in payment-db caused cascading timeouts in order-service and elevated latency in api-gateway.",
      "likelyRootCause": "Database connection pool saturation (100/100 active connections) and transaction deadlocks under load.",
      "suggestedNextStep": "Inspect active database locks, raise or tune pool/query timeouts, and verify circuit breaker settings on order-service.",
      "source": "gemini"
    }
  }
]
```

---

## Limitations

- **Batch startup ingestion**: Reads files in `logs/` when initialized rather than continuously tailing streaming log files or message queues.
- **In-memory storage**: Incidents are held in memory; restarting the application clears prior analysis unless re-read from `logs/`.
- **Static dependency topology**: `ServiceDependencyGraph.defaultTopology()` models the 4 sample services in code rather than loading dynamic service-mesh/OpenTelemetry graphs.
- **Statistical assumptions**: Z-score detection requires `minSamples` (default `5`) baseline entries before alerting and assumes relatively stationary baselines.
- **Best-effort regex redaction**: `LogRedactor` masks common patterns (emails, IPv4s, Bearer tokens, JWTs, key-value secrets, SSNs, card numbers), but custom proprietary token formats should be added before sending production logs to external models.
