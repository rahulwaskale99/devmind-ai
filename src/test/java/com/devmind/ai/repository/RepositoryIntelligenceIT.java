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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
class RepositoryIntelligenceIT {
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
    void analyzesRealSpringRepositoryAndAnswersGraphQuestions() throws Exception {
        String token = register("repository-owner@example.com");
        UUID repositoryId = uploadRepository(token);

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            RepositoryProject project = projectRepository.findById(repositoryId).orElseThrow();
            assertThat(project.getStatus()).isNotEqualTo(RepositoryProject.Status.PROCESSING);
        });
        RepositoryProject project = projectRepository.findById(repositoryId).orElseThrow();
        assertThat(project.getStatus())
                .as("analysis error code: %s", project.getErrorCode())
                .isEqualTo(RepositoryProject.Status.READY);
        assertThat(project.getNodeCount()).isGreaterThan(20);
        assertThat(project.getEdgeCount()).isGreaterThan(20);

        mockMvc.perform(get("/api/v1/repositories/{id}/graph/summary", repositoryId)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodesByKind.API_ENDPOINT").value(1))
                .andExpect(jsonPath("$.nodesByKind.DATABASE_TABLE").value(1))
                .andExpect(jsonPath("$.edgesByKind.CALLS").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.edgesByKind.MAPS_TO_TABLE").value(1));

        JsonNode limitNode = searchNode(token, repositoryId, "isWithinLimit", "METHOD");
        UUID limitNodeId = UUID.fromString(limitNode.get("id").asText());
        assertThat(limitNode.get("filePath").asText()).endsWith("DailyLimitService.java");

        mockMvc.perform(get("/api/v1/repositories/{id}/graph/nodes/{nodeId}",
                        repositoryId, limitNodeId).header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.node.qualifiedName")
                        .value(org.hamcrest.Matchers.containsString("DailyLimitService")))
                .andExpect(jsonPath("$.sourceExcerpt")
                        .value(org.hamcrest.Matchers.containsString("compareTo(DAILY_LIMIT)")))
                .andExpect(jsonPath("$.sourceTruncated").value(false));

        JsonNode callers = getJson("/api/v1/repositories/{id}/graph/nodes/{nodeId}/callers",
                token, repositoryId, limitNodeId, Map.of("depth", "4"));
        assertThat(nodeNames(callers.get("nodes"))).contains("check");

        JsonNode impact = getJson("/api/v1/repositories/{id}/graph/nodes/{nodeId}/impact",
                token, repositoryId, limitNodeId, Map.of("depth", "6"));
        assertThat(nodeKinds(impact.get("nodes"))).contains("API_ENDPOINT", "METHOD");
        assertThat(nodeNames(impact.get("nodes"))).contains("storesAmountWithinDailyLimit");

        JsonNode affectedTests = getJson("/api/v1/repositories/{id}/graph/nodes/{nodeId}/affected-tests",
                token, repositoryId, limitNodeId, Map.of("depth", "6"));
        assertThat(affectedTests.get("count").asInt()).isEqualTo(2);
        assertThat(affectedTestNames(affectedTests.get("tests")))
                .containsExactlyInAnyOrder("rejectsAmountsAboveDailyLimit", "storesAmountWithinDailyLimit");

        JsonNode dependencyEdges = getJson("/api/v1/repositories/{id}/graph/nodes/{nodeId}/dependencies",
                token, repositoryId, limitNodeId, Map.of());
        assertThat(dependencyEdges.findValuesAsText("kind")).doesNotContain("CONTAINS");

        JsonNode endpoint = searchNode(token, repositoryId, "/api/payments", "API_ENDPOINT");
        UUID endpointId = UUID.fromString(endpoint.get("id").asText());
        assertThat(endpoint.get("httpMethod").asText()).isEqualTo("POST");

        JsonNode flow = getJson("/api/v1/repositories/{id}/graph/api-flows/{nodeId}",
                token, repositoryId, endpointId, Map.of("depth", "6"));
        assertThat(nodeNames(flow.get("nodes")))
                .contains("create", "process", "insertPayment", "Payment", "payments");
        assertThat(flow.get("edges").findValuesAsText("kind"))
                .contains("HANDLED_BY", "CALLS", "ACCESSES_ENTITY", "MAPS_TO_TABLE");
        assertThat(flow.get("edges").findValuesAsText("filePath"))
                .anyMatch(path -> path.endsWith("PaymentService.java"))
                .anyMatch(path -> path.endsWith("PaymentRepository.java"))
                .anyMatch(path -> path.endsWith("Payment.java"));

        String otherToken = register("other-owner@example.com");
        mockMvc.perform(get("/api/v1/repositories/{id}", repositoryId)
                        .header("Authorization", bearer(otherToken)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void rejectsNonZipRepositoryUpload() throws Exception {
        String token = register("invalid-repository@example.com");
        MockMultipartFile file = new MockMultipartFile("file", "not-a-repository.zip",
                "application/zip", "not a zip".getBytes(StandardCharsets.UTF_8));

        mockMvc.perform(multipart("/api/v1/repositories").file(file)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_REPOSITORY"));
    }

    private UUID uploadRepository(String token) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "payment-service.zip",
                "application/zip", RepositoryTestFixtures.paymentServiceZip());
        MvcResult result = mockMvc.perform(multipart("/api/v1/repositories").file(file)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PROCESSING"))
                .andReturn();
        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        return UUID.fromString(response.get("id").asText());
    }

    private JsonNode searchNode(String token, UUID repositoryId, String query, String kind) throws Exception {
        JsonNode response = getJson("/api/v1/repositories/{id}/graph/nodes", token, repositoryId, null,
                Map.of("q", query, "kind", kind, "size", "20"));
        JsonNode content = response.get("content");
        assertThat(content).isNotEmpty();
        return content.get(0);
    }

    private JsonNode getJson(String template, String token, UUID repositoryId, UUID nodeId,
                             Map<String, String> query) throws Exception {
        MockHttpServletRequestBuilder request = nodeId == null
                ? get(template, repositoryId)
                : get(template, repositoryId, nodeId);
        request.header("Authorization", bearer(token));
        for (Map.Entry<String, String> parameter : query.entrySet()) {
            request.param(parameter.getKey(), parameter.getValue());
        }
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private List<String> nodeNames(JsonNode traversalNodes) {
        List<String> names = new ArrayList<>();
        traversalNodes.forEach(entry -> names.add(entry.get("node").get("name").asText()));
        return names;
    }

    private List<String> nodeKinds(JsonNode traversalNodes) {
        List<String> kinds = new ArrayList<>();
        traversalNodes.forEach(entry -> kinds.add(entry.get("node").get("kind").asText()));
        return kinds;
    }

    private List<String> affectedTestNames(JsonNode tests) {
        List<String> names = new ArrayList<>();
        tests.forEach(entry -> names.add(entry.get("test").get("name").asText()));
        return names;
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
