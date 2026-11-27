# DevMind AI

I built DevMind AI because I wanted a practical way to ask questions about the engineering knowledge I already have — READMEs, source and configuration files, API docs, Markdown notes, and PDFs — without getting answers detached from their sources.

I built it for developers who are exploring a codebase, getting familiar with a service, revisiting an implementation decision, or searching through technical documentation. I upload the material I want indexed, wait for ingestion to finish, and then ask questions in plain language. DevMind AI retrieves relevant chunks and returns an answer with citations, so I can check where the information came from.

I treated this as an end-to-end backend project, not just a thin wrapper around an LLM API. I wanted to work through document parsing and chunking, embeddings, vector retrieval, user-scoped data, asynchronous processing and recovery, conversation history, usage limits, and swappable AI providers in one working application.

The same project then went further: it ingests Java/Spring Boot repository ZIPs into an evidence-backed graph — files, types, methods, calls, inheritance, Spring endpoints and JPA entities — and exposes that graph through **WASKEL**, a graph-first architecture intelligence UI at `/app/`. Phase 2 adds behaviour capture and replay plans built from captured evidence. Phase 3 executes those plans in disposable Docker containers, compares real outcomes, and issues a **Change Replay Certificate** that states what ran, what it verified and what remains unknown.

## What I built

- JWT registration and login with stateless API authentication.
- UTF-8 text/code/Markdown and text-based PDF ingestion, configurable character chunking, and content-hash duplicate detection per user.
- Resumable asynchronous embedding ingestion with `PROCESSING`, `READY`, and `FAILED` states plus a retry endpoint.
- PostgreSQL 16 with pgvector, 1536-dimensional vectors, an HNSW cosine index, and user-scoped retrieval.
- Cited chat, recent conversation context, full conversation history, and a database-locked rolling 24-hour request quota.
- Local deterministic hash embeddings and extractive answers by default; no API key is needed.
- Optional OpenAI-compatible embeddings and chat with connect/read timeouts, bounded transient retries, and a maximum output-token setting.
- Secure Java ZIP repository ingestion (size, entry-count, path and extension allowlisting) parsed with JavaParser. Every stored node and edge carries a file, line and trimmed source-line evidence.
- Graph query APIs for search, node detail, incoming/outgoing dependencies, callers, impact, affected tests and Spring request flows.
- Interactive architecture views grouped by type, package or file, with circular-dependency detection (Tarjan SCC), shortest dependency paths, and a node inspector showing annotations, source excerpt and evidence.
- Behaviour capture: scenarios, API exchanges, test evidence, business invariants, and scenario-to-node links (`ENTRY_POINT`, `EXERCISES`, `VERIFIES`, `IMPACTS`).
- Replay foundation: baseline/candidate versions, replay plans built from captured evidence, candidate outcome recording, evidence-only comparison, and a Change Replay Report with findings and explicit limitations.
- Isolated execution: a Docker CLI sandbox with non-root users, a read-only root filesystem, dropped capabilities, `no-new-privileges`, CPU/memory/PID/time limits, restricted networking, read-only source mounts, a controlled writable work directory and cleanup on success, failure and timeout. No Docker socket reaches executed code.
- Controlled replay: baseline and candidate are snapshotted and built independently; the plan's selected Maven tests run offline; the candidate is served and each API scenario is replayed over HTTP with captured status, body and duration.
- Change Replay Certificate: executed and unverified scenarios with reasons, behaviour differences with configurable JSON field exclusions, test results, invariant status, execution errors, environment metadata and source hashes.
- Actuator health, springdoc Swagger UI, Flyway schema migrations, graceful shutdown, and a working Maven wrapper.

Full application simulation and production behaviour prediction are **not implemented**. Execution is an opt-in, isolated replay of a plan's selected tests and API scenarios; it does not simulate arbitrary traffic, multi-request sessions or production data, and it never replays production writes or events.

## WASKEL UI

Three panes: a repository explorer on the left, the interactive architecture graph in the centre, and the WASKEL inspector on the right.

<p align="center">
  <img src="docs/images/waskel-architecture.png" alt="WASKEL architecture graph with inspector" width="100%">
</p>

*Architecture view grouped by type. Selecting `PaymentService` shows its file, its `DEPENDS_ON` edges with the exact source line and declaration for each, and allows zoom, pan, drag and fit.*

<table>
  <tr>
    <td width="50%">
      <img src="docs/images/waskel-api-flow.png" alt="API request flow">
      <p><em>Request flow for <code>POST /api/payments</code>. Every edge carries its stored resolution — <code>ANNOTATION</code> for the Spring mapping, <code>RESOLVED</code> or <code>CONVENTION</code> for calls — and the inspector lists the source line behind each hop.</em></p>
    </td>
    <td width="50%">
      <img src="docs/images/waskel-scenario.png" alt="Behaviour scenario with evidence">
      <p><em>Behaviour scenario <code>Daily transfer limit</code> linked to the endpoint, the service method and the rejecting test. Captures, invariants and test evidence are recorded artifacts, not re-executed code.</em></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/images/waskel-replay-report.png" alt="Change Replay Report">
      <p><em>Change Replay Report for <code>v1.0.0 → v1.1.0-rc</code>: findings, per-scenario comparison and explicit limitations. Execution is <code>NOT_EVALUATED</code> because no isolated engine is wired in this build.</em></p>
    </td>
    <td width="50%">
      <p><strong>Honest by construction.</strong> Every node is written by the JavaParser analyzer from a real repository file; unresolved symbols are omitted, never guessed. Package and file nodes are aggregations of stored nodes. Replay compares recorded evidence only — no repository code is executed and no production behaviour is predicted.</p>
      <p><strong>About these screenshots.</strong> They are real renders of the shipped static UI at <code>/app/</code>, run against the fixture repository <code>src/test/resources/fixtures/payment-service</code>. Node counts, edges and evidence lines come from that repository's source files. The replay figures are manually recorded sample evidence used to exercise the report, not a measured result of any deployment.</p>
    </td>
  </tr>
</table>

## Stack

| Area | Implementation |
| --- | --- |
| Runtime/build | Java 21, Maven 3.9.9 via `mvnw`, Spring Boot 3.4.5 |
| AI integration | Spring AI 1.0.0-M6 core `EmbeddingModel` and `ChatModel` interfaces |
| Persistence | PostgreSQL + pgvector, Spring Data JPA/JDBC, Flyway |
| API | REST, multipart upload, JWT, `application/problem+json` errors |
| API docs/health | springdoc Swagger UI, Spring Boot Actuator |
| Packaging | Multi-stage Dockerfile and Docker Compose |

## Run with Docker Compose

Install Docker Engine or Docker Desktop with the Compose plugin, then run from the project root:

```bash
cp .env.example .env
# Edit .env and replace the development JWT secret.
docker compose up --build -d
docker compose ps
```

Compose starts `pgvector/pgvector:pg16` and the application. It waits for the database healthcheck, and Flyway creates the `vector` extension and application tables on first startup. Database data is kept in the named volume `devmind-pgdata`.

The app is available at `http://localhost:8080` unless `APP_PORT` is changed. The default local AI provider makes no external AI calls.

```bash
curl --fail http://localhost:8080/actuator/health
# Open http://localhost:8080/swagger-ui.html
```

Useful commands:

```bash
docker compose logs -f app
docker compose stop
docker compose down        # Keeps database data.
docker compose down -v     # Deletes the database volume and all data.
```

The committed defaults are for local development. Do not reuse the example JWT secret or database password for a deployment.

## Run locally with Maven

Requirements: JDK 21, a PostgreSQL 16 database with pgvector available, and the Maven wrapper included in this repository. If Docker is available only for the database:

```bash
cp .env.example .env
docker compose up -d db
```

Export the datasource settings in your shell. For Git Bash, macOS, or Linux:

```bash
set -a
. ./.env
set +a
./mvnw spring-boot:run
```

For Windows PowerShell:

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/devmind"
$env:DB_USERNAME = "devmind"
$env:DB_PASSWORD = "devmind"
.\\mvnw.cmd spring-boot:run
```

`JWT_SECRET` and the remaining settings have development defaults; see [Configuration](docs/configuration.md) before changing them. If you change `DB_PORT` for Compose, use that host port in a local `DB_URL`.

## Build and verify

```bash
./mvnw -B verify
java -jar target/devmind-ai-0.1.0.jar
```

The executable JAR still requires a reachable pgvector database. `./mvnw -B test` runs the unit suite without Docker; `./mvnw -B verify` additionally runs the Testcontainers integration tests and therefore requires a working Docker daemon.

Verified locally on 2026-11-27:

- `./mvnw -B test`: **75 tests passed**, no failures or errors (includes the Phase 2 graph and replay unit tests, plus the Phase 3 execution unit tests for Docker flags, workspace extraction, script generation, curl parsing, body diffing and the orchestrator).
- `./mvnw -B -DskipITs verify`: **build successful**, producing `target/devmind-ai-0.1.0.jar`.

Verified in GitHub Actions on 2026-11-27 (Phase 3 commit `e53fc14`, [run 46004697998](https://github.com/rahulwaskale99/devmind-ai/actions/runs/46004697998)):

- `./mvnw -B verify`: **86 tests passed** — 75 unit tests and 11 Testcontainers integration tests (2 application, 2 repository intelligence, 4 architecture intelligence, 3 execution replay) — with no failures or errors.
- Flyway applied V1–V6 to PostgreSQL 16 with pgvector, JPA schema validation passed, and the end-to-end flows succeeded: ZIP upload and analysis, graph queries, architecture groupings, cycle detection, scenario capture, replay planning, candidate recording and the evidence-only report, plus Docker-isolated baseline/candidate builds, selected Maven test execution, HTTP replay, regression detection (failed test and changed JSON body), certificate generation, field exclusions, build failure, serve failure and test timeout handling, and container cleanup.
- The execution integration tests ran against the GitHub-hosted Docker daemon: both sides built in `maven:3.9-eclipse-temurin-21` containers, the candidate was served on a per-run internal network, requests were replayed with `curlimages/curl`, every managed container and network was removed afterwards, and the certificate recorded the real hashes and logs.

Docker was not installed on the preparation machine, so the Docker image, Compose stack and Testcontainers suites were **not run locally**; CI provided the Docker daemon and pgvector service. CI runs caught defects the local suite could not: in Phase 2, `Instant` parameters that pgjdbc cannot infer, a JPA parent insert flushed after its JDBC children, and a phantom `(default)` package in the PACKAGE view; in Phase 3, a constructor `ExecutionWorkspaceFactory` needed `@Autowired` outside its package, the VERIFIES query used a non-existent `n.test` column instead of `n.is_test`, `cp -a` could not preserve times as the unprivileged user, and the offline test run needed a real plan-selected test to warm the Surefire provider. All are fixed above.

## WASKEL architecture intelligence

Open `http://localhost:8080/app/` and sign in. The UI is a static, offline D3 application served by Spring Boot; it uses the same JWT API as every other client.

| Area | What it shows |
| --- | --- |
| Left | Repository selector, graph facts (nodes, edges, types, methods, API endpoints, cycles), explorer search, behaviour scenarios, replay versions and plans |
| Center | Architecture graph grouped by type, package or file; callers; impact; API request flow; circular-dependency components; shortest dependency paths. Zoom, pan, drag and fit are supported. |
| Right | Inspector: file and line range, annotations, source excerpt, incoming/outgoing edges with resolution, a link to every piece of evidence, plus scenario capture forms, the Change Replay Report and the Execution tab (start runs, step logs, scenario outcomes, certificate, graph highlighting) |

Honesty rules enforced by the graph:

- Every node and edge is written by the JavaParser analyzer from a real repository file. Unresolved symbols are omitted, never inferred on the client.
- Package and file nodes are aggregations of stored nodes; edges between them are only edges that already exist between members. Architecture views do not invent relationships.
- Circular dependencies come from Tarjan SCC over stored `DEPENDS_ON`, `EXTENDS` and `IMPLEMENTS` edges. The canvas lists component topology without drawing edges it cannot attribute.
- Request-flow edges expose their stored resolution (`RESOLVED`, `ANNOTATION`, `CONVENTION`); unresolved targets are not rendered.
- Replay comparisons use recorded baseline/candidate evidence; an executed run writes its real candidate outcomes back as `RECORDED` evidence. Missing or unexecuted evidence remains `UNKNOWN` and is listed under unverified scenarios, never reported as passing.

Phase 2 completion demonstrates: upload a Java repository, open its architecture graph, select a class and inspect relationships and evidence, trace an endpoint's request flow, then create a scenario, capture an API exchange, link it to the endpoint node, plan a replay and record a candidate outcome to produce a report.

Phase 3 completion demonstrates, with automated tests in CI: build a known Java fixture in isolation, run its selected test, execute baseline and candidate independently, persist the real results, detect a deliberate regression (`DAILY_LIMIT` lowered from 1000 to 500) through both the failing test and the HTTP comparison, emit a certificate containing only real execution evidence, and exercise failed builds, a candidate that never starts, test timeouts and container cleanup.

## Isolated execution

Execution is off by default. Enable it where the application can reach a Docker daemon and has the `maven:3.9-eclipse-temurin-21` and `curlimages/curl:8.10.1` images available:

```bash
EXECUTION_ENABLED=true ./mvnw spring-boot:run
```

Compose keeps execution disabled: the application container has neither the Docker CLI nor socket access. That is deliberate — enable execution only on a host where the server process is trusted to drive the local daemon.

Start a run from the WASKEL **Execution** tab or `POST /api/v1/repositories/{id}/replay/plans/{planId}/runs`:

| Profile | Stages |
| --- | --- |
| `BUILD_ONLY` | Baseline and candidate prepare and build |
| `BUILD_AND_TESTS` | Adds the plan-selected Maven tests, run offline |
| `FULL` | Adds serving the candidate and replaying each API scenario |

Every workload container runs with `--user 1000:1000`, `--init`, `--cap-drop ALL`, `--security-opt no-new-privileges`, a read-only root filesystem, a `noexec` tmpfs for `/tmp`, `--pids-limit 256`, `--cpus 1.0`, `--memory 768m` and no privilege escalation. Repository source is bind-mounted read-only; only a per-run workspace and Maven cache are writable. Tests run on `--network none`; build and serve use an internal bridge. Containers are labelled and removed after success, failure or timeout, and labelled leftovers are swept at startup.

Only predefined command templates execute (`mvn -DskipTests package`, an offline `mvn test` with a resolved selector, `java -jar` and `curl`). Scenario payloads choose paths and expectations; they never become shell commands. The server never compiles or runs uploaded source in its own process.

A run reports step-by-step evidence (side, phase, status, exit code, duration, log tail) and per-scenario outcomes. The certificate separates **executed** scenarios from **unverified** ones with reasons such as `SERVE_FAILED`, `BUILD_FAILED` or `not executed in this run`; run status is `COMPLETED`, `FAILED` (baseline build failed) or `TIMED_OUT`, and evaluation is `EXECUTED`, `PARTIAL` or `NOT_EVALUATED`. `PARTIAL` is used whenever a timeout occurred, the candidate was not built, or an expected execution was never attempted.

The Docker image build packages the JAR with tests skipped; CI is the test-running path.

## First API flow

1. Register and log in using the curl examples in [API reference](docs/api.md).
2. Upload a supported file. The upload returns `202 Accepted` with `PROCESSING`.
3. Poll `GET /api/v1/documents/{id}` until it is `READY` or `FAILED`.
4. If it is `FAILED`, call `POST /api/v1/documents/{id}/retry` and continue polling.
5. Ask a question with `POST /api/v1/chat`, then read the returned conversation or list prior conversations.

For repository intelligence, upload a `.zip` to `POST /api/v1/repositories`, poll until `READY`, then query `/api/v1/repositories/{id}/graph/...`. Scenarios live under `/api/v1/repositories/{id}/scenarios` and replay plans under `/api/v1/repositories/{id}/replay`.

All document, chat, graph, scenario, and replay routes require `Authorization: Bearer <accessToken>`. Documents, conversations, repositories, scenarios, and plans are scoped to the authenticated user.

## Ingestion recovery

Upload parsing, hashing, and chunk insertion happen in one transaction. After commit, an in-process thread pool embeds only chunks whose vectors are still `NULL`. Completed vectors are retained across failures.

Startup requeues every document left in PROCESSING so chunks without embeddings can resume. A document that reaches `FAILED` requires an explicit retry. The queue is not durable: work lost while the process is down is recovered from database state, not from Redis or Kafka. Multiple application replicas are not a supported deployment mode for this implementation.

## Project layout

| Path | Purpose |
| --- | --- |
| `src/main/java/com/devmind/ai/auth` | Users, BCrypt passwords, JWT issuance and filtering |
| `src/main/java/com/devmind/ai/documents` | Parsing, chunking, status, ingestion, and persistence |
| `src/main/java/com/devmind/ai/ai` | Spring AI provider adapters and local implementations |
| `src/main/java/com/devmind/ai/retrieval` | Query embedding and pgvector search |
| `src/main/java/com/devmind/ai/chat` | Context assembly, cited answers, conversations, and quota |
| `src/main/java/com/devmind/ai/repository` | Secure ZIP ingestion, JavaParser graph analysis, graph queries and architecture views |
| `src/main/java/com/devmind/ai/behaviour` | Behaviour scenarios, captures, test evidence, invariants and graph links |
| `src/main/java/com/devmind/ai/replay` | Replay versions, plans, evidence comparison, report and execution availability |
| `src/main/java/com/devmind/ai/execution` | Isolated Docker sandbox, orchestration, comparison and the Change Replay Certificate |
| `src/main/resources/static/app` | WASKEL D3 UI (HTML, CSS, JS, vendored D3) |
| `src/main/resources/db/migration` | Flyway schema migrations |
| `src/test` | Unit tests and Testcontainers-backed API integration tests |
| `docs` | Architecture, API, and configuration references |

## Current boundaries

Redis, Kafka, AWS deployment, streaming responses, OCR, automatic Git repository crawling, and production hardening are not implemented. The local providers are deterministic baselines, not a claim of general-purpose LLM quality. Ingestion runs in-process and this version is designed for a single application instance.

More detail is in [Architecture](docs/architecture.md), [API reference](docs/api.md), and [Configuration](docs/configuration.md).
