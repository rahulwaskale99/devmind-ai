# Architecture

DevMind AI is a modular monolith: one Spring Boot process, one relational database, and swappable AI provider implementations behind Spring AI core interfaces. There is no message broker, cache, object store, or separate worker service.

## Runtime shape

```mermaid
flowchart TB
    Client["API client"]
    subgraph App["DevMind AI Spring Boot process"]
        Auth["Auth<br/>register, login, JWT"]
        Docs["Documents<br/>parse, hash, chunk, status"]
        Queue["In-process async executor<br/>core 2, max 4, queue 100"]
        Chat["Retrieval and cited chat<br/>history, sources, quota"]
        Interfaces["Spring AI core interfaces<br/>EmbeddingModel / ChatModel"]
        Migration["Flyway migrations"]
    end
    DB[("PostgreSQL 16<br/>pgvector 1536, HNSW cosine index")]
    Local["Default local providers<br/>hash embeddings, extractive answers"]
    Remote["Optional OpenAI-compatible HTTP<br/>embeddings and chat"]

    Client -->|"JSON / multipart / Bearer JWT"| Auth
    Client -->|"JSON / multipart / Bearer JWT"| Docs
    Client -->|"JSON / Bearer JWT"| Chat
    Auth -->|"users"| DB
    Docs -->|"documents and chunks"| DB
    Docs -->|"event after transaction commit"| Queue
    Queue -->|"pending chunks and vectors"| DB
    Chat -->|"retrieval, history, sources, usage"| DB
    Queue --> Interfaces
    Chat --> Interfaces
    Interfaces --> Local
    Interfaces --> Remote
    Migration -->|"schema and vector extension"| DB
```

The package boundaries are `auth`, `documents`, `retrieval`, `chat`, `ai`, and `config`, with shared exceptions and page responses in `common`. They share the process and database rather than communicating over a network.

## Document ingestion

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant A as Document API
    participant DB as PostgreSQL
    participant Q as Async executor
    participant E as EmbeddingModel

    C->>A: POST /api/v1/documents (multipart)
    A->>A: Validate extension, decode UTF-8 or extract PDF text
    A->>A: SHA-256 extracted text, detect duplicate, chunk
    A->>DB: Insert PROCESSING document and chunks with NULL vectors
    A-->>C: 202 Accepted
    Note over A,DB: Transactional event is published only after commit
    A->>Q: DocumentUploadedEvent
    Q->>DB: Select chunks with NULL vectors
    loop Embedding batches
        Q->>E: embed(chunk texts)
        E-->>Q: 1536-dimensional vectors
        Q->>DB: Update vectors where still NULL
    end
    alt All chunks have vectors
        Q->>DB: Mark document READY
    else Embedding or persistence failure
        Q->>DB: Mark document FAILED with INGESTION_FAILED
    end
```

Chunk text and document metadata are persisted before the response, so retry does not require the original upload. Retry accepts only `FAILED` documents and reuses existing chunks and vectors. Startup scans `PROCESSING` documents and queues them again; already embedded chunks are skipped. Chunk size and overlap are measured in characters. Chunking prefers a paragraph, line, or space break in the latter half of a chunk and records the nearest preceding Markdown `#` heading.

PDF handling uses PDFBox text extraction. Encrypted PDFs, image-only PDFs without extractable text, and OCR are not supported.

## Chat and quota

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant A as Chat API
    participant DB as PostgreSQL
    participant E as EmbeddingModel
    participant M as ChatModel

    C->>A: POST /api/v1/chat
    A->>DB: pg_advisory_xact_lock(user)
    A->>DB: Count usage in rolling 24h and reserve request
    alt Quota available
        A->>E: Embed question
        E-->>A: Query vector
        A->>DB: User-scoped top-k cosine search on READY documents
        A->>A: Apply score threshold and context character budget
        alt Context found
            A->>M: System prompt, bounded recent history, cited context
            M-->>A: Answer and usage
        else No usable context
            Note over A,M: Return fixed no-context answer; do not call ChatModel
        end
        A->>DB: Save conversation, messages, sources, and token usage
        A-->>C: 200 answer, citations, conversationId, usage
    else Quota exhausted
        A-->>C: 429 RATE_LIMIT_EXCEEDED
    end
```

The quota is per user and uses a transaction-scoped PostgreSQL advisory lock on the user UUID's high 64 bits. The count and reservation therefore serialize concurrent requests from that user within the database. It is a rolling 24-hour window, not a calendar-day reset.

Retrieval uses `1 - (embedding <=> query_embedding)` as its score, where `<=>` is pgvector cosine distance. Only the current user's chunks belonging to `READY` documents are searched. Scores are similarity values, not calibrated confidence percentages. Context is numbered, bounded by `MAX_CONTEXT_CHARACTERS`, and returned as citations with document/chunk IDs and excerpts.

For an existing conversation, the latest six messages are reversed into chronological order and included in the prompt, bounded to 4,000 total history characters and 1,000 per message. The complete history remains available through the conversation endpoint.

## Data model

| Table | Responsibility |
| --- | --- |
| `users` | Email, BCrypt password hash, display name |
| `documents` | Owner, filename, extracted-content hash, status, chunk count, error code |
| `document_chunks` | Owner/document, order, text, heading, offsets, nullable 1536-dimensional vector |
| `conversations` | Owner, generated title, timestamps |
| `messages` | Conversation, `USER`/`ASSISTANT` role, content, model, token counts |
| `message_sources` | Persisted citation number, document/chunk identity, score, excerpt |
| `usage_events` | Per-user request reservation and token accounting |
| `repository_projects` | Owner, archive name, status, counts, error code |
| `repository_files` | Stored path, language, text, test flag and line count per project |
| `code_nodes` | Files, types, methods, Spring endpoints and JPA tables with line ranges, package, annotations and signature |
| `code_edges` | Typed graph edges with target label, resolution, file, line and evidence |
| `behaviour_scenarios` | Scenario name/type/status, owner, project and optional entry node |
| `scenario_captures` | API exchange, event or test observation with request/response payloads and outcome |
| `test_evidence` | Recorded test result, optional test-method node and evidence URL |
| `business_invariants` | Severity and verification status per scenario |
| `scenario_node_links` | `ENTRY_POINT` / `EXERCISES` / `VERIFIES` / `IMPACTS` links to graph nodes |
| `replay_versions`, `replay_plans`, `replay_plan_scenarios` | Baseline/candidate versions, plan membership, recorded candidate outcomes and comparisons |

Foreign keys cascade user/document/conversation deletion. `message_sources` intentionally retains document/chunk IDs and a text excerpt without foreign keys to those records, so citations survive document deletion. A per-user unique constraint on the extracted-content SHA-256 rejects duplicate documents.

## Repository intelligence

Repository uploads are ZIP archives. `SecureZipExtractor` rejects absolute or traversal paths, enforces entry count, archive and uncompressed size limits, per-file size limits and an extension allowlist, then stores file text through JDBC. Analysis runs on a dedicated executor after the upload transaction commits.

`JavaGraphAnalyzer` parses with JavaParser and resolves types with a `JavaParserTypeSolver` rooted at the extracted source tree:

| Node kind | Source |
| --- | --- |
| `FILE` | Stored repository file |
| `CLASS`, `INTERFACE`, `ENUM`, `RECORD`, `ANNOTATION` | Type declarations with package and annotations |
| `METHOD`, `CONSTRUCTOR` | Callables with signature, return type and test flag |
| `API_ENDPOINT` | Spring mapping annotations (`GetMapping`, `PostMapping`, …) with HTTP method and route |
| `DATABASE_TABLE` | `@Entity` types and `@Table(name=...)` or snake-case convention |

Edges include `CONTAINS`, `CALLS` (resolved qualified signature), `DEPENDS_ON` (fields, parameters, return and generic types), `EXTENDS`, `IMPLEMENTS`, `HANDLED_BY`, `ACCESSES_ENTITY`, `USES_ENTITY` and `MAPS_TO_TABLE`. Each row stores `resolution` (`RESOLVED`, `ANNOTATION`, `CONVENTION`), the source file, line number and trimmed evidence line. Symbols that cannot be resolved are omitted rather than fabricated.

Architecture views are query-time aggregations:

- `TYPE` returns stored type nodes with method/test counts and type edges grouped by endpoint pair.
- `PACKAGE` groups by stored `package_name` and keeps only edges that cross package boundaries.
- `FILE` groups by stored file path and keeps only edges that cross files.

Group nodes are not new facts; they aggregate existing nodes and edges. Circular dependencies are computed in Java with an iterative Tarjan SCC over stored type edges, not in SQL. Dependency paths use a depth-limited BFS over stored navigable edges, return only minimal-depth paths (forward first, then reversed) and attach the stored evidence edge for each hop. Traversal queries use recursive CTEs with cycle prevention and a per-node minimum depth.

## Behaviour capture and replay foundation

Replay models, stores and compares captured evidence. With execution enabled, plans run in isolation so comparisons can be based on real results instead of recorded evidence alone.

- A **scenario** is a named, owner-scoped hypothesis of behaviour (`API_REQUEST`, `EVENT`, `TEST_FLOW`) linked to an optional entry graph node and to any number of graph nodes with typed relations.
- A **capture** records an observed API exchange, event or test observation: method, path, headers, bodies, status, duration, outcome and observation time. Captures are evidence supplied by a user or imported system.
- **Test evidence** links a recorded test result to an optional test-method graph node. **Business invariants** hold the rules the scenario is expected to preserve.
- **Replay versions** label a baseline and a candidate. A **replay plan** is a snapshot of all scenarios in the project that already have captured evidence, with their latest baseline outcome.
- Recording a candidate outcome runs `ReplayComparisons`: missing/unknown/skipped evidence stays `UNKNOWN`; candidate-only success is `FIXED`; baseline-only success is `NEW_FAILURE`; equal outcomes are `UNCHANGED`; anything else is `CHANGED`.
- The **Change Replay Report** counts comparisons, emits findings with severities and lists limitations. Comparisons never infer from absent evidence.

## Isolated behaviour execution

Isolated execution is opt-in (`EXECUTION_ENABLED=true`). `ExecutionService` validates the plan and enforces one active run per plan; `ExecutionOrchestrator` materialises source for both sides, builds each independently, runs only the tests the plan selected, optionally serves the candidate JAR, replays each API scenario over HTTP, and cleans up containers and workspaces in a final step that runs even after failures.

- `ExecutionSandbox` is the boundary. `CliDockerSandbox` shells out to the Docker CLI with fixed hardened flags instead of giving workloads access to the Docker socket. Executed code cannot reach arbitrary host paths, the socket, secrets or production credentials: source, staged request bodies and the administrator-supplied Maven cache are mounted read-only, each side gets an owner-only writable work directory and fresh Maven cache, builds and tests run with `--network none`, and serve/request containers use a per-run internal bridge.
- `ExecutionScripts` holds the only command templates that ever run (offline `mvn -DskipTests package`, an offline `mvn test` with a resolved selector, `java -jar`, `curl`). Build output directories from uploaded snapshots are removed before compilation. Scenario payloads choose paths and expectations; they never become shell commands.
- Sides run in order: baseline prepare/build/test, then candidate prepare/build/test/serve/request. A failed or timed-out step stops later stages on that side, but cleanup always runs, and stale labelled containers are also swept once at application startup.
- `ExecutionComparisons` compares only real outcomes. A skipped or missing side stays `UNKNOWN`; equal outcomes are `UNCHANGED`; HTTP status and JSON body differences (with configured field exclusions) only downgrade an `UNCHANGED` outcome to `CHANGED`; candidate-only pass is `FIXED`; baseline-only pass is `NEW_FAILURE`.
- Successful candidate executions are persisted as `RECORDED` evidence, so the evidence-only report and the certificate agree. `ExecutionService.certificate` reports executed scenarios, unverified scenarios with reasons, behaviour differences, new failures, fixes, invariant results, execution errors, environment metadata and source hashes. The environment policy is snapshotted when a run is created; older runs without a snapshot are labelled `legacy-unknown` instead of inheriting current network or offline-build claims. A scenario that was never executed is never claimed as passed.

## Provider boundary

- `local`: token-hash normalized embeddings (`local-hash-v1`) and sentence selection from retrieved context (`local-extractive-v1`). It is deterministic and needs no network or key.
- `openai`: direct REST calls to OpenAI-compatible `/embeddings` and `/chat/completions` endpoints. The response must provide exactly 1,536-dimensional embeddings. Chat is non-streaming, uses temperature `0.1`, and caps output with `max_tokens`.
- Transient HTTP 429/5xx and I/O failures are retried up to `AI_MAX_ATTEMPTS` total attempts with linear backoff. Connect and read timeouts apply per request; there is no overall request deadline.

The database column and HNSW index are fixed at 1,536 dimensions. Changing providers does not rewrite existing vectors; use a separate or freshly migrated database when changing embedding providers rather than mixing vector spaces.

## Boundaries and operational limitations

- Ingestion is asynchronous but in-process. The executor queue is memory-only; database state supports restart recovery, and `FAILED` work needs an explicit retry.
- The application is designed for a single instance. There is no distributed queue, leader election, or multi-replica ingestion coordination.
- JWT signing uses a symmetric secret. Authentication is stateless, but there is no refresh-token, revocation, or account-management flow.
- Health exposure is limited to `health` and `info`; health details are not public. This is not a production readiness, observability, backup, or deployment design.
- Redis, Kafka, AWS resources, response streaming, and production hardening are absent.
- Repository analysis is in-process and single-instance. Limits apply (25 MiB archive, 50 MiB uncompressed, 5,000 entries, 2,000 Java files); larger repositories must be split. Only Java/Spring sources are analyzed; other languages are stored but not graphed.
- Architecture views are derived from stored edges and never add inferred relationships. Unresolved calls and dependencies are omitted. The browser caps very large views to the 650 highest-degree nodes and says so.
- Behaviour capture records evidence supplied by a user or import. Replay compares that evidence; execution is opt-in, isolated to disposable containers with resource limits and cleanup, and never replays production writes or events. Without a configured Docker engine, reports explicitly stay `NOT_EVALUATED` and run starts are rejected.
- Execution fidelity is bounded by the selected tests, the HTTP scenarios and their single-request shape. It does not simulate full application traffic, multi-request sessions or production data.
- The WASKEL UI is static HTML/CSS/JS with a locally vendored D3 build; there is no Node build step, and assets are served from the application classpath. Architecture, Service Map, Call Graph, Impact and Request Flow are renderers over the same stored graph nodes, edges, evidence and inspector state; they do not create a second graph model.
