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

## Repositories and architecture graph

Repository ingestion accepts a `.zip` archive containing Java sources. The extractor enforces an archive-size limit (25 MiB), an uncompressed-size limit (50 MiB), at most 5,000 entries and 2,000 Java files, and path/extension allowlisting. Analysis runs asynchronously; status is `PROCESSING`, `READY`, or `FAILED`.

Every graph node and edge below comes from parsed source. Each edge stores its file path, line number, trimmed evidence line and resolution (`RESOLVED`, `ANNOTATION`, `CONVENTION`). Unresolved symbols are not stored.

### Upload, list, get, retry, delete

```bash
curl -i -X POST "$BASE_URL/api/v1/repositories" \
  -H "Authorization: Bearer $TOKEN" \
  -F "file=@payment-service.zip;type=application/zip"

curl -sS "$BASE_URL/api/v1/repositories?page=0&size=20" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

`202 Accepted`:

```json
{
  "id": "77777777-7777-4777-8777-777777777777",
  "name": "payment-service",
  "originalFilename": "payment-service.zip",
  "status": "PROCESSING",
  "fileCount": 11,
  "javaFileCount": 0,
  "nodeCount": 0,
  "edgeCount": 0,
  "createdAt": "2026-11-27T10:20:00Z",
  "updatedAt": "2026-11-27T10:20:00Z"
}
```

Poll `GET /api/v1/repositories/{repositoryId}` until `READY` or `FAILED`. A failed project includes `errorCode` (for example `NO_SOURCE_FILES` or `ANALYSIS_FAILED`). `POST /api/v1/repositories/{repositoryId}/retry` re-queues a `FAILED` repository; `DELETE` returns `204`.

### Graph summary

```bash
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/summary" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

```json
{
  "nodeCount": 74,
  "edgeCount": 132,
  "nodesByKind": { "FILE": 11, "CLASS": 9, "METHOD": 41, "API_ENDPOINT": 1, "DATABASE_TABLE": 1 },
  "edgesByKind": { "CONTAINS": 51, "CALLS": 19, "DEPENDS_ON": 38, "HANDLED_BY": 1, "ACCESSES_ENTITY": 3, "MAPS_TO_TABLE": 1 }
}
```

### Search and node inspection

```bash
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/nodes?q=DailyLimit&kind=METHOD&page=0&size=20" \
  -H "Authorization: Bearer $TOKEN" | jq .
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/nodes/$NODE" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

`kind` is optional; `size` is 1–200. Node summaries include `id`, `kind`, `name`, `qualifiedName`, `filePath`, `packageName`, `annotations`, `startLine`, `endLine`, `test`, `signature`, `httpMethod`, `route` and `tableName`. A node detail adds `returnType`, `sourceExcerpt`, `sourceTruncated`, `childCount`, and `outgoing`/`incoming` edge lists. Each edge view has `id`, `kind`, `sourceNodeId`, `sourceNodeName`, `targetNodeId`, `targetNodeName`, `targetLabel`, `resolution`, `filePath`, `lineNumber` and `evidence`.

### Traversals

```bash
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/nodes/$NODE/callers?depth=4" -H "Authorization: Bearer $TOKEN"
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/nodes/$NODE/impact?depth=6" -H "Authorization: Bearer $TOKEN"
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/nodes/$NODE/affected-tests?depth=6" -H "Authorization: Bearer $TOKEN"
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/nodes/$NODE/dependencies" -H "Authorization: Bearer $TOKEN"
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/api-flows/$ENDPOINT?depth=6" -H "Authorization: Bearer $TOKEN"
```

Traversals return `{ "nodes": [{ "node": {...}, "depth": 1, "viaEdgeId": "..." }], "edges": [...] }`. `callers` follows inbound `CALLS`; `impact` follows all impact edge kinds inbound; `affected-tests` keeps only test-method nodes; `api-flows` requires an `API_ENDPOINT` node and follows the stored Spring flow edges outbound. Depth defaults to 5 and must be 1–8.

### Architecture views

```bash
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/architecture?groupBy=TYPE" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

`groupBy` is `TYPE`, `PACKAGE` or `FILE`.

```json
{
  "groupBy": "PACKAGE",
  "nodeCount": 1,
  "edgeCount": 0,
  "nodes": [
    {
      "id": "package:com.acme.payment",
      "kind": "PACKAGE",
      "name": "com.acme.payment",
      "qualifiedName": "com.acme.payment",
      "filePath": null,
      "packageName": "com.acme.payment",
      "nodeId": null,
      "typeCount": 9,
      "methodCount": 41,
      "testCount": 2,
      "startLine": null,
      "endLine": null
    }
  ],
  "edges": []
}
```

`TYPE` nodes keep their `nodeId` and return `typeCount: 1`; `PACKAGE`/`FILE` nodes have `nodeId: null` and aggregate members. Edges only exist between different packages/files and carry an aggregated `weight` plus the first stored evidence for the relationship.

### Circular dependencies and paths

```bash
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/cycles" -H "Authorization: Bearer $TOKEN" | jq .
curl -sS "$BASE_URL/api/v1/repositories/$REPO/graph/nodes/$FROM/paths?targetNodeId=$TO&maxLength=6" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

`cycles` returns up to 50 strongly connected components over stored `DEPENDS_ON`, `EXTENDS` and `IMPLEMENTS` type edges. Each component lists `componentId`, `nodeCount`, `edgeCount`, member `nodes`, and distinct `edgeKinds`.

`paths` returns at most three shortest paths along stored navigable edges. `maxLength` is the maximum number of edges (2–12, default 6). `direction` is `FORWARD` when a directed path exists and `REVERSE` when only the reversed traversal found one. Every returned path includes its node summaries and evidence edges.

## Behaviour scenarios

Scenarios require a `READY` repository and are scoped to its owner. `type` is `API_REQUEST`, `EVENT`, or `TEST_FLOW`; `status` moves from `DRAFT` to `CAPTURED` when evidence is recorded.

### Create, list, inspect, delete

```bash
curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/scenarios" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"name":"Daily transfer limit","type":"API_REQUEST","entryNodeId":"'$ENDPOINT'"}'

curl -sS "$BASE_URL/api/v1/repositories/$REPO/scenarios" -H "Authorization: Bearer $TOKEN" | jq .
curl -sS "$BASE_URL/api/v1/repositories/$REPO/scenarios/$SCENARIO" -H "Authorization: Bearer $TOKEN" | jq .
```

`POST` returns `201` with a `ScenarioSummary`: `id`, `projectId`, `name`, `description`, `type`, `status`, `entryNodeId`, `entryNodeName`, and counts for captures, test evidence, invariants and linked nodes. `GET /{scenarioId}` returns `{ "scenario": {...}, "captures": [], "testEvidence": [], "invariants": [], "links": [] }`. `DELETE` returns `204`.

The optional entry node must be a node of kind `API_ENDPOINT`, `METHOD`, `CONSTRUCTOR`, `CLASS`, `INTERFACE`, `ENUM` or `RECORD`.

### Record an API exchange

```bash
curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/scenarios/$SCENARIO/captures" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "kind": "API_EXCHANGE",
    "source": "MANUAL_RECORDING",
    "httpMethod": "POST",
    "path": "/api/payments",
    "responseStatus": 201,
    "responseBody": "{\"reference\":\"tx-1\"}",
    "durationMs": 118,
    "outcome": "PASSED",
    "observedAt": "2026-11-20T10:00:00Z"
  }'
```

Captures accept `kind` `API_EXCHANGE`, `EVENT` or `TEST_OBSERVATION`; `source` `MANUAL_RECORDING`, `IMPORTED` or `AUTOMATED_TEST`; an `outcome` of `PASSED`, `FAILED`, `ERROR`, `SKIPPED` or `UNKNOWN`; optional headers (maximum 30, names 1–100 characters, values up to 1,000), request/response bodies up to 64 KiB, `responseStatus` 100–599 and `durationMs` up to 3,600,000. API exchanges require a supported HTTP method and a path starting with `/`. Event captures require a path or notes; test observations require notes or a response body. A scenario holds at most 200 captures.

### Test evidence, invariants and graph links

```bash
curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/scenarios/$SCENARIO/tests" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"testName":"rejectsAmountsAboveDailyLimit","status":"PASSED","source":"AUTOMATED_TEST","testNodeId":"'$TESTMETHOD'"}'

curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/scenarios/$SCENARIO/invariants" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"name":"Limit before persistence","statement":"No amount above 50000.00 is persisted per UTC day.","severity":"HIGH"}'

curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/scenarios/$SCENARIO/links" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"nodeId":"'$ENDPOINT'","relation":"ENTRY_POINT","evidence":"PaymentController.java:21"}'
```

`POST /tests` returns `201`; `testNodeId`, when present, must reference a test-method node (`is_test`). `POST /invariants` returns `201`; severity is `LOW`, `MEDIUM`, `HIGH` or `CRITICAL`, and new invariants are `UNVERIFIED` until evidence is linked. `POST /links` returns `200` and uses relation `ENTRY_POINT`, `EXERCISES`, `VERIFIES` or `IMPACTS`; duplicate (scenario, node, relation) triples are ignored. Setting an `ENTRY_POINT` link fills the scenario entry node if it is empty. Limits: 500 test results, 100 invariants, 200 links and 30 headers.

## Replay foundation

Replay stores baseline/candidate versions, builds a plan from scenarios that already have captured evidence, records candidate outcomes, and reports evidence-only comparisons. When isolated execution is enabled (`EXECUTION_ENABLED=true` plus a reachable Docker daemon and the `maven`/`curl` images), a plan can also be **executed** so comparisons come from real runs and a Change Replay Certificate is produced. Otherwise reports state `executionAvailable: false`, `executionStatus: NOT_EVALUATED`, and starting a run is rejected with `EXECUTION_DISABLED`.

### Versions and plans

```bash
curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/replay/versions" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"role":"BASELINE","name":"v1.4.0","commitRef":"a1b2c3d"}'

curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/replay/plans" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"baselineVersionId":"'$BASE'","candidateVersionId":"'$CAND'","notes":"Refactor check"}'

curl -sS "$BASE_URL/api/v1/repositories/$REPO/replay/plans/$PLAN" -H "Authorization: Bearer $TOKEN" | jq .
```

`role` is `BASELINE` or `CANDIDATE`. Plan creation requires two different versions with the correct roles and at least one scenario with captured evidence, otherwise it returns `REPLAY_PLAN_EMPTY`. A plan starts as `PLANNED`; recording a candidate outcome moves it to `RECORDED`. Plan detail returns `{ "plan": {...}, "scenarios": [{ "scenarioId", "scenarioName", "baselineOutcome", "candidateOutcome", "comparison", "evidenceSource", "baselineCapturedAt", "candidateRecordedAt", "notes" }] }`.

### Record candidate evidence and read the report

```bash
curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/replay/plans/$PLAN/scenarios/$SCENARIO/candidate" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"outcome":"FAILED","source":"MANUAL_RECORDING","notes":"Candidate returns 500"}'

curl -sS "$BASE_URL/api/v1/repositories/$REPO/replay/plans/$PLAN/report" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

Comparisons are: `UNKNOWN` when either side is missing, unknown or skipped; `FIXED` when only the candidate passes; `NEW_FAILURE` when only the baseline passes; `UNCHANGED` when both outcomes match; otherwise `CHANGED`. The report returns `planId`, `status`, `executionAvailable`, `executionStatus`, `baseline`, `candidate`, a `summary` (`scenarios`, `unchanged`, `changed`, `newFailures`, `fixed`, `unknown`), per-scenario results, `findings` (`CHANGED_BEHAVIOUR`, `NEW_FAILURE`, `FIXED`, `AWAITING_EVIDENCE` with severities) and `limitations`. When execution is disabled the limitations state that evidence only was compared and no code was executed.

### Isolated execution runs

Runs live under a plan and execute in disposable Docker containers, never inside the Spring process. Uploaded source is treated as untrusted: containers run non-root with a read-only root filesystem, dropped capabilities, `no-new-privileges`, capped CPUs/memory/PIDs, a size-limited `noexec` `/tmp`, and no Docker socket. Repository source, staged request bodies and the configured trusted Maven cache are mounted read-only; each side receives a writable work directory and fresh Maven cache. Builds and tests use `--network none` with Maven offline, while serve/request containers use a per-run internal bridge. Containers are labelled and removed after success, failure or timeout, and stale labelled containers/networks are swept at startup.

```bash
curl -i -X POST "$BASE_URL/api/v1/repositories/$REPO/replay/plans/$PLAN/runs" \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"profile":"FULL","jsonFieldExclusions":["limit"]}'

curl -sS "$BASE_URL/api/v1/repositories/$REPO/replay/plans/$PLAN/runs" \
  -H "Authorization: Bearer $TOKEN" | jq .

curl -sS "$BASE_URL/api/v1/repositories/$REPO/replay/plans/$PLAN/runs/$RUN" \
  -H "Authorization: Bearer $TOKEN" | jq .

curl -sS "$BASE_URL/api/v1/repositories/$REPO/replay/plans/$PLAN/runs/$RUN/certificate" \
  -H "Authorization: Bearer $TOKEN" | jq .
```

`POST` returns `202` with a `RunSummary` (`id`, `planId`, `status`, `evaluationStatus`, `profile`, `environment`, `errorCode`, `errorMessage`, `jsonFieldExclusions`, `startedAt`, `finishedAt`, `createdAt`). Profiles are `FULL` (build, selected tests, serve, API replay), `BUILD_AND_TESTS` and `BUILD_ONLY`; only predefined stages execute, and scenario payloads are never turned into shell commands. `jsonFieldExclusions` (max 20) names JSON body fields or dot paths ignored when comparing responses. One run per plan may be active at a time (`EXECUTION_RUN_CONFLICT`, `409`). Enabling execution requires `EXECUTION_MAVEN_CACHE_DIRECTORY` to point to a readable preloaded Maven repository; missing artifacts fail the build offline rather than triggering a download.

Run detail returns `{ "run": {...}, "steps": [{ "side", "versionId", "phase", "status", "exitCode", "durationMs", "detail", "log" }], "scenarioResults": [{ "scenarioId", "scenarioName", "side", "outcome", "comparison", "httpStatus", "responseBody", "durationMs", "detail", "errorCode" }], "invariantResults": [...] }`. Sides are `BASELINE`/`CANDIDATE`; phases `PREPARE`, `BUILD`, `TEST`, `SERVE`, `REQUEST`, `CLEANUP`; step statuses `PENDING`, `RUNNING`, `PASSED`, `FAILED`, `SKIPPED`, `TIMED_OUT`. Run status is `QUEUED`, `RUNNING`, `COMPLETED`, `FAILED` (baseline build failed) or `TIMED_OUT`. Evaluation status is `EXECUTED` only when every expected execution was attempted without timing out; `PARTIAL` when the candidate was not built, a side timed out or a scenario was never attempted; `NOT_EVALUATED` when the baseline could not be built.

The **Change Replay Certificate** (`GET .../certificate`) returns `runId`, `planId`, `status`, `evaluationStatus`, `generatedAt`, `baseline`/`candidate` version refs, `baselineSource`/`candidateSource` (`originalFilename`, `sizeBytes`, `sha256`), `environment` (profile, image, network mode, container user, CPUs, memory, PIDs limit, read-only root, offline builds, isolated dependency cache, policy version, ignored fields), `scenarioResults`, `testResults`, `executedScenarios`, `unverifiedScenarios` (scenarios never executed, each with a reason such as `SERVE_FAILED: ...`), `behaviourDifferences`, `newFailures`, `fixes`, `invariants`, `executionErrors` and `limitations`. Environment metadata is captured when the run is created and is not rewritten by later configuration changes. Runs created before that snapshot existed are labelled `legacy-unknown`, with unknown policy fields and an explicit limitation instead of inheriting current claims. A scenario only appears in `executedScenarios` when a real execution produced a `PASSED`, `FAILED` or `ERROR` outcome; unexecuted scenarios are never reported as passing. `executionErrors` covers stages that could not execute (prepare, build, serve, cleanup) or timed out; a genuinely failing test is an outcome reported in `testResults` and `newFailures`, not an execution error.

## WASKEL UI

`GET /app/` (and `/app/index.html`) serves the graph-first UI without authentication; the UI then authenticates against the same JWT API. `/app/app.js`, `/app/app.css` and the vendored `/app/vendor/d3.min.js` are static resources. `GET /` redirects to `/app/`.

## Errors

API errors use `application/problem+json` and a `code` extension.

| HTTP | Representative codes |
| --- | --- |
| `400` | `VALIDATION_ERROR`, `MALFORMED_REQUEST`, `INVALID_DOCUMENT`, `INVALID_REPOSITORY`, `INVALID_SCENARIO`, `INVALID_CAPTURE`, `INVALID_REPLAY_VERSION`, `INVALID_REPLAY_PLAN`, `REPLAY_PLAN_EMPTY` |
| `401` | `UNAUTHORIZED`, `INVALID_CREDENTIALS` |
| `403` | `FORBIDDEN` |
| `404` | `NOT_FOUND` |
| `409` | `DUPLICATE_EMAIL`, `DUPLICATE_DOCUMENT`, `DATA_CONFLICT`, `REPOSITORY_NOT_READY`, `EXECUTION_DISABLED`, `EXECUTION_RUN_CONFLICT` |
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
