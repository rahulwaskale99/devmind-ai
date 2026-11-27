package com.devmind.ai.repository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class ArchitectureIntelligenceIT {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg16");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("devmind.ai.provider", () -> "local");
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired RepositoryProjectRepository projectRepository;

    @Test
    void exposesArchitectureGroupingAndEvidenceBackedPaths() throws Exception {
        String token = register("architecture-owner@example.com");
        UUID repositoryId = uploadFixtureRepository(token, "payment-architecture.zip");

        JsonNode typeView = getJson("/api/v1/repositories/{id}/graph/architecture", token, repositoryId,
                null, Map.of("groupBy", "TYPE"));
        assertThat(typeView.get("nodeCount").asInt()).isEqualTo(10);
        JsonNode paymentService = archNode(typeView.get("nodes"), "PaymentService");
        assertThat(paymentService.get("kind").asText()).isEqualTo("CLASS");
        assertThat(paymentService.get("packageName").asText()).isEqualTo("com.acme.payment");
        assertThat(paymentService.get("nodeId").isNull()).isFalse();
        UUID paymentServiceId = UUID.fromString(paymentService.get("nodeId").asText());

        JsonNode limitService = archNode(typeView.get("nodes"), "DailyLimitService");
        assertThat(hasEdge(typeView.get("edges"), paymentServiceId.toString(),
                limitService.get("nodeId").asText(), "DEPENDS_ON")).isTrue();
        assertThat(typeView.get("edges").findValuesAsText("filePath"))
                .anyMatch(path -> path.endsWith("PaymentService.java"));

        JsonNode packageView = getJson("/api/v1/repositories/{id}/graph/architecture", token, repositoryId,
                null, Map.of("groupBy", "PACKAGE"));
        assertThat(packageView.get("nodeCount").asInt()).isEqualTo(1);
        JsonNode packageNode = packageView.get("nodes").get(0);
        assertThat(packageNode.get("name").asText()).isEqualTo("com.acme.payment");
        assertThat(packageNode.get("typeCount").asInt()).isGreaterThan(5);
        assertThat(packageView.get("edgeCount").asInt()).isZero();

        JsonNode fileView = getJson("/api/v1/repositories/{id}/graph/architecture", token, repositoryId,
                null, Map.of("groupBy", "FILE"));
        assertThat(fileView.get("nodes").size()).isGreaterThan(5);
        assertThat(fileView.get("nodes").findValuesAsText("filePath"))
                .anyMatch(path -> path.endsWith("PaymentService.java"));
        assertThat(fileView.get("edges").findValuesAsText("filePath"))
                .anyMatch(path -> path.endsWith("PaymentService.java"));

        JsonNode controller = findNode(token, repositoryId, "PaymentController", "CLASS", "PaymentController.java");
        assertThat(controller.get("annotations").asText()).contains("RestController", "RequestMapping");
        assertThat(controller.get("packageName").asText()).isEqualTo("com.acme.payment");
        assertThat(controller.get("startLine").asInt()).isGreaterThan(0);

        JsonNode endpoint = findNode(token, repositoryId, "/api/payments", "API_ENDPOINT", "PaymentController.java");
        assertThat(endpoint.get("annotations").asText()).isEqualTo("PostMapping");
        assertThat(endpoint.get("httpMethod").asText()).isEqualTo("POST");

        JsonNode createMethod = findNode(token, repositoryId, "create", "METHOD", "PaymentController.java");
        JsonNode insertPayment = findNode(token, repositoryId, "insertPayment", "METHOD", "PaymentRepository.java");
        JsonNode paths = getJson("/api/v1/repositories/{id}/graph/nodes/{nodeId}/paths", token, repositoryId,
                UUID.fromString(createMethod.get("id").asText()),
                Map.of("targetNodeId", insertPayment.get("id").asText(), "maxLength", "8"));
        assertThat(paths.get("direction").asText()).isEqualTo("FORWARD");
        assertThat(paths.get("pathCount").asInt()).isGreaterThanOrEqualTo(1);
        List<String> hopNames = new ArrayList<>();
        paths.get("paths").get(0).get("nodes").forEach(node -> hopNames.add(node.get("name").asText()));
        assertThat(hopNames).contains("create", "process", "insertPayment");
        assertThat(paths.get("paths").get(0).get("edges").findValuesAsText("filePath"))
                .anyMatch(path -> path.endsWith("PaymentController.java"))
                .anyMatch(path -> path.endsWith("PaymentService.java"));
    }

    @Test
    void capturesScenarioEvidenceAndProducesReplayReport() throws Exception {
        String token = register("behaviour-owner@example.com");
        UUID repositoryId = uploadFixtureRepository(token, "payment-behaviour.zip");

        JsonNode endpoint = findNode(token, repositoryId, "/api/payments", "API_ENDPOINT", "PaymentController.java");
        UUID endpointId = UUID.fromString(endpoint.get("id").asText());
        JsonNode process = findNode(token, repositoryId, "process", "METHOD", "PaymentService.java");
        UUID processId = UUID.fromString(process.get("id").asText());
        JsonNode testMethod = findNode(token, repositoryId, "rejectsAmountsAboveDailyLimit", "METHOD",
                "PaymentServiceTest.java");

        Map<String, Object> createBody = new LinkedHashMap<>();
        createBody.put("name", "Daily transfer limit");
        createBody.put("description", "Creating a payment above the daily transfer limit is rejected");
        createBody.put("type", "API_REQUEST");
        createBody.put("entryNodeId", endpointId.toString());
        JsonNode scenario = postJson(token, "/api/v1/repositories/{id}/scenarios", repositoryId, createBody, 201);
        UUID scenarioId = UUID.fromString(scenario.get("id").asText());
        assertThat(scenario.get("status").asText()).isEqualTo("DRAFT");
        assertThat(scenario.get("entryNodeName").asText()).isEqualTo("POST /api/payments");

        Map<String, Object> capture = new LinkedHashMap<>();
        capture.put("kind", "API_EXCHANGE");
        capture.put("source", "MANUAL_RECORDING");
        capture.put("httpMethod", "POST");
        capture.put("path", "/api/payments");
        capture.put("requestHeaders", Map.of("Content-Type", "application/json"));
        capture.put("requestBody", "{\"reference\":\"tx-1\",\"amount\":125000.00}");
        capture.put("responseStatus", 201);
        capture.put("responseBody", "{\"reference\":\"tx-1\",\"amount\":125000.00}");
        capture.put("durationMs", 118);
        capture.put("outcome", "PASSED");
        capture.put("observedAt", Instant.parse("2026-11-20T10:00:00Z").toString());
        JsonNode captured = postJson(token, "/api/v1/repositories/{id}/scenarios/{scenarioId}/captures",
                repositoryId, capture, 201, scenarioId);
        assertThat(captured.get("scenario").get("status").asText()).isEqualTo("CAPTURED");
        assertThat(captured.get("captures").size()).isEqualTo(1);
        assertThat(captured.get("captures").get(0).get("path").asText()).isEqualTo("/api/payments");

        Map<String, Object> invalidCapture = new LinkedHashMap<>();
        invalidCapture.put("kind", "API_EXCHANGE");
        invalidCapture.put("source", "MANUAL_RECORDING");
        invalidCapture.put("httpMethod", "POST");
        invalidCapture.put("path", "api/payments");
        invalidCapture.put("outcome", "PASSED");
        postExpectError(token, "/api/v1/repositories/{id}/scenarios/{scenarioId}/captures",
                repositoryId, invalidCapture, 400, "INVALID_CAPTURE", scenarioId);

        Map<String, Object> invariant = new LinkedHashMap<>();
        invariant.put("name", "Limit is enforced before persistence");
        invariant.put("statement", "No payment above 50000.00 is persisted for the same UTC day.");
        invariant.put("severity", "HIGH");
        JsonNode invariantDetail = postJson(token,
                "/api/v1/repositories/{id}/scenarios/{scenarioId}/invariants",
                repositoryId, invariant, 201, scenarioId);
        assertThat(invariantDetail.get("invariants").size()).isEqualTo(1);
        assertThat(invariantDetail.get("invariants").get(0).get("verificationStatus").asText())
                .isEqualTo("UNVERIFIED");

        JsonNode linked = postJson(token, "/api/v1/repositories/{id}/scenarios/{scenarioId}/links",
                repositoryId, Map.of("nodeId", endpointId.toString(), "relation", "ENTRY_POINT",
                        "evidence", "PaymentController.java:21"), 200, scenarioId);
        assertThat(linked.get("links").size()).isEqualTo(1);
        assertThat(linked.get("links").get(0).get("nodeId").asText()).isEqualTo(endpointId.toString());
        assertThat(linked.get("links").get(0).get("filePath").asText()).endsWith("PaymentController.java");

        JsonNode exercises = postJson(token, "/api/v1/repositories/{id}/scenarios/{scenarioId}/links",
                repositoryId, Map.of("nodeId", processId.toString(), "relation", "EXERCISES",
                        "evidence", "PaymentService.java:20"), 200, scenarioId);
        assertThat(exercises.get("links").size()).isEqualTo(2);

        Map<String, Object> testEvidence = new LinkedHashMap<>();
        testEvidence.put("testName", "rejectsAmountsAboveDailyLimit");
        testEvidence.put("suite", "PaymentServiceTest");
        testEvidence.put("status", "PASSED");
        testEvidence.put("durationMs", 64);
        testEvidence.put("source", "AUTOMATED_TEST");
        testEvidence.put("evidenceUrl", "https://ci.example.com/builds/42");
        testEvidence.put("testNodeId", testMethod.get("id").asText());
        JsonNode withTests = postJson(token, "/api/v1/repositories/{id}/scenarios/{scenarioId}/tests",
                repositoryId, testEvidence, 201, scenarioId);
        assertThat(withTests.get("testEvidence").size()).isEqualTo(1);
        assertThat(withTests.get("testEvidence").get(0).get("testNodeName").asText())
                .isEqualTo("rejectsAmountsAboveDailyLimit");
        assertThat(withTests.get("scenario").get("testEvidenceCount").asInt()).isEqualTo(1);

        JsonNode baseline = postJson(token, "/api/v1/repositories/{id}/replay/versions",
                repositoryId, Map.of("role", "BASELINE", "name", "v1.4.0", "commitRef", "a1b2c3d"), 201);
        JsonNode candidate = postJson(token, "/api/v1/repositories/{id}/replay/versions",
                repositoryId, Map.of("role", "CANDIDATE", "name", "v1.5.0", "commitRef", "e4f5a6b"), 201);
        String baselineId = baseline.get("id").asText();
        String candidateId = candidate.get("id").asText();

        Map<String, Object> planRequest = new LinkedHashMap<>();
        planRequest.put("baselineVersionId", baselineId);
        planRequest.put("candidateVersionId", candidateId);
        planRequest.put("notes", "Verify the daily limit behaviour after the refactor");
        JsonNode plan = postJson(token, "/api/v1/repositories/{id}/replay/plans", repositoryId, planRequest, 201);
        UUID planId = UUID.fromString(plan.get("id").asText());
        assertThat(plan.get("status").asText()).isEqualTo("PLANNED");
        assertThat(plan.get("scenarioCount").asInt()).isEqualTo(1);
        assertThat(plan.get("recordedCount").asInt()).isZero();

        JsonNode planDetail = getJson("/api/v1/repositories/{id}/replay/plans/{planId}", token,
                repositoryId, null, Map.of(), planId);
        JsonNode planScenario = planDetail.get("scenarios").get(0);
        assertThat(planScenario.get("scenarioId").asText()).isEqualTo(scenarioId.toString());
        assertThat(planScenario.get("baselineOutcome").asText()).isEqualTo("PASSED");
        assertThat(planScenario.get("candidateOutcome")).isNull();
        assertThat(planScenario.get("comparison").asText()).isEqualTo("UNKNOWN");
        assertThat(planScenario.get("evidenceSource").asText()).isEqualTo("BASELINE_CAPTURE");

        postExpectError(token, "/api/v1/repositories/{id}/replay/plans", repositoryId,
                Map.of("baselineVersionId", baselineId, "candidateVersionId", baselineId),
                400, "INVALID_REPLAY_PLAN");

        JsonNode recorded = postJson(token,
                "/api/v1/repositories/{id}/replay/plans/{planId}/scenarios/{scenarioId}/candidate",
                repositoryId, Map.of("outcome", "FAILED", "source", "MANUAL_RECORDING",
                        "notes", "Candidate build returns 500 for the same request"), 200, planId, scenarioId);
        assertThat(recorded.get("candidateOutcome").asText()).isEqualTo("FAILED");
        assertThat(recorded.get("comparison").asText()).isEqualTo("NEW_FAILURE");
        assertThat(recorded.get("evidenceSource").asText()).isEqualTo("RECORDED");

        JsonNode report = getJson("/api/v1/repositories/{id}/replay/plans/{planId}/report", token,
                repositoryId, null, Map.of(), planId);
        assertThat(report.get("executionAvailable").asBoolean()).isFalse();
        assertThat(report.get("executionStatus").asText()).isEqualTo("NOT_EVALUATED");
        assertThat(report.get("status").asText()).isEqualTo("RECORDED");
        assertThat(report.get("summary").get("scenarios").asInt()).isEqualTo(1);
        assertThat(report.get("summary").get("newFailures").asInt()).isEqualTo(1);
        assertThat(report.get("summary").get("unknown").asInt()).isZero();
        assertThat(report.get("findings").get(0).get("kind").asText()).isEqualTo("NEW_FAILURE");
        assertThat(report.get("findings").get(0).get("severity").asText()).isEqualTo("HIGH");
        assertThat(report.get("limitations").size()).isGreaterThanOrEqualTo(2);
        assertThat(textValues(report.get("limitations")))
                .anyMatch(text -> text.contains("does not execute repository code"));

        String otherToken = register("behaviour-outsider@example.com");
        expectNotFound(otherToken, "/api/v1/repositories/{id}/scenarios/{scenarioId}", repositoryId, scenarioId);
        expectNotFound(otherToken, "/api/v1/repositories/{id}/replay/plans/{planId}/report",
                repositoryId, planId);
        postExpectError(otherToken, "/api/v1/repositories/{id}/scenarios/{scenarioId}/captures",
                repositoryId, capture, 404, "NOT_FOUND", scenarioId);
    }

    @Test
    void detectsCircularDependenciesAndReportsEmptyArchitecture() throws Exception {
        String token = register("cycles-owner@example.com");
        Map<String, String> cycleSources = new LinkedHashMap<>();
        cycleSources.put("cycle-service/src/main/java/com/cycle/A.java", """
                package com.cycle;

                public class A {
                    private B b;

                    public B b() {
                        return b;
                    }
                }
                """);
        cycleSources.put("cycle-service/src/main/java/com/cycle/B.java", """
                package com.cycle;

                public class B {
                    private A a;

                    public A a() {
                        return a;
                    }
                }
                """);
        UUID cycleRepository = upload(token, "cycle-service.zip", RepositoryTestFixtures.zip(cycleSources));
        awaitReady(cycleRepository);

        JsonNode cycles = getJson("/api/v1/repositories/{id}/graph/cycles", token, cycleRepository, null, Map.of());
        assertThat(cycles.get("count").asInt()).isGreaterThanOrEqualTo(1);
        JsonNode component = cycles.get("cycles").get(0);
        assertThat(component.get("nodeCount").asInt()).isEqualTo(2);
        List<String> names = new ArrayList<>();
        component.get("nodes").forEach(node -> names.add(node.get("name").asText()));
        assertThat(names).containsExactlyInAnyOrder("A", "B");
        assertThat(textValues(component.get("edgeKinds"))).contains("DEPENDS_ON");

        JsonNode baseline = postJson(token, "/api/v1/repositories/{id}/replay/versions", cycleRepository,
                Map.of("role", "BASELINE", "name", "v1"), 201);
        JsonNode candidate = postJson(token, "/api/v1/repositories/{id}/replay/versions", cycleRepository,
                Map.of("role", "CANDIDATE", "name", "v2"), 201);
        String baselineId = baseline.get("id").asText();
        postExpectError(token, "/api/v1/repositories/{id}/replay/plans", cycleRepository,
                Map.of("baselineVersionId", baselineId, "candidateVersionId", candidate.get("id").asText()),
                400, "REPLAY_PLAN_EMPTY");

        UUID emptyRepository = upload(token, "package-only.zip",
                RepositoryTestFixtures.zip(Map.of(
                        "package-service/src/main/java/com/packageonly/package-info.java",
                        "/** Module marker that declares no types. */\npackage com.packageonly;\n")));
        awaitReady(emptyRepository);
        JsonNode emptyArchitecture = getJson("/api/v1/repositories/{id}/graph/architecture", token,
                emptyRepository, null, Map.of("groupBy", "TYPE"));
        assertThat(emptyArchitecture.get("nodeCount").asInt()).isZero();
        assertThat(emptyArchitecture.get("nodes").size()).isZero();
        JsonNode emptyNodes = getJson("/api/v1/repositories/{id}/graph/nodes", token, emptyRepository,
                null, Map.of("size", "10"));
        assertThat(emptyNodes.get("totalElements").asLong()).isEqualTo(1);
        assertThat(emptyNodes.get("content").get(0).get("kind").asText()).isEqualTo("FILE");
        JsonNode emptyCycles = getJson("/api/v1/repositories/{id}/graph/cycles", token, emptyRepository,
                null, Map.of());
        assertThat(emptyCycles.get("count").asInt()).isZero();
    }

    @Test
    void servesWaskelShellWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/app/index.html"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("WASKEL")));
        mockMvc.perform(get("/app/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("forceSimulation")));
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(forwardedUrl("index.html"));
        mockMvc.perform(get("/api/v1/repositories"))
                .andExpect(status().isUnauthorized());
    }

    private UUID uploadFixtureRepository(String token, String filename) throws Exception {
        UUID repositoryId = upload(token, filename, RepositoryTestFixtures.paymentServiceZip());
        awaitReady(repositoryId);
        return repositoryId;
    }

    private UUID upload(String token, String filename, byte[] content) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", filename, "application/zip", content);
        MvcResult result = mockMvc.perform(multipart("/api/v1/repositories").file(file)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andReturn();
        return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString())
                .get("id").asText());
    }

    private void awaitReady(UUID repositoryId) {
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            RepositoryProject project = projectRepository.findById(repositoryId).orElseThrow();
            assertThat(project.getStatus()).isNotEqualTo(RepositoryProject.Status.PROCESSING);
        });
        RepositoryProject project = projectRepository.findById(repositoryId).orElseThrow();
        assertThat(project.getStatus())
                .as("analysis error code: %s", project.getErrorCode())
                .isEqualTo(RepositoryProject.Status.READY);
    }

    private JsonNode findNode(String token, UUID repositoryId, String query, String kind,
                              String fileSuffix) throws Exception {
        JsonNode content = getJson("/api/v1/repositories/{id}/graph/nodes", token, repositoryId, null,
                Map.of("q", query, "kind", kind, "size", "50")).get("content");
        for (JsonNode node : content) {
            if (node.get("filePath").asText().endsWith(fileSuffix)) {
                return node;
            }
        }
        throw new AssertionError("No " + kind + " node matching '" + query + "' in " + fileSuffix);
    }

    private JsonNode archNode(JsonNode nodes, String name) {
        for (JsonNode node : nodes) {
            if (name.equals(node.get("name").asText())) {
                return node;
            }
        }
        throw new AssertionError("Architecture node not found: " + name);
    }

    private boolean hasEdge(JsonNode edges, String sourceId, String targetId, String kind) {
        for (JsonNode edge : edges) {
            if (sourceId.equals(edge.get("sourceId").asText())
                    && targetId.equals(edge.get("targetId").asText())
                    && kind.equals(edge.get("kind").asText())) {
                return true;
            }
        }
        return false;
    }

    private List<String> textValues(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asText()));
        return values;
    }

    private JsonNode getJson(String template, String token, UUID repositoryId, UUID nodeId,
                             Map<String, String> query, Object... uriVariables) throws Exception {
        MockHttpServletRequestBuilder request = nodeId == null
                ? get(template, prepend(repositoryId, uriVariables))
                : get(template, prepend(repositoryId, prepend(nodeId, uriVariables)));
        request.header("Authorization", bearer(token));
        for (Map.Entry<String, String> parameter : query.entrySet()) {
            request.param(parameter.getKey(), parameter.getValue());
        }
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode postJson(String token, String template, UUID repositoryId, Map<String, ?> body,
                              int expectedStatus, Object... uriVariables) throws Exception {
        MvcResult result = mockMvc.perform(post(template, prepend(repositoryId, uriVariables))
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private void postExpectError(String token, String template, UUID repositoryId, Map<String, ?> body,
                                 int expectedStatus, String code, Object... uriVariables) throws Exception {
        mockMvc.perform(post(template, prepend(repositoryId, uriVariables))
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().is(expectedStatus))
                .andExpect(jsonPath("$.code").value(code));
    }

    private void expectNotFound(String token, String template, UUID repositoryId, UUID entityId)
            throws Exception {
        mockMvc.perform(get(template, repositoryId, entityId).header("Authorization", bearer(token)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    private Object[] prepend(Object first, Object[] rest) {
        Object[] values = new Object[rest.length + 1];
        values[0] = first;
        System.arraycopy(rest, 0, values, 1, rest.length);
        return values;
    }

    private String register(String email) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "email", email, "password", "strong-password", "displayName", "Engineer"));
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("accessToken").asText();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
