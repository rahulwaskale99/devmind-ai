# DevMind AI

I built DevMind AI because I wanted a practical way to ask questions about the engineering knowledge I already have — READMEs, source and configuration files, API docs, Markdown notes, and PDFs — without getting answers detached from their sources.

I built it for developers who are exploring a codebase, getting familiar with a service, revisiting an implementation decision, or searching through technical documentation. I upload the material I want indexed, wait for ingestion to finish, and then ask questions in plain language. DevMind AI retrieves relevant chunks and returns an answer with citations, so I can check where the information came from.

I treated this as an end-to-end backend project, not just a thin wrapper around an LLM API. I wanted to work through document parsing and chunking, embeddings, vector retrieval, user-scoped data, asynchronous processing and recovery, conversation history, usage limits, and swappable AI providers in one working application.

## What I built

- JWT registration and login with stateless API authentication.
- UTF-8 text/code/Markdown and text-based PDF ingestion, configurable character chunking, and content-hash duplicate detection per user.
- Resumable asynchronous embedding ingestion with `PROCESSING`, `READY`, and `FAILED` states plus a retry endpoint.
- PostgreSQL 16 with pgvector, 1536-dimensional vectors, an HNSW cosine index, and user-scoped retrieval.
- Cited chat, recent conversation context, full conversation history, and a database-locked rolling 24-hour request quota.
- Local deterministic hash embeddings and extractive answers by default; no API key is needed.
- Optional OpenAI-compatible embeddings and chat with connect/read timeouts, bounded transient retries, and a maximum output-token setting.
- Actuator health, springdoc Swagger UI, Flyway schema migrations, graceful shutdown, and a working Maven wrapper.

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

- `./mvnw -B test`: **20 tests passed**, no failures or errors.
- `./mvnw -B -DskipITs verify`: **build successful**, producing `target/devmind-ai-0.1.0.jar`.

Verified in GitHub Actions on 2026-11-27:

- `./mvnw -B verify`: **22 tests passed** — 20 unit tests and 2 Testcontainers integration tests — with no failures or errors.
- Flyway applied V1 and V2 to PostgreSQL 16 with pgvector, JPA schema validation passed, and the end-to-end upload/index/retrieve/cite flow succeeded.

Docker was not installed on the preparation machine, so the Docker image and Compose stack were **not run locally**. The Testcontainers integration suite and live Flyway migrations were executed successfully in CI.

The Docker image build packages the JAR with tests skipped; CI is the test-running path.

## First API flow

1. Register and log in using the curl examples in [API reference](docs/api.md).
2. Upload a supported file. The upload returns `202 Accepted` with `PROCESSING`.
3. Poll `GET /api/v1/documents/{id}` until it is `READY` or `FAILED`.
4. If it is `FAILED`, call `POST /api/v1/documents/{id}/retry` and continue polling.
5. Ask a question with `POST /api/v1/chat`, then read the returned conversation or list prior conversations.

All document, chat, and conversation routes require `Authorization: Bearer <accessToken>`. Documents and conversations are scoped to the authenticated user.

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
| `src/main/resources/db/migration` | Flyway schema migrations |
| `src/test` | Unit tests and Testcontainers-backed API integration tests |
| `docs` | Architecture, API, and configuration references |

## Current boundaries

Redis, Kafka, AWS deployment, streaming responses, OCR, automatic Git repository crawling, and production hardening are not implemented. The local providers are deterministic baselines, not a claim of general-purpose LLM quality. Ingestion runs in-process and this version is designed for a single application instance.

More detail is in [Architecture](docs/architecture.md), [API reference](docs/api.md), and [Configuration](docs/configuration.md).
