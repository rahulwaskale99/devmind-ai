# API reference

Base URL: `http://localhost:8080` by default. JSON endpoints use `Content-Type: application/json`; document upload uses `multipart/form-data`. Protected routes require `Authorization: Bearer <accessToken>`.

The Bash examples use `curl` and `jq`. Set the base URL and obtain a token before calling protected routes:

```bash
export BASE_URL=http://localhost:8080
```

The IDs, token, timestamps, scores, and token counts below are illustrative. Jackson omits `null` properties, so fields such as `heading`, `errorCode`, and a user message's `model` may be absent.

## Authentication

### Register

```bash
curl -i -X POST "$BASE_URL/api/v1/auth/register" \
  -H "Content-Type: application/json" \
  -d '{
    "email": "reader@example.com",
    "password": "correct-horse-battery",
    "displayName": "Example Reader"
  }'
```

`201 Created`:

```json
{
  "accessToken": "<JWT returned by the server>",
  "tokenType": "Bearer",
  "expiresInSeconds": 86400,
  "user": {
    "id": "11111111-1111-4111-8111-111111111111",
    "email": "reader@example.com",
    "displayName": "Example Reader"
  }
}
```

Registration requires a valid email, a password of 8–100 characters, and a display name of 1–100 characters. Email is normalized to lowercase. Passwords are stored as BCrypt hashes.

### Log in

```bash
curl -i -X POST "$BASE_URL/api/v1/auth/login" \
  -H "Content-Type: application/json" \
  -d '{
    "email": "reader@example.com",
    "password": "correct-horse-battery"
  }'
```

`200 OK` returns the same `AuthResponse` shape. For the remaining examples, extract a token with `jq`:

```bash
TOKEN=$(curl -sS -X POST "$BASE_URL/api/v1/auth/login" \
  -H "Content-Type: application/json" \
  -d '{"email":"reader@example.com","password":"correct-horse-battery"}' \
  | jq -r '.accessToken')
```

## Documents

Uploads accept UTF-8 text, code, Markdown, and text-based PDFs. Extension allowlisting is used; common text/source/config extensions and `.pdf` are supported. Encrypted PDFs and files with no readable text are rejected. OCR is not performed.

The default file limit is 5 MiB, with a 6 MiB multipart request limit. A document is deduplicated per user by the SHA-256 hash of its extracted text.

### Upload

```bash
curl -i -X POST "$BASE_URL/api/v1/documents" \
  -H "Authorization: Bearer $TOKEN" \
  -F "file=@README.md;type=text/markdown"
```

`202 Accepted`:

```json
{
  "id": "22222222-2222-4222-8222-222222222222",
  "filename": "README.md",
  "contentType": "text/markdown",
  "status": "PROCESSING",
  "chunkCount": 8,
  "createdAt": "2026-11-27T10:15:30Z",
  "updatedAt": "2026-11-27T10:15:30Z"
}
```

The response acknowledges persistence of the document and chunks, not completed embeddings. Status meanings:

| Status | Meaning |
| --- | --- |
| `PROCESSING` | Queued or running; chunks without vectors remain resumable. |
| `READY` | All chunks have vectors and the document is searchable. |
| `FAILED` | Ingestion failed; `errorCode` is normally `INGESTION_FAILED`. Retry is required. |

### Get a document and poll ingestion

```bash
curl -sS "$BASE_URL/api/v1/documents/22222222-2222-4222-8222-222222222222" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

Repeat until `READY` or `FAILED`. A completed example:

```json
{
  "id": "22222222-2222-4222-8222-222222222222",
  "filename": "README.md",
  "contentType": "text/markdown",
  "status": "READY",
  "chunkCount": 8,
  "createdAt": "2026-11-27T10:15:30Z",
  "updatedAt": "2026-11-27T10:15:32Z"
}
```

A failed document includes `"errorCode": "INGESTION_FAILED"`.

### List documents

```bash
curl -sS "$BASE_URL/api/v1/documents?page=0&size=20" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

`page` is zero-based; `size` is 1–100 and defaults to 20. Results are ordered by `createdAt` descending.

```json
{
  "content": [
    {
      "id": "22222222-2222-4222-8222-222222222222",
      "filename": "README.md",
      "contentType": "text/markdown",
      "status": "READY",
      "chunkCount": 8,
      "createdAt": "2026-11-27T10:15:30Z",
      "updatedAt": "2026-11-27T10:15:32Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

### Retry failed ingestion

```bash
curl -i -X POST "$BASE_URL/api/v1/documents/22222222-2222-4222-8222-222222222222/retry" \
  -H "Authorization: Bearer $TOKEN"
```

`202 Accepted` returns a `DocumentResponse` with `status: "PROCESSING"` and no `errorCode`. Existing chunks and completed vectors are reused. Retrying a `PROCESSING` or `READY` document returns `400 INVALID_DOCUMENT`.

### Delete a document

```bash
curl -i -X DELETE "$BASE_URL/api/v1/documents/22222222-2222-4222-8222-222222222222" \
  -H "Authorization: Bearer $TOKEN"
```

`204 No Content` has no response body. Unknown IDs and documents owned by another user both return `404 NOT_FOUND`.

## Chat

Ask against the authenticated user's `READY` documents. `question` must be nonblank and at most 2,000 characters. `conversationId` may be omitted or `null` to start a new conversation.

```bash
curl -i -X POST "$BASE_URL/api/v1/chat" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "question": "How does document ingestion recover after a restart?",
    "conversationId": null
  }'
```

`200 OK` with the default local provider:

```json
{
  "conversationId": "44444444-4444-4444-8444-444444444444",
  "messageId": "55555555-5555-4555-8555-555555555555",
  "answer": "Based on the retrieved engineering context:\n- Startup requeues every document left in PROCESSING so chunks without embeddings can resume. [1]",
  "model": "local-extractive-v1",
  "sources": [
    {
      "citation": 1,
      "documentId": "22222222-2222-4222-8222-222222222222",
      "chunkId": "33333333-3333-4333-8333-333333333333",
      "filename": "README.md",
      "heading": "## Ingestion recovery",
      "chunkIndex": 0,
      "score": 0.82,
      "excerpt": "Startup requeues every document left in PROCESSING so chunks without embeddings can resume."
    }
  ],
  "usage": {
    "promptTokens": 326,
    "completionTokens": 20,
    "totalTokens": 346
  }
}
```

The local provider selects sentences from retrieved context; an OpenAI-compatible provider returns generated text when configured. Citation excerpts are limited to 500 characters. `score` is cosine similarity, not a calibrated confidence.

If retrieval produces no usable context, the API does not call the chat provider. It returns the fixed answer `I could not find relevant information in the indexed documents.`, `model: "retrieval-empty-v1"`, an empty `sources` array, and zero token usage. It still creates/updates the conversation and reserves quota.

Continue a conversation by sending its ID:

```bash
curl -sS -X POST "$BASE_URL/api/v1/chat" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "question": "What happens if ingestion fails?",
    "conversationId": "44444444-4444-4444-8444-444444444444"
  }' | jq .
```

The latest six messages provide prompt history. The response keeps the same `conversationId` and returns a new assistant `messageId`. A missing or other user's conversation returns `404 NOT_FOUND`.

The default quota is 50 requests per user in a rolling 24-hour window. A request is reserved before retrieval, including requests that find no context or later encounter a provider error.

## Conversations

### List conversations

```bash
curl -sS "$BASE_URL/api/v1/conversations?page=0&size=20" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

`page` is zero-based; `size` is 1–100 and defaults to 20. Summaries are ordered by `updatedAt` descending.

```json
{
  "content": [
    {
      "id": "44444444-4444-4444-8444-444444444444",
      "title": "How does document ingestion recover after a restart?",
      "updatedAt": "2026-11-27T10:16:00Z"
    }
  ],
  "page": 0,
  "size": 20,
  "totalElements": 1,
  "totalPages": 1
}
```

### Get conversation history

```bash
curl -sS "$BASE_URL/api/v1/conversations/44444444-4444-4444-8444-444444444444" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

Messages are returned in chronological order. This endpoint returns full history, not a page.

```json
{
  "id": "44444444-4444-4444-8444-444444444444",
  "title": "How does document ingestion recover after a restart?",
  "messages": [
    {
      "id": "66666666-6666-4666-8666-666666666666",
      "role": "USER",
      "content": "How does document ingestion recover after a restart?",
      "createdAt": "2026-11-27T10:15:58Z",
      "sources": []
    },
    {
      "id": "55555555-5555-4555-8555-555555555555",
      "role": "ASSISTANT",
      "content": "Based on the retrieved engineering context:\n- Startup requeues every document left in PROCESSING so chunks without embeddings can resume. [1]",
      "model": "local-extractive-v1",
      "createdAt": "2026-11-27T10:16:00Z",
      "sources": [
        {
          "citation": 1,
          "documentId": "22222222-2222-4222-8222-222222222222",
          "chunkId": "33333333-3333-4333-8333-333333333333",
          "filename": "README.md",
          "heading": "## Ingestion recovery",
          "chunkIndex": 0,
          "score": 0.82,
          "excerpt": "Startup requeues every document left in PROCESSING so chunks without embeddings can resume."
        }
      ]
    }
  ]
}
```

## Errors

API errors use `application/problem+json` and a `code` extension.

| HTTP | Representative codes |
| --- | --- |
| `400` | `VALIDATION_ERROR`, `MALFORMED_REQUEST`, `INVALID_DOCUMENT` |
| `401` | `UNAUTHORIZED`, `INVALID_CREDENTIALS` |
| `403` | `FORBIDDEN` |
| `404` | `NOT_FOUND` |
| `409` | `DUPLICATE_EMAIL`, `DUPLICATE_DOCUMENT`, `DATA_CONFLICT` |
| `413` | `FILE_TOO_LARGE` |
| `429` | `RATE_LIMIT_EXCEEDED` |
| `502` | `AI_PROVIDER_ERROR` |
| `500` | `INTERNAL_ERROR` |

Validation failure for `POST /api/v1/chat`:

```json
{
  "type": "about:blank",
  "title": "VALIDATION_ERROR",
  "status": 400,
  "detail": "Request validation failed",
  "code": "VALIDATION_ERROR",
  "errors": {
    "question": "must not be blank"
  }
}
```

Missing or invalid bearer token:

```json
{
  "type": "about:blank",
  "title": "Unauthorized",
  "status": 401,
  "detail": "Authentication is required",
  "code": "UNAUTHORIZED"
}
```

Duplicate extracted document content:

```json
{
  "type": "about:blank",
  "title": "DUPLICATE_DOCUMENT",
  "status": 409,
  "detail": "A document with the same content already exists",
  "code": "DUPLICATE_DOCUMENT",
  "existingDocumentId": "22222222-2222-4222-8222-222222222222"
}
```

Rolling quota exhausted:

```json
{
  "type": "about:blank",
  "title": "RATE_LIMIT_EXCEEDED",
  "status": 429,
  "detail": "Daily chat request limit exceeded",
  "code": "RATE_LIMIT_EXCEEDED"
}
```

OpenAI-compatible provider failure after bounded retries:

```json
{
  "type": "about:blank",
  "title": "AI_PROVIDER_ERROR",
  "status": 502,
  "detail": "The AI provider could not complete the request",
  "code": "AI_PROVIDER_ERROR"
}
```

An upload over the multipart file limit returns `413 FILE_TOO_LARGE` with detail `Uploaded file is too large`. A file rejected by the application's type, encoding, or text checks returns `400 INVALID_DOCUMENT` with a more specific detail.

## Health and API documentation

These routes do not require authentication:

```bash
curl --fail http://localhost:8080/actuator/health
curl --fail http://localhost:8080/v3/api-docs
```

- `GET /actuator/health` returns `{"status":"UP"}` when the application and database health checks pass.
- `GET /swagger-ui.html` opens Swagger UI.
- `GET /actuator/info` is exposed but requires authentication.
