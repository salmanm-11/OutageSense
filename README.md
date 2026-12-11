# OutageSense

[![CI](https://github.com/salmanm-11/OutageSense/actions/workflows/ci.yml/badge.svg)](https://github.com/salmanm-11/OutageSense/actions/workflows/ci.yml)
![Java 17](https://img.shields.io/badge/Java-17-orange)
![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4.1-brightgreen)
![Maven Wrapper](https://img.shields.io/badge/Build-Maven-blue)

**OutageSense** is a Java 17 + Spring Boot service that turns noisy application logs into prioritized, human-readable outage reports. It ingests structured log files, detects latency spikes, error bursts, and silent services using per-service sliding windows (`ArrayDeque`), groups correlated alerts into incidents (`HashMap` + `PriorityQueue`), redacts sensitive data, and generates root-cause explanations via the Gemini API (`java.net.http.HttpClient`) with an automatic rule-based fallback.

---

## Why OutageSense?

During an incident, a single failing database can trigger dozens of downstream timeouts and latency alerts across multiple microservices. Reading raw logs line-by-line slows down triage. OutageSense automates the first 5 minutes of on-call investigation:

1. **Detects** statistical anomalies per service (not static hardcoded thresholds).
2. **Correlates** cascading alerts across dependent services into a single ranked `Incident`.
3. **Protects** secrets and PII before anything leaves your network.
4. **Explains** what broke, why it likely broke, and what to check next—even offline when no AI API key is available.

---

## Architecture

```mermaid
flowchart LR
    subgraph Ingestion
        L["logs/*.log<br/>(or SampleLogGenerator)"] --> R["LogFileReader"]
        R --> P["LogParser<br/>(CSV + ISO-8601 validation)"]
    end

    subgraph Detection
        P --> D["SlidingWindowAnomalyDetector<br/>(ArrayDeque per service)"]
        D --> A1["LATENCY_SPIKE (z-score)"]
        D --> A2["ERROR_BURST (bucket z-score)"]
        D --> A3["SERVICE_SILENT (gap >= N sec)"]
    end

    subgraph Correlation
        A1 & A2 & A3 --> G["IncidentGrouper<br/>(HashMap + PriorityQueue)"]
        T["ServiceDependencyGraph<br/>(api-gateway -> order-service -> payment-db)"] --> G
    end

    subgraph Explanation
        G --> RED["LogRedactor<br/>(strips PII, tokens, keys)"]
        RED --> CHK{"GEMINI_API_KEY<br/>configured?"}
        CHK -- Yes --> GEM["GeminiIncidentExplainer<br/>(HttpClient + timeout)"]
        CHK -- No / Failure --> FB["RuleBasedFallbackExplainer"]
    end

    subgraph Serving
        GEM & FB --> SVC["IncidentAnalysisService"]
        SVC --> REST["REST API<br/>/incidents, /incidents/{id}, /health"]
        REST --> UI["Web Console (index.html)"]
    end
```

### How Each Stage Works

| Stage | Key Classes | Core Data Structures & Logic |
| :--- | :--- | :--- |
| **1. Ingestion** | `LogParser`, `LogFileReader`, `SampleLogGenerator` | Parses `timestamp, service, level, message, latency_ms` (supporting quoted commas and UTC/offset timestamps), skips malformed lines with SLF4J warnings, and sorts chronologically. |
| **2. Detection** | `RollingStatsWindow`, `SlidingWindowAnomalyDetector` | Uses bounded `ArrayDeque<Double>` windows per service for rolling mean/std-dev and positive-tail z-scores on latency and 10-second error buckets; flags `SERVICE_SILENT` after `silenceSeconds`. |
| **3. Grouping** | `IncidentGrouper`, `ServiceDependencyGraph`, `Incident` | Uses `HashMap` indexes to merge alerts occurring within `timeWindowSeconds` that share a service or dependency (including bridging split chains), then orders incidents by severity using a `PriorityQueue`. |
| **4. Explanation** | `LogRedactor`, `GeminiIncidentExplainer`, `RuleBasedFallbackExplainer` | Masks emails, IPv4s, Bearer tokens, JWTs, API keys, passwords, SSNs, and card numbers; calls Gemini via `HttpClient` with `x-goog-api-key` header and falls back deterministically on missing key, timeout, or HTTP error. |
| **5. API & UI** | `IncidentController`, `GlobalExceptionHandler`, `index.html` | Serves `/incidents`, `/incidents/{id}`, `/health`, and a zero-dependency web dashboard at `/`. |

---

## Log Format & Sample Scenario

OutageSense expects comma-separated lines in `logs/*.log` (`.log`, `.csv`, or `.txt`):

```text
# timestamp, service, level, message, latency_ms
2026-12-11T10:00:00Z, api-gateway, INFO, GET /v1/orders completed 200 OK, 34
2026-12-11T10:01:30Z, payment-db, ERROR, Connection pool exhausted: 100/100 active connections, 1840
2026-12-11T10:01:35Z, order-service, ERROR, Failed to persist order due to payment-db timeout, 1420
```

If `logs/` is empty at startup (and `outagesense.generate-sample-logs-on-empty: true`), `SampleLogGenerator` writes `logs/sample-outage.log` covering 4 services over a 180-second timeline with three injected failures:
- **Error burst:** `payment-db` and `order-service` emit repeated `ERROR` bursts.
- **Latency spike:** `api-gateway` and `order-service` jump from ~30–60 ms baselines to 850–2,300 ms.
- **Silent service:** `auth-service` stops emitting logs for the last 65 seconds.

---

## Quick Start

### Prerequisites

- **Java 17** (`java -version` and `javac -version`)
- No global Maven install required—use the included Maven Wrapper (`mvnw.cmd` on Windows, `./mvnw` on macOS/Linux).

### 1. Run the Test Suite

```powershell
# Windows (PowerShell)
.\mvnw.cmd test
```

```bash
# macOS / Linux
chmod +x mvnw
./mvnw test
```

### 2. Set `GEMINI_API_KEY` (Optional)

OutageSense reads the API key strictly from the `GEMINI_API_KEY` environment variable (never hardcoded). If omitted, the app seamlessly uses `RuleBasedFallbackExplainer`.

```powershell
# Windows (PowerShell)
$env:GEMINI_API_KEY = "YOUR_GEMINI_API_KEY"
```

```bash
# macOS / Linux
export GEMINI_API_KEY="YOUR_GEMINI_API_KEY"
```

### 3. Run Locally

```powershell
.\mvnw.cmd spring-boot:run
```

Open **`http://localhost:8080/`** in your browser to view the OutageSense Incident Console.

### 4. Run with Docker

```bash
docker build -t outagesense .
docker run --rm -p 8080:8080 -e GEMINI_API_KEY="YOUR_GEMINI_API_KEY" outagesense
```

To analyze your own log files, mount a local directory containing `.log` files:

```bash
docker run --rm -p 8080:8080 -v "$(pwd)/my-logs:/app/logs" -e GEMINI_API_KEY="YOUR_GEMINI_API_KEY" outagesense
```

---

## REST API Reference & Example Output

| Method & Path | Description |
| :--- | :--- |
| `GET /` | Static HTML dashboard displaying health metrics, severity badges, AI explanations, and sample logs. |
| `GET /incidents` | Returns all detected incidents ordered by severity (`CRITICAL` → `LOW`). Supports optional `?severity=CRITICAL`. |
| `GET /incidents/{id}` | Returns a single incident (e.g., `/incidents/INC-1`), `404` if not found, `400` on invalid ID format. |
| `GET /health` | Returns pipeline status, log/alert/incident counts, active AI mode (`gemini` or `rule-based-fallback`), and timestamp. |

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
      "summary": "Connection pool exhaustion and deadlocks in payment-db caused cascading order-service errors and elevated api-gateway latency.",
      "likelyRootCause": "Database connection pool saturation (100/100 active connections) and transaction deadlocks under load.",
      "suggestedNextStep": "Inspect active DB locks and slow queries, cap connection wait timeouts, and verify circuit breaker thresholds on order-service.",
      "source": "gemini"
    }
  },
  {
    "id": "INC-2",
    "title": "auth-service went silent",
    "severity": "HIGH",
    "startTime": "2026-12-11T10:45:00Z",
    "lastUpdatedTime": "2026-12-11T10:45:00Z",
    "affectedServices": ["auth-service"],
    "explanation": {
      "summary": "auth-service stopped emitting logs during the observed window (HIGH severity).",
      "likelyRootCause": "The service process likely crashed, deadlocked, lost network connectivity, or its log shipper stopped.",
      "suggestedNextStep": "Check container/process health, liveness probes, and recent deployments for auth-service.",
      "source": "rule-based-fallback"
    }
  }
]
```

---

## Configuration (`application.yml`)

| Property | Default | Description |
| :--- | :--- | :--- |
| `outagesense.logs-dir` | `logs` | Directory scanned for `.log`, `.csv`, and `.txt` files. |
| `outagesense.generate-sample-logs-on-empty` | `true` | Generates `sample-outage.log` when `logs-dir` contains no logs. |
| `outagesense.detector.window-size` | `20` | Max samples kept in each `ArrayDeque` sliding window. |
| `outagesense.detector.z-score-threshold` | `2.5` | Z-score threshold to trigger latency or error-burst alerts. |
| `outagesense.detector.min-samples` | `5` | Baseline sample count required before alerting. |
| `outagesense.detector.silence-seconds` | `45` | Inactivity threshold before raising `SERVICE_SILENT`. |
| `outagesense.detector.error-bucket-seconds` | `10` | Bucket size (seconds) for aggregating error counts. |
| `outagesense.grouping.time-window-seconds` | `120` | Max gap between related alerts merged into one `Incident`. |
| `outagesense.gemini.model` | `gemini-2.5-flash` | Gemini model passed to `generateContent`. |
| `outagesense.gemini.timeout-seconds` | `10` | Connect and request timeout for Gemini HTTP calls. |

---

## Security & Safety

- **No secrets in code:** `GEMINI_API_KEY` is read exclusively from the environment and transmitted in the `x-goog-api-key` HTTP header (never in URLs or logs).
- **Pre-AI redaction:** `LogRedactor` scrubs emails, IPv4 addresses, Bearer tokens, JWTs, `password=`/`api_key=` pairs, SSNs, and payment card numbers before building prompts.
- **Input validation & error isolation:** Malformed log lines are skipped with warnings; invalid incident IDs return HTTP `400`; missing incidents return HTTP `404`; Gemini failures or timeouts gracefully degrade to `RuleBasedFallbackExplainer`.

---

## Project Structure & Tests

```text
OutageSense/
├── .github/workflows/ci.yml               # GitHub Actions: builds & runs tests on every push
├── Dockerfile                             # Multi-stage Java 17 build -> non-root JRE image
├── pom.xml                                # Spring Boot 3.4.1, Java 17, JUnit 5, ByteBuddy agent config
├── src/main/java/com/outagesense/
│   ├── ingestion/                         # LogEntry, LogLevel, LogParser, LogFileReader, SampleLogGenerator
│   ├── detection/                         # RollingStatsWindow, SlidingWindowAnomalyDetector, Alert, Severity
│   ├── grouping/                          # ServiceDependencyGraph, IncidentGrouper, Incident
│   ├── explanation/                       # LogRedactor, GeminiIncidentExplainer, RuleBasedFallbackExplainer
│   ├── service/                           # IncidentAnalysisService
│   ├── config/                            # OutageSenseProperties
│   └── api/                               # IncidentController, GlobalExceptionHandler
├── src/main/resources/
│   ├── application.yml
│   └── static/index.html                  # Incident console UI
└── src/test/java/com/outagesense/         # 27 JUnit 5 + MockMvc tests (AI HTTP calls mocked)
```

Test coverage across 7 test classes (`27` tests total):
- `LogParserTest` & `SampleLogGeneratorTest` — valid/quoted/unquoted-comma parsing, negative latency, malformed lines, 4-service failure generation, and file round-trip.
- `SlidingWindowAnomalyDetectorTest` — latency spikes, error bursts, service silence, `ArrayDeque` eviction, and zero-variance baselines.
- `IncidentGrouperTest` — dependency correlation, bridged incident merging, time-window separation, and `PriorityQueue` severity ordering.
- `LogRedactorTest` & `GeminiIncidentExplainerTest` — secret/PII scrubbing, mocked HTTP transport response parsing, missing-key fallback, timeout fallback, and HTTP 429 fallback.
- `IncidentControllerTest` — end-to-end Spring Boot `MockMvc` tests for `/health`, `/incidents`, `/incidents/{id}` (`200`, `404`, `400`), and `/` dashboard delivery.

---

## Limitations

- **Startup batch ingestion:** Reads files in `logs/` on startup rather than continuously tailing streaming files or subscribing to Kafka/Syslog.
- **In-memory state:** Analyzed incidents live in memory and reset on application restart.
- **Static service topology:** `ServiceDependencyGraph.defaultTopology()` models the 4 sample services in code rather than discovering dependencies dynamically from traces.
- **Stationary baseline assumption:** Z-score detection requires `minSamples` warm-up entries and assumes normal traffic is roughly stationary within the sliding window.
- **Best-effort regex redaction:** `LogRedactor` covers common PII and credential patterns, but custom internal token formats should be added before sending production logs to external AI services.
