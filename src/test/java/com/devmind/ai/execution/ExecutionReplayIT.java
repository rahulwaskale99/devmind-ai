package com.devmind.ai.execution;

import com.devmind.ai.repository.RepositoryProject;
import com.devmind.ai.repository.RepositoryProjectRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end execution tests against the real Docker sandbox. They build both
 * snapshots independently, run selected Maven tests, replay HTTP against a
 * containerised instance, and verify that every claim in the certificate is
 * backed by an actual execution.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers(disabledWithoutDocker = true)
class ExecutionReplayIT {
    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("pgvector/pgvector:pg16");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("devmind.ai.provider", () -> "local");
        registry.add("devmind.execution.enabled", () -> "true");
        registry.add("devmind.execution.build-timeout", () -> "PT8M");
        registry.add("devmind.execution.test-timeout", () -> "PT20S");
        registry.add("devmind.execution.request-timeout", () -> "PT60S");
        registry.add("devmind.execution.startup-timeout", () -> "PT2M");
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired RepositoryProjectRepository projectRepository;
    @Autowired JdbcTemplate jdbcTemplate;

    @BeforeAll
    static void requireDockerCli() {
        Assumptions.assumeTrue(dockerCliWorks(),
                "The docker CLI is required because execution is driven through it");
    }

    @Test
    void buildsBothSidesAndCertifiesTheDetectedRegression() throws Exception {
        String token = register();
        Tenant tenant = prepareTenant(token);
        byte[] candidateZip = LimitsFixture.zip(LimitsFixture.Variant.LIMIT_500);
        UUID candidateVersion = addCandidate(tenant, candidateZip, "limit-500");
        UUID planId = createPlan(tenant, candidateVersion);

        UUID runId = startRun(tenant, planId, "FULL", List.of());
        JsonNode detail = awaitRun(tenant, planId, runId);

        assertThat(detail.get("run").get("status").asText()).isEqualTo("COMPLETED");
        assertThat(detail.get("run").get("evaluationStatus").asText()).isEqualTo("EXECUTED");
        assertThat(errorCode(detail.get("run"))).isNull();

        List<String> steps = steps(detail);
        assertThat(steps).contains(
                "BASELINE PREPARE PASSED", "BASELINE BUILD PASSED", "CANDIDATE BUILD PASSED",
                "BASELINE TEST PASSED", "CANDIDATE TEST FAILED",
                "BASELINE SERVE PASSED", "CANDIDATE SERVE PASSED",
                "BASELINE REQUEST PASSED", "CANDIDATE REQUEST PASSED",
                "BASELINE CLEANUP PASSED", "CANDIDATE CLEANUP PASSED");
        JsonNode failedTest = step(detail, "CANDIDATE", "TEST");
        assertThat(failedTest.get("log").asText()).contains("keepsDailyLimitAtOneThousand");

        JsonNode lookup = scenarioResult(detail, tenant.lookupScenario(), "CANDIDATE");
        assertThat(lookup.get("outcome").asText()).isEqualTo("PASSED");
        assertThat(lookup.get("comparison").asText()).isEqualTo("CHANGED");
        assertThat(lookup.get("httpStatus").asInt()).isEqualTo(200);
        assertThat(lookup.get("responseBody").asText()).contains("\"limit\":500");

        JsonNode contract = scenarioResult(detail, tenant.contractScenario(), "CANDIDATE");
        assertThat(contract.get("outcome").asText()).isEqualTo("FAILED");
        assertThat(contract.get("comparison").asText()).isEqualTo("NEW_FAILURE");
        assertThat(errorCode(contract)).isNull();

        JsonNode certificate = getJson(token, runsUrl(tenant, planId) + "/" + runId + "/certificate");
        assertThat(certificate.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(certificate.get("evaluationStatus").asText()).isEqualTo("EXECUTED");
        assertThat(textValues(certificate.get("executedScenarios")))
                .containsExactlyInAnyOrder("Daily limit lookup (PASSED)",
                        "Daily limit contract test (FAILED)");
        assertThat(textValues(certificate.get("newFailures")))
                .containsExactly("Daily limit contract test");
        List<String> differences = textValues(certificate.get("behaviourDifferences"));
        assertThat(differences).hasSize(1);
        assertThat(differences.get(0)).contains("Daily limit lookup", "HTTP 200");
        assertThat(textValues(certificate.get("unverifiedScenarios"))).isEmpty();
        assertThat(certificate.get("environment").get("image").asText())
                .isEqualTo("maven:3.9-eclipse-temurin-21");
        assertThat(certificate.get("environment").get("networkMode").asText())
                .isEqualTo("build/test: none; replay: per-run internal bridge");
        assertThat(certificate.get("environment").get("containerUser").asText())
                .isEqualTo(System.getenv().getOrDefault("EXECUTION_CONTAINER_USER", "1000:1000"));
        assertThat(certificate.get("environment").get("rootFilesystemReadOnly").asBoolean()).isTrue();
        assertThat(certificate.get("environment").get("buildsOffline").asBoolean()).isTrue();
        assertThat(certificate.get("environment").get("dependencyCacheIsolated").asBoolean()).isTrue();
        assertThat(certificate.get("environment").get("policyVersion").asText())
                .isEqualTo("offline-none-v1");
        assertThat(certificate.get("baselineSource").get("sha256").asText())
                .isEqualTo(LimitsFixture.sha256(tenant.baselineZip()));
        assertThat(certificate.get("candidateSource").get("sha256").asText())
                .isEqualTo(LimitsFixture.sha256(candidateZip));
        assertThat(textValues(certificate.get("limitations"))).isNotEmpty();
        assertThat(textValues(certificate.get("executionErrors"))).isEmpty();

        jdbcTemplate.update("""
                UPDATE execution_runs
                SET environment_snapshot = NULL, network_mode = 'internal', image = 'legacy-image'
                WHERE id = ?
                """, runId);
        JsonNode legacyCertificate = getJson(token, runsUrl(tenant, planId) + "/" + runId + "/certificate");
        assertThat(legacyCertificate.get("environment").get("networkMode").asText()).isEqualTo("internal");
        assertThat(legacyCertificate.get("environment").get("image").asText()).isEqualTo("legacy-image");
        assertThat(legacyCertificate.get("environment").get("buildsOffline").isNull()).isTrue();
        assertThat(textValues(legacyCertificate.get("limitations")))
                .anyMatch(limitation -> limitation.contains("predates immutable environment snapshots"));

        JsonNode planDetail = getJson(token, plansUrl(tenant) + "/" + planId);
        assertThat(planDetail.get("plan").get("status").asText()).isEqualTo("RECORDED");
        JsonNode lookupRow = planScenario(planDetail, tenant.lookupScenario());
        assertThat(lookupRow.get("candidateOutcome").asText()).isEqualTo("PASSED");
        assertThat(lookupRow.get("comparison").asText()).isEqualTo("CHANGED");
        assertThat(lookupRow.get("evidenceSource").asText()).isEqualTo("RECORDED");
        JsonNode contractRow = planScenario(planDetail, tenant.contractScenario());
        assertThat(contractRow.get("candidateOutcome").asText()).isEqualTo("FAILED");
        assertThat(contractRow.get("comparison").asText()).isEqualTo("NEW_FAILURE");

        JsonNode report = getJson(token, plansUrl(tenant) + "/" + planId + "/report");
        assertThat(report.get("executionAvailable").asBoolean()).isTrue();
        assertThat(report.get("executionStatus").asText()).isEqualTo("AVAILABLE");
        assertThat(report.get("summary").get("scenarios").asInt()).isEqualTo(2);
        assertThat(report.get("summary").get("changed").asInt()).isEqualTo(1);
        assertThat(report.get("summary").get("newFailures").asInt()).isEqualTo(1);
        assertThat(report.get("summary").get("unknown").asInt()).isZero();
        assertThat(report.get("findings").findValuesAsText("kind"))
                .containsExactlyInAnyOrder("CHANGED_BEHAVIOUR", "NEW_FAILURE");

        assertThat(managedContainers(runId)).isEmpty();
    }

    @Test
    void excludesConfiguredFieldsAndNeverAttributesUnexecutedScenarios() throws Exception {
        String token = register();
        Tenant tenant = prepareTenant(token);
        UUID candidateVersion = addCandidate(tenant,
                LimitsFixture.zip(LimitsFixture.Variant.LIMIT_500), "limit-500");
        UUID fullPlan = createPlan(tenant, candidateVersion);

        UUID runId = startRun(tenant, fullPlan, "FULL", List.of("limit"));
        JsonNode detail = awaitRun(tenant, fullPlan, runId);
        assertThat(detail.get("run").get("status").asText()).isEqualTo("COMPLETED");
        JsonNode lookup = scenarioResult(detail, tenant.lookupScenario(), "CANDIDATE");
        assertThat(lookup.get("outcome").asText()).isEqualTo("PASSED");
        assertThat(lookup.get("comparison").asText()).isEqualTo("UNCHANGED");
        assertThat(lookup.get("responseBody").asText()).contains("\"limit\":500");

        JsonNode certificate = getJson(token, runsUrl(tenant, fullPlan) + "/" + runId + "/certificate");
        assertThat(textValues(certificate.get("behaviourDifferences"))).isEmpty();
        assertThat(textValues(certificate.get("newFailures")))
                .containsExactly("Daily limit contract test");
        assertThat(textValues(certificate.get("executedScenarios"))).hasSize(2);

        UUID testsPlan = createPlan(tenant, candidateVersion);
        UUID testsRun = startRun(tenant, testsPlan, "BUILD_AND_TESTS", List.of());
        JsonNode testsDetail = awaitRun(tenant, testsPlan, testsRun);
        assertThat(testsDetail.get("run").get("status").asText()).isEqualTo("COMPLETED");
        assertThat(testsDetail.get("run").get("evaluationStatus").asText()).isEqualTo("EXECUTED");
        List<String> phases = new ArrayList<>();
        testsDetail.get("steps").forEach(step -> phases.add(step.get("phase").asText()));
        assertThat(phases).doesNotContain("SERVE", "REQUEST");
        assertThat(phases).contains("TEST", "BUILD", "CLEANUP");

        JsonNode testsCertificate = getJson(token, runsUrl(tenant, testsPlan) + "/" + testsRun + "/certificate");
        assertThat(textValues(testsCertificate.get("executedScenarios")))
                .containsExactly("Daily limit contract test (FAILED)");
        List<String> unverified = textValues(testsCertificate.get("unverifiedScenarios"));
        assertThat(unverified).hasSize(1);
        assertThat(unverified.get(0)).startsWith("Daily limit lookup: not executed in this run");
        JsonNode lookupRows = testsDetail.get("scenarioResults");
        for (JsonNode row : lookupRows) {
            assertThat(row.get("scenarioId").asText()).isNotEqualTo(tenant.lookupScenario().toString());
        }

        JsonNode report = getJson(token, plansUrl(tenant) + "/" + testsPlan + "/report");
        assertThat(report.get("summary").get("newFailures").asInt()).isEqualTo(1);
        assertThat(report.get("summary").get("unknown").asInt()).isEqualTo(1);
        assertThat(report.get("findings").findValuesAsText("kind"))
                .containsExactlyInAnyOrder("NEW_FAILURE", "AWAITING_EVIDENCE");
    }

    @Test
    void reportsFailedBuildsServeFailuresAndTimeoutsWithoutInventingResults() throws Exception {
        String token = register();
        Tenant tenant = prepareTenant(token);

        UUID brokenBuild = addCandidate(tenant,
                LimitsFixture.zip(LimitsFixture.Variant.COMPILE_ERROR), "compile-error");
        UUID buildPlan = createPlan(tenant, brokenBuild);
        UUID buildRun = startRun(tenant, buildPlan, "BUILD_AND_TESTS", List.of());
        JsonNode buildDetail = awaitRun(tenant, buildPlan, buildRun);
        assertThat(buildDetail.get("run").get("status").asText()).isEqualTo("COMPLETED");
        assertThat(buildDetail.get("run").get("evaluationStatus").asText()).isEqualTo("PARTIAL");
        assertThat(buildDetail.get("run").get("errorCode").asText()).isEqualTo("BUILD_FAILED");
        assertThat(steps(buildDetail)).contains("CANDIDATE BUILD FAILED", "CANDIDATE CLEANUP PASSED");
        JsonNode buildCertificate = getJson(token, runsUrl(tenant, buildPlan) + "/" + buildRun + "/certificate");
        List<String> buildErrors = textValues(buildCertificate.get("executionErrors"));
        assertThat(buildErrors).hasSize(1);
        assertThat(buildErrors.get(0)).startsWith("CANDIDATE BUILD FAILED");
        assertThat(textValues(buildCertificate.get("unverifiedScenarios"))).hasSize(2);
        assertThat(textValues(buildCertificate.get("executedScenarios"))).isEmpty();
        assertThat(managedContainers(buildRun)).isEmpty();

        UUID deadServer = addCandidate(tenant,
                LimitsFixture.zip(LimitsFixture.Variant.SERVER_NOT_STARTED), "no-server");
        UUID servePlan = createPlan(tenant, deadServer);
        UUID serveRun = startRun(tenant, servePlan, "FULL", List.of());
        JsonNode serveDetail = awaitRun(tenant, servePlan, serveRun);
        assertThat(serveDetail.get("run").get("status").asText()).isEqualTo("COMPLETED");
        assertThat(serveDetail.get("run").get("evaluationStatus").asText()).isEqualTo("PARTIAL");
        assertThat(steps(serveDetail)).contains("CANDIDATE SERVE FAILED");
        JsonNode skipped = scenarioResult(serveDetail, tenant.lookupScenario(), "CANDIDATE");
        assertThat(skipped.get("outcome").asText()).isEqualTo("SKIPPED");
        assertThat(skipped.get("comparison").asText()).isEqualTo("UNKNOWN");
        assertThat(skipped.get("errorCode").asText()).isEqualTo("SERVE_FAILED");
        JsonNode serveCertificate = getJson(token, runsUrl(tenant, servePlan) + "/" + serveRun + "/certificate");
        List<String> serveErrors = textValues(serveCertificate.get("executionErrors"));
        assertThat(serveErrors).hasSize(1);
        assertThat(serveErrors.get(0)).startsWith("CANDIDATE SERVE FAILED");
        assertThat(textValues(serveCertificate.get("unverifiedScenarios")))
                .hasSize(2)
                .allSatisfy(reason -> assertThat(reason).contains("SERVE_FAILED"));
        assertThat(textValues(serveCertificate.get("executedScenarios"))).isEmpty();
        assertThat(managedContainers(serveRun)).isEmpty();

        UUID slowTest = addCandidate(tenant,
                LimitsFixture.zip(LimitsFixture.Variant.LIMIT_500_SLOW_TEST), "slow-test");
        UUID timeoutPlan = createPlan(tenant, slowTest);
        UUID timeoutRun = startRun(tenant, timeoutPlan, "BUILD_AND_TESTS", List.of());
        JsonNode timeoutDetail = awaitRun(tenant, timeoutPlan, timeoutRun);
        assertThat(timeoutDetail.get("run").get("status").asText()).isEqualTo("TIMED_OUT");
        assertThat(timeoutDetail.get("run").get("evaluationStatus").asText()).isEqualTo("PARTIAL");
        assertThat(steps(timeoutDetail)).contains("CANDIDATE TEST TIMED_OUT");
        JsonNode timedOut = scenarioResult(timeoutDetail, tenant.contractScenario(), "CANDIDATE");
        assertThat(timedOut.get("outcome").asText()).isEqualTo("ERROR");
        assertThat(timedOut.get("errorCode").asText()).isEqualTo("TEST_TIMED_OUT");
        JsonNode timeoutCertificate = getJson(token, runsUrl(tenant, timeoutPlan) + "/" + timeoutRun + "/certificate");
        List<String> timeoutErrors = textValues(timeoutCertificate.get("executionErrors"));
        assertThat(timeoutErrors).hasSize(1);
        assertThat(timeoutErrors.get(0)).startsWith("CANDIDATE TEST TIMED_OUT");
        assertThat(textValues(timeoutCertificate.get("executedScenarios")))
                .containsExactly("Daily limit contract test (ERROR)");
        assertThat(managedContainers(timeoutRun)).isEmpty();
    }

    private record Tenant(String token, UUID repositoryId, UUID lookupScenario, UUID contractScenario,
                          UUID baselineVersion, byte[] baselineZip) {
    }

    private Tenant prepareTenant(String token) throws Exception {
        byte[] baselineZip = LimitsFixture.zip(LimitsFixture.Variant.BASELINE);
        UUID repositoryId = uploadRepository(token, baselineZip);
        JsonNode testNode = findNode(token, repositoryId, "keepsDailyLimitAtOneThousand", "METHOD",
                "DailyLimitServiceTest.java");

        UUID lookup = createApiScenario(token, repositoryId, "Daily limit lookup");
        captureBaselineExchange(token, repositoryId, lookup);
        UUID contract = createApiScenario(token, repositoryId, "Daily limit contract test");
        captureBaselineExchange(token, repositoryId, contract);
        Map<String, Object> link = new LinkedHashMap<>();
        link.put("nodeId", testNode.get("id").asText());
        link.put("relation", "VERIFIES");
        link.put("evidence", "DailyLimitServiceTest.java:10");
        postJson(token, scenariosUrl(repositoryId) + "/" + contract + "/links", link, 200);

        UUID baselineVersion = createVersion(token, repositoryId, "BASELINE", "limits-base");
        attachSource(token, repositoryId, baselineVersion, "limits-baseline.zip", baselineZip);
        return new Tenant(token, repositoryId, lookup, contract, baselineVersion, baselineZip);
    }

    private UUID addCandidate(Tenant tenant, byte[] zip, String label) throws Exception {
        UUID version = createVersion(tenant.token(), tenant.repositoryId(), "CANDIDATE", label);
        attachSource(tenant.token(), tenant.repositoryId(), version, "limits-" + label + ".zip", zip);
        return version;
    }

    private UUID createPlan(Tenant tenant, UUID candidateVersion) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("baselineVersionId", tenant.baselineVersion().toString());
        body.put("candidateVersionId", candidateVersion.toString());
        body.put("notes", "Execution-backed replay");
        return UUID.fromString(postJson(tenant.token(), plansUrl(tenant), body, 201).get("id").asText());
    }

    private UUID startRun(Tenant tenant, UUID planId, String profile, List<String> exclusions)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("profile", profile);
        body.put("jsonFieldExclusions", exclusions);
        JsonNode run = postJson(tenant.token(), runsUrl(tenant, planId), body, 202);
        assertThat(run.get("profile").asText()).isEqualTo(profile);
        assertThat(run.get("jsonFieldExclusions").size()).isEqualTo(exclusions.size());
        return UUID.fromString(run.get("id").asText());
    }

    private JsonNode awaitRun(Tenant tenant, UUID planId, UUID runId) throws Exception {
        String url = runsUrl(tenant, planId) + "/" + runId;
        await().atMost(Duration.ofMinutes(20)).pollInterval(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(getJson(tenant.token(), url).get("run").get("status").asText())
                        .isIn("COMPLETED", "FAILED", "TIMED_OUT"));
        return getJson(tenant.token(), url);
    }

    private String errorCode(JsonNode node) {
        JsonNode code = node.get("errorCode");
        return code == null || code.isNull() ? null : code.asText();
    }

    private List<String> steps(JsonNode detail) {
        List<String> steps = new ArrayList<>();
        detail.get("steps").forEach(step -> steps.add(step.get("side").asText() + " "
                + step.get("phase").asText() + " " + step.get("status").asText()));
        return steps;
    }

    private JsonNode step(JsonNode detail, String side, String phase) {
        for (JsonNode step : detail.get("steps")) {
            if (side.equals(step.get("side").asText()) && phase.equals(step.get("phase").asText())) {
                return step;
            }
        }
        throw new AssertionError("No " + side + " " + phase + " step");
    }

    private JsonNode scenarioResult(JsonNode detail, UUID scenarioId, String side) {
        for (JsonNode result : detail.get("scenarioResults")) {
            if (scenarioId.toString().equals(result.get("scenarioId").asText())
                    && side.equals(result.get("side").asText())) {
                return result;
            }
        }
        throw new AssertionError("No " + side + " result for scenario " + scenarioId);
    }

    private JsonNode planScenario(JsonNode planDetail, UUID scenarioId) {
        for (JsonNode scenario : planDetail.get("scenarios")) {
            if (scenarioId.toString().equals(scenario.get("scenarioId").asText())) {
                return scenario;
            }
        }
        throw new AssertionError("No plan scenario " + scenarioId);
    }

    private UUID uploadRepository(String token, byte[] content) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "limits-service.zip", "application/zip", content);
        MvcResult result = mockMvc.perform(multipart("/api/v1/repositories").file(file)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID repositoryId = UUID.fromString(objectMapper.readTree(result.getResponse()
                .getContentAsString()).get("id").asText());
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            RepositoryProject project = projectRepository.findById(repositoryId).orElseThrow();
            assertThat(project.getStatus()).isNotEqualTo(RepositoryProject.Status.PROCESSING);
        });
        RepositoryProject project = projectRepository.findById(repositoryId).orElseThrow();
        assertThat(project.getStatus())
                .as("analysis error code: %s", project.getErrorCode())
                .isEqualTo(RepositoryProject.Status.READY);
        return repositoryId;
    }

    private JsonNode findNode(String token, UUID repositoryId, String query, String kind,
                              String fileSuffix) throws Exception {
        JsonNode content = getJson(token, "/api/v1/repositories/" + repositoryId + "/graph/nodes"
                + "?q=" + query + "&kind=" + kind + "&size=50").get("content");
        for (JsonNode node : content) {
            if (node.get("filePath").asText().endsWith(fileSuffix)) {
                return node;
            }
        }
        throw new AssertionError("No " + kind + " node matching '" + query + "' in " + fileSuffix);
    }

    private UUID createApiScenario(String token, UUID repositoryId, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("description", "Replay GET /limits/daily against the candidate build");
        body.put("type", "API_REQUEST");
        return UUID.fromString(postJson(token, scenariosUrl(repositoryId), body, 201).get("id").asText());
    }

    private void captureBaselineExchange(String token, UUID repositoryId, UUID scenarioId) throws Exception {
        Map<String, Object> capture = new LinkedHashMap<>();
        capture.put("kind", "API_EXCHANGE");
        capture.put("source", "MANUAL_RECORDING");
        capture.put("httpMethod", "GET");
        capture.put("path", "/limits/daily");
        capture.put("responseStatus", 200);
        capture.put("responseBody", "{\"limit\":1000,\"currency\":\"INR\"}");
        capture.put("durationMs", 12);
        capture.put("outcome", "PASSED");
        capture.put("observedAt", "2026-11-20T10:00:00Z");
        postJson(token, scenariosUrl(repositoryId) + "/" + scenarioId + "/captures", capture, 201);
    }

    private UUID createVersion(String token, UUID repositoryId, String role, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("role", role);
        body.put("name", name + "-" + LimitsFixture.randomSuffix());
        return UUID.fromString(postJson(token, "/api/v1/repositories/" + repositoryId + "/replay/versions",
                body, 201).get("id").asText());
    }

    private void attachSource(String token, UUID repositoryId, UUID versionId,
                              String filename, byte[] content) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", filename, "application/zip", content);
        mockMvc.perform(multipart("/api/v1/repositories/" + repositoryId + "/replay/versions/"
                        + versionId + "/source").file(file).header("Authorization", bearer(token)))
                .andExpect(status().isCreated());
    }

    private String scenariosUrl(UUID repositoryId) {
        return "/api/v1/repositories/" + repositoryId + "/scenarios";
    }

    private String plansUrl(Tenant tenant) {
        return "/api/v1/repositories/" + tenant.repositoryId() + "/replay/plans";
    }

    private String runsUrl(Tenant tenant, UUID planId) {
        return plansUrl(tenant) + "/" + planId + "/runs";
    }

    private JsonNode getJson(String token, String url) throws Exception {
        MvcResult result = mockMvc.perform(get(url).header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode postJson(String token, String url, Map<String, ?> body, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(post(url)
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private List<String> textValues(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(value -> values.add(value.asText()));
        return values;
    }

    private String register() throws Exception {
        String email = "execution-" + LimitsFixture.randomSuffix() + "@example.com";
        MvcResult result = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email, "password", "strong-password", "displayName", "Engineer"))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .get("accessToken").asText();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private List<String> managedContainers(UUID runId) throws Exception {
        Process process = new ProcessBuilder("docker", "ps", "-a", "-q",
                "--filter", "label=waskel.run=" + runId)
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertThat(process.waitFor(60, TimeUnit.SECONDS)).isTrue();
        return output.isEmpty() ? List.of() : List.of(output.split("\\s+"));
    }

    private static boolean dockerCliWorks() {
        try {
            Process process = new ProcessBuilder("docker", "version", "--format", "{{.Server.Version}}")
                    .redirectErrorStream(true)
                    .start();
            process.getInputStream().readAllBytes();
            return process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0;
        } catch (Exception ex) {
            return false;
        }
    }
}
