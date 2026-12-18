<p align="center"><a href="https://github.com/rahulwaskale99"><img src="https://raw.githubusercontent.com/rahulwaskale99/rahulwaskale99/main/gallery/signature.svg" width="145" alt="waskel_ji"></a><br><sub>devmind-ai &nbsp; · &nbsp; <a href="https://rahulwaskale99.github.io/stressframe/?guide=devmind-ai">Quick start &amp; optional AI help</a></sub></p>

# DevMind AI

**Document Q&A and repository analysis for Java/Spring systems.**

DevMind AI is a Spring Boot application with two related capabilities:

- **Document intelligence.** Upload text, Markdown, source code or text-based PDFs; the service chunks, embeds and indexes them, then answers questions with citations. Local deterministic providers work without an API key; OpenAI-compatible providers are optional.
- **WASKEL.** A repository ZIP is parsed into a graph of files, types, methods, calls, Spring endpoints and JPA entities. Behaviour scenarios can be captured from that graph and replayed: with execution enabled, baseline and candidate builds run in isolated containers, selected tests execute, API scenarios replay over HTTP, and the results are compared into a Change Replay Certificate.

## Why I built it

I built DevMind AI for developers who need to query their own engineering documents and verify where an answer came from. Engineering knowledge is spread across READMEs, API references, design notes, source files and configuration. I wanted a focused way to ask questions over that material without treating an unsupported answer as fact.

I use the document side by uploading technical documents and source/configuration files, waiting for indexing to reach `READY`, then asking focused questions and checking the returned citations. When I need to understand a Java/Spring codebase structurally, I upload a repository ZIP and use WASKEL to inspect its source-linked graph. For a change, I can capture behaviour evidence, prepare a baseline/candidate replay plan and, when the optional Docker execution environment is enabled, inspect the resulting Change Replay Certificate.

### Document Q&A workflow

1. Upload a supported text, source, Markdown or text-based PDF file.
2. The service validates and extracts the content, hashes it for per-user duplicate detection, chunks it and stores the chunks.
3. An in-process background task creates embeddings; the document becomes `READY` when all chunks are indexed.
4. A question is embedded and matched against the authenticated user's `READY` chunks in pgvector.
5. The retrieved context is assembled for the selected chat provider, and the answer is saved with citations to its source chunks.

### WASKEL workflow

Upload a Java/Spring repository ZIP, safely extract supported files, analyze Java sources with JavaParser, and explore the resulting evidence-backed graph. Capture scenarios from available evidence, compare baseline and candidate versions, and optionally run selected builds, tests and HTTP scenarios in the isolated Docker environment. The certificate distinguishes executed outcomes from scenarios that remain unverified.


<p align="center">
  <img src="https://github.com/rahulwaskale99/devmind-ai/actions/workflows/ci.yml/badge.svg" alt="CI">
</p>

<p align="center">
  <img src="docs/images/waskel-architecture.png" alt="WASKEL architecture graph with inspector" width="100%">
</p>

## Capabilities

**Documents and chat**

- JWT authentication with user-scoped documents, conversations and repositories.
- UTF-8 text, code, Markdown and text-based PDF ingestion with configurable chunking and content-hash duplicate detection.
- Asynchronous embedding with `PROCESSING`, `READY` and `FAILED` states, resumable after restart, with an explicit retry endpoint.
- PostgreSQL 16 with pgvector, 1536-dimensional vectors and an HNSW cosine index.
- Cited answers, recent-conversation context and a database-locked rolling 24-hour request quota.
- Local hash embeddings and extractive answers by default; optional OpenAI-compatible chat and embeddings with bounded retries.

**Architecture graph**

- Secure ZIP ingestion (size, entry count, path and extension limits) analyzed with JavaParser. Every stored node and edge carries a file, line and trimmed source line as evidence.
- Search, node detail, dependencies, callers, impact, affected tests and Spring request flows.
- Architecture views grouped by type, package or file; cyclic-dependency detection (Tarjan SCC); shortest dependency paths.
- Shared graph-data layer with architecture, service-map, call-graph, impact and request-flow renderers. Cards and edges reuse stored node IDs, source locations and resolution status; unresolved symbols are omitted.
- Request Flow lays endpoints, controllers, services, policy checks, repositories, entities and database tables into stages. Service Map groups types inside package containers and exposes cross-package dependencies.

**Behaviour and replay**

- Scenarios (`API_REQUEST`, `EVENT`, `TEST_FLOW`), captured exchanges, test evidence, business invariants, and typed scenario-to-node links.
- Baseline/candidate replay versions, plans built from existing captures, and evidence-only comparison (`CHANGED`, `FIXED`, `NEW_FAILURE`, `UNCHANGED`, `UNKNOWN`).
- Change Replay Report with findings, severities and explicit limitations.

**Isolated execution**

- A Docker CLI sandbox with non-root users, a read-only root filesystem, dropped capabilities, `no-new-privileges`, CPU/memory/PID/time limits, restricted networking, read-only source mounts and a writable per-run workspace. The Docker socket is never exposed to executed code.
- Baseline and candidate are snapshotted and built independently with no network access. Only predefined command templates run: offline `mvn -DskipTests package`, an offline `mvn test` with a resolved selector, `java -jar` and `curl`. Scenario payloads never become shell commands.
- Change Replay Certificate reporting executed and unverified scenarios with reasons, behaviour differences (with configurable JSON field exclusions), test results, invariant status, execution errors, environment metadata and source hashes.

## Stack

| Area | Implementation |
| --- | --- |
| Runtime/build | Java 21, Maven 3.9.9 via `mvnw`, Spring Boot 3.4.5 |
| AI integration | Spring AI 1.0.0-M6 `EmbeddingModel` and `ChatModel` interfaces |
| Persistence | PostgreSQL + pgvector, Spring Data JPA/JDBC, Flyway |
| API | REST, multipart upload, JWT, `application/problem+json` errors |
| API docs/health | springdoc Swagger UI, Spring Boot Actuator |
| Packaging | Multi-stage Dockerfile and Docker Compose |

## Quick start

### Windows one-click demo

Run [start-waskel.cmd](start-waskel.cmd). The launcher starts Docker Desktop if needed, builds and starts the stack, waits for the health check, and opens `http://localhost:8080/app/`. Upload [demo/payment-service.zip](demo/payment-service.zip) to see a Java repository move through processing to `READY`.

In IntelliJ, import the Maven project with JDK 21 and run `com.devmind.ai.DevMindAiApplication`.

### Docker Compose

Install Docker with the Compose plugin, then:

```bash
cp .env.example .env
# Set a non-default JWT secret in .env.
docker compose up --build -d
docker compose ps
```

Compose starts `pgvector/pgvector:pg16` and the application; Flyway creates the schema on first start. The app listens on `http://localhost:8080` (`APP_PORT` changes it). Data is kept in the `devmind-pgdata` volume.

```bash
curl --fail http://localhost:8080/actuator/health
# Swagger UI: http://localhost:8080/swagger-ui.html
docker compose logs -f app
docker compose down       # keeps database data
docker compose down -v    # deletes the volume
```

Execution is not enabled in Compose: the application container has neither the Docker CLI nor socket access. See [Isolated execution](#isolated-execution).

## Run locally with Maven

Requirements: JDK 21, and PostgreSQL 16 with pgvector (for example the Compose database).

```bash
cp .env.example .env
docker compose up -d db

set -a
. ./.env
set +a
./mvnw spring-boot:run
```

PowerShell:

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/devmind"
$env:DB_USERNAME = "devmind"
$env:DB_PASSWORD = "devmind"
.\mvnw.cmd spring-boot:run
```

`JWT_SECRET` and the other settings have development defaults; see [Configuration](docs/configuration.md). If you change `DB_PORT` for Compose, use that host port in `DB_URL`.

## WASKEL UI

`http://localhost:8080/app/` serves a static D3 application that uses the same JWT API as every other client. Three panes: repository explorer and graph facts on the left, the architecture canvas in the centre, and the inspector on the right.

| Area | Contents |
| --- | --- |
| Left | Repository selector, node/edge/type/method/API/cycle counts, search, behaviour scenarios, replay versions and plans |
| Centre | Architecture (type, package or file), Service Map, call graph, impact, Request Flow, dependency cycles and shortest paths. Drag, zoom, fit and legend filtering are shared across renderers |
| Right | Node inspector with source excerpt and evidence, scenario capture, Change Replay Report, and the Execution tab (runs, step logs, outcomes, certificate, graph highlighting) |

<p align="center">
  <img src="docs/images/waskel-api-flow.png" alt="Request flow with evidence-linked stages" width="49%">
  <img src="docs/images/waskel-service-map.png" alt="Service map with package and type cards" width="49%">
</p>

<p align="center">
  <img src="docs/images/waskel-call-graph.png" alt="Call graph for a selected service" width="49%">
  <img src="docs/images/waskel-package-view.png" alt="Package architecture grouped by package" width="49%">
</p>

Graph data rules:

- Nodes and edges come only from stored analyzer output for real repository files. Package and file nodes aggregate existing nodes; edges between them are edges that already exist between members.
- Request-flow edges expose their stored resolution (`RESOLVED`, `ANNOTATION`, `CONVENTION`); unresolved targets are not rendered.
- Replay compares recorded evidence only. An executed run replaces candidate outcomes with real results tagged `RECORDED`. Missing evidence stays `UNKNOWN` and appears under unverified scenarios.

Screenshots show the WASKEL UI with a sample repository.

## Isolated execution

Execution is opt-in. Enable it on a host where the server process may drive the local Docker daemon, the `maven:3.9-eclipse-temurin-21` and `curlimages/curl:8.10.1` images are available, and a dedicated Maven repository has been preloaded from trusted builds:

```bash
mkdir -p "$HOME/.waskel/maven"
# Populate $HOME/.waskel/maven with the dependencies and Maven plugins your repositories need.
EXECUTION_ENABLED=true \
EXECUTION_MAVEN_CACHE_DIRECTORY="$HOME/.waskel/maven" \
./mvnw spring-boot:run
```

Builds and tests run offline against a fresh per-side copy of that cache. WASKEL never downloads missing dependencies during a run; an incomplete cache fails the build with Maven's offline-resolution error. Only seed the cache from projects and artifacts you trust.

Start a run from the WASKEL **Execution** tab or `POST /api/v1/repositories/{id}/replay/plans/{planId}/runs`.

| Profile | Stages |
| --- | --- |
| `BUILD_ONLY` | Baseline and candidate prepare and build |
| `BUILD_AND_TESTS` | Adds the plan-selected Maven tests, offline |
| `FULL` | Adds serving the candidate and replaying each API scenario |

Workload containers run with `--user 1000:1000`, `--init`, `--cap-drop ALL`, `--security-opt no-new-privileges`, a read-only filesystem, a `noexec` `/tmp`, `--pids-limit 256`, `--cpus 1.0` and `--memory 768m`. Source, staged request bodies and the trusted Maven cache are mounted read-only; builds and tests run with `--network none`. Each side gets a fresh writable work directory and Maven cache. Containers are labelled and removed after success, failure or timeout, with a startup sweep for leftovers.

Run status is `COMPLETED`, `FAILED` or `TIMED_OUT`; evaluation is `EXECUTED`, `PARTIAL` or `NOT_EVALUATED`. The certificate separates executed scenarios from unverified ones (`BUILD_FAILED`, `SERVE_FAILED`, `not executed in this run`, ...). A test that runs and fails is an outcome in `testResults` and `newFailures`, not an execution error. A scenario that was never executed is never reported as passing.

## Verification

```bash
./mvnw -B test     # unit suite, no Docker required
./mvnw -B verify   # adds Testcontainers integration tests; needs Docker and a preloaded execution cache
```

For local `verify`, prepare the fixture cache and point the integration tests at it:

```bash
mkdir -p "$HOME/.waskel" "$HOME/.waskel/maven"
cp -R src/test/resources/fixtures/limits-service "$HOME/.waskel/limits-service"
./mvnw -B -ntp -f "$HOME/.waskel/limits-service/pom.xml" \
  -Dmaven.repo.local="$HOME/.waskel/maven" package
EXECUTION_MAVEN_CACHE_DIRECTORY="$HOME/.waskel/maven" ./mvnw -B verify
```

CI prepares the same cache automatically before the integration suite.

### Current local verification

The working tree was tested on Windows with Docker Desktop and PostgreSQL 16 on 2026-11-28:

| Check | Result |
| --- | --- |
| Full Maven verify | **98 tests passed:** 86 unit tests and 12 Testcontainers integration tests |
| Docker execution | Baseline/candidate builds, selected tests, HTTP replay, regression detection, failure paths and cleanup |
| PostgreSQL | Flyway V1–V7 applied; JPA schema validation and pgvector operations passed |
| Local demo | `payment-service` reached `READY`: 12 files, 10 Java files, 42 graph nodes and 61 edges |
| Static checks | `node --check src/main/resources/static/app/app.js` and `git diff --check` passed |

### CI

GitHub Actions run [46069633460](https://github.com/rahulwaskale99/devmind-ai/actions/runs/46069633460) (`18a2f41`) passed **98 tests: 86 unit tests and 12 Testcontainers integration tests**. It applied Flyway V1–V7 to PostgreSQL 16 with pgvector and covered ZIP ingestion, graph queries, architecture views, replay planning, Docker-isolated builds, selected tests, HTTP replay, regression detection, certificates, field exclusions, build/serve failures, test timeout and cleanup.

## Boundaries

- Full application simulation and production behaviour prediction are not implemented. Execution replays a plan's selected tests and API scenarios; it does not simulate arbitrary traffic, multi-request sessions or production data, and never replays production writes or events.
- The local providers are deterministic baselines, not a general-purpose LLM.
- Ingestion and execution dispatch are in-process; the deployment target is a single application instance.
- Execution builds are offline and depend on an administrator-preloaded Maven cache; repositories with uncached dependencies or plugins cannot build until that cache is prepared.
- Redis, Kafka, AWS deployment, OCR, response streaming and automatic Git crawling are not implemented.

## Project layout

| Path | Purpose |
| --- | --- |
| `src/main/java/com/devmind/ai/auth` | Users, BCrypt passwords, JWT issuance and filtering |
| `src/main/java/com/devmind/ai/documents` | Parsing, chunking, ingestion and persistence |
| `src/main/java/com/devmind/ai/ai` | Spring AI adapters and local providers |
| `src/main/java/com/devmind/ai/retrieval` | Query embedding and pgvector search |
| `src/main/java/com/devmind/ai/chat` | Context assembly, cited answers, conversations and quota |
| `src/main/java/com/devmind/ai/repository` | ZIP ingestion, JavaParser analysis, graph queries and architecture views |
| `src/main/java/com/devmind/ai/behaviour` | Scenarios, captures, test evidence, invariants and graph links |
| `src/main/java/com/devmind/ai/replay` | Versions, plans, evidence comparison and reports |
| `src/main/java/com/devmind/ai/execution` | Docker sandbox, orchestration, comparison and certificates |
| `src/main/resources/static/app` | WASKEL D3 UI |
| `src/main/resources/db/migration` | Flyway migrations |
| `src/test` | Unit and Testcontainers integration tests |

## Documentation

- [Architecture](docs/architecture.md)
- [API reference](docs/api.md)
- [Configuration](docs/configuration.md)
