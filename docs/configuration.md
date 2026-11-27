# Configuration

Spring Boot reads configuration from environment variables using the placeholders in `src/main/resources/application.yml`. Maven does not load `.env` files automatically; export variables in the shell or use Docker Compose, which reads `.env` for variable substitution.

Copy `.env.example` to `.env` for local use and keep `.env` out of version control. The defaults are development settings, not production recommendations.

## Server and database

| Variable | Default | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8080` | Local/JAR HTTP port. Compose keeps the container port at 8080. |
| `DB_URL` | `jdbc:postgresql://localhost:5432/devmind` | JDBC URL. Compose overrides the host to `db`. |
| `DB_USERNAME` | `devmind` | Application database user; also the Compose PostgreSQL user. |
| `DB_PASSWORD` | `devmind` | Application database password; also the Compose PostgreSQL password. |
| `POSTGRES_DB` | `devmind` | Compose-only database name. |
| `DB_PORT` | `5432` | Compose-only host port published for PostgreSQL. |
| `APP_PORT` | `8080` | Compose-only host port published for the application. |

PostgreSQL must have the pgvector extension available. Flyway runs on startup, creates the extension, and validates JPA mappings against the schema (`ddl-auto: validate`). The application database user therefore needs permission to create the extension and migrate tables.

## Authentication

| Variable | Default | Purpose |
| --- | --- | --- |
| `JWT_SECRET` | `devmind-local-development-secret-change-before-production` | HMAC signing secret; must contain at least 32 UTF-8 bytes. |
| `JWT_TTL` | `24h` | Positive Spring `Duration` for access-token lifetime. |

Use a high-entropy random secret, for example one generated with `openssl rand -base64 32`. Changing the secret invalidates existing tokens. There is no refresh-token or revocation endpoint.

## Ingestion

| Variable | Default | Purpose |
| --- | --- | --- |
| `CHUNK_SIZE` | `1200` | Target chunk length in characters; must be positive. |
| `CHUNK_OVERLAP` | `200` | Overlapping characters; must be `>= 0` and `< CHUNK_SIZE`. |
| `EMBEDDING_BATCH_SIZE` | `32` | Chunks per embedding call; must be positive. |
| `MAX_FILE_SIZE` | `5242880` | Application file-size check in bytes (5 MiB); must be positive. |

`CHUNK_SIZE` and `CHUNK_OVERLAP` apply when a document is uploaded. Changing them does not rechunk existing documents. The application also checks `MAX_FILE_SIZE` during parsing; lowering it can reject an upload with `400 INVALID_DOCUMENT`. It cannot raise the separate Spring multipart limits described below.

## AI providers

| Variable | Default | Purpose |
| --- | --- | --- |
| `AI_PROVIDER` | `local` | `local` or `openai` (case-insensitive). |
| `OPENAI_BASE_URL` | `https://api.openai.com/v1` | Base URL; `/embeddings` and `/chat/completions` are appended. |
| `OPENAI_API_KEY` | empty | Bearer key; required at startup when `AI_PROVIDER=openai`. |
| `OPENAI_EMBEDDING_MODEL` | `text-embedding-3-small` | Embedding model name sent to the compatible API. |
| `OPENAI_CHAT_MODEL` | `gpt-4o-mini` | Chat model name sent to the compatible API. |
| `AI_CONNECT_TIMEOUT` | `3s` | Positive per-request connection timeout. |
| `AI_READ_TIMEOUT` | `30s` | Positive per-request response-read timeout. |
| `AI_MAX_ATTEMPTS` | `3` | Total attempts for transient failures; minimum 1. |
| `AI_RETRY_DELAY` | `250ms` | Nonnegative base delay; retries use 1x, 2x, and so on. |
| `AI_MAX_OUTPUT_TOKENS` | `1024` | Positive `max_tokens` value for chat completion. |
| `LOCAL_EMBEDDING_DIMENSIONS` | `1536` | Validated against the fixed schema; keep at `1536`. |

Duration values use Spring syntax such as `3s`, `30s`, `250ms`, or `24h`. `AI_MAX_ATTEMPTS` counts the initial call, not additional retries. Only HTTP 429/5xx responses and I/O failures are retried. The timeouts are per connect/read operation, not an overall deadline, so retries can extend total latency.

### Local default

`AI_PROVIDER=local` needs no key or network access. `local-hash-v1` normalizes signed token-hash counts into 1,536-dimensional vectors. `local-extractive-v1` selects up to four relevant sentences from retrieved chunks and appends citation numbers. This is deterministic and intentionally simple; it is not a general language model.

### OpenAI-compatible mode

Set `AI_PROVIDER=openai` and provide `OPENAI_API_KEY`. The configured base URL must expose an OpenAI-compatible response shape, and the embedding endpoint must return exactly 1,536 values per input. Chat is sent with `stream: false` and `temperature: 0.1`; response streaming is not implemented.

The URL must be reachable from the application process. In Compose, a service on the host is not `localhost`; use a URL reachable from the app container. External provider calls may incur usage charges.

Changing providers does not rewrite stored vectors. Local and remote embeddings are different vector spaces, so use a separate or freshly migrated database when switching providers rather than searching old vectors with a new embedding model.

## Retrieval and chat quota

| Variable | Default | Purpose |
| --- | --- | --- |
| `RETRIEVAL_TOP_K` | `5` | Positive maximum candidate chunks before score filtering. |
| `RETRIEVAL_MINIMUM_SCORE` | `0.05` | Inclusive cosine-similarity threshold from 0 to 1. |
| `MAX_CONTEXT_CHARACTERS` | `12000` | Positive character budget for numbered context blocks. |
| `DAILY_REQUEST_LIMIT` | `50` | Positive per-user request limit in a rolling 24-hour window. |

Retrieval searches only the current user's `READY` documents. Scores are `1 - cosine_distance`; they are not calibrated probabilities. The context assembler includes headers in its character budget and may include fewer than `RETRIEVAL_TOP_K` chunks.

Each chat request reserves quota before retrieval. No-context answers and failed provider calls still consume a reservation. The count and insert are serialized per user with a PostgreSQL transaction advisory lock; this is not a Redis or gateway rate limiter.

## Repository intelligence

| Variable | Default | Purpose |
| --- | --- | --- |
| `REPOSITORY_MAX_ARCHIVE_SIZE` | `26214400` | Uploaded ZIP size limit in bytes (25 MiB). |
| `REPOSITORY_MAX_UNCOMPRESSED_SIZE` | `52428800` | Sum of extracted bytes limit (50 MiB). |
| `REPOSITORY_MAX_FILE_SIZE` | `1048576` | Per-file limit in bytes; must be within the uncompressed limit. |
| `REPOSITORY_MAX_ENTRIES` | `5000` | Maximum ZIP entries. |
| `REPOSITORY_MAX_JAVA_FILES` | `2000` | Maximum Java files; must be within the entry limit. |
| `REPOSITORY_MAX_PATH_LENGTH` | `1024` | Maximum stored path length; at least 64. |
| `REPOSITORY_DEFAULT_QUERY_DEPTH` | `5` | Default traversal depth. |
| `REPOSITORY_MAX_QUERY_DEPTH` | `8` | Maximum traversal depth; at most 20. |

Repository analysis runs on its own executor with the same single-instance assumptions as ingestion. The repository ZIP limits are independent of the 5 MiB document upload limit.

## Isolated execution

Execution is disabled by default. Enabling it makes the server shell out to the Docker CLI; workload containers never receive the Docker socket.

| Variable | Default | Purpose |
| --- | --- | --- |
| `EXECUTION_ENABLED` | `false` | Registers the Docker sandbox and sweeper; when false, run starts fail with `EXECUTION_DISABLED`. |
| `EXECUTION_DOCKER_COMMAND` | `docker` | Docker CLI executable; must not be blank. |
| `EXECUTION_BUILD_IMAGE` | `maven:3.9-eclipse-temurin-21` | Image for prepare, build and test stages. |
| `EXECUTION_MAVEN_CACHE_DIRECTORY` | none | Required when execution is enabled. Absolute path to a readable, dedicated Maven repository preloaded from trusted builds. |
| `EXECUTION_REQUEST_IMAGE` | `curlimages/curl:8.10.1` | Image for API replay requests. |
| `EXECUTION_CONTAINER_USER` | `1000:1000` | Container `uid:gid`; must match the host account that owns the execution workspace. |
| `EXECUTION_CPUS` | `1.0` | CPU limit per container. |
| `EXECUTION_MEMORY` | `768m` | Memory limit per container; swap is capped to the same value. |
| `EXECUTION_PIDS_LIMIT` | `256` | Process/thread limit per container. |
| `EXECUTION_TMPFS_MB` | `128` | Size of the `noexec`, `nosuid` `/tmp` tmpfs (minimum 16). |
| `EXECUTION_BUILD_TIMEOUT` | `PT10M` | Baseline/candidate build timeout. |
| `EXECUTION_TEST_TIMEOUT` | `PT2M` | Selected test execution timeout. |
| `EXECUTION_REQUEST_TIMEOUT` | `PT90S` | Per-scenario HTTP replay timeout. |
| `EXECUTION_STARTUP_TIMEOUT` | `PT5M` | Candidate JVM startup timeout. |
| `EXECUTION_MAX_LOG_CHARS` | `200000` | Captured output per container (minimum 1000). |

The images must be pullable, or pre-pulled, on the host that runs the server. Build and test containers use `--network none` and Maven runs with `-o`; the configured cache must already contain every dependency and plugin those builds need. WASKEL mounts it read-only, copies it into a fresh per-side cache and never falls back to dependency downloads. Compose does not enable execution because the application container has neither the Docker CLI nor socket access.

On Linux, set `EXECUTION_CONTAINER_USER` to `$(id -u):$(id -g)` for the account that starts the application and owns the workspace parent directory. Workspace directories are owner-only. A different container UID/GID can create files that the application cannot remove; WASKEL treats that as a cleanup failure rather than reporting successful cleanup.

## Fixed application settings

These are set in `application.yml` rather than exposed as dedicated environment placeholders:

| Setting | Value |
| --- | --- |
| Multipart maximum file size | 5 MiB |
| Multipart maximum request size | 6 MiB |
| JPA schema management | `validate` |
| Flyway migration location | `classpath:db/migration` |
| Actuator exposure | `health,info` |
| Health details | `never` |
| Swagger UI | `/swagger-ui.html` |
| Graceful shutdown | Enabled; ingestion executor waits up to 30 seconds |
| Ingestion executor | Core 2, max 4 threads, queue capacity 100, caller-runs rejection |

`/actuator/health`, authentication routes, OpenAPI JSON, Swagger UI, the redirect at `/`, and the static WASKEL assets under `/app/**` are public. Other routes, including `/actuator/info` and every graph, scenario and replay endpoint, require authentication.

## Validation and failure behavior

Invalid provider names, nonpositive sizes/limits, invalid timeout or retry values, overlap greater than or equal to chunk size, a JWT secret shorter than 32 bytes, or a non-1536 vector dimension prevent startup. Do not change `LOCAL_EMBEDDING_DIMENSIONS` independently of the database schema.

Asynchronous ingestion failures mark the document `FAILED` with `INGESTION_FAILED`; they do not fail the original upload response because ingestion runs after commit. Retry and startup recovery use chunks already stored in PostgreSQL. There is no durable external queue.

Redis, Kafka, AWS deployment configuration, streaming, and production readiness controls are outside the implemented configuration surface.
