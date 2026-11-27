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

Foreign keys cascade user/document/conversation deletion. `message_sources` intentionally retains document/chunk IDs and a text excerpt without foreign keys to those records, so citations survive document deletion. A per-user unique constraint on the extracted-content SHA-256 rejects duplicate documents.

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
