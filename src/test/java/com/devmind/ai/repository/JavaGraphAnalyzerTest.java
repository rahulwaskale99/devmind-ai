package com.devmind.ai.repository;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class JavaGraphAnalyzerTest {
    @Test
    void buildsEvidenceBackedGraphFromRealSpringFixture() throws IOException {
        GraphAnalysis graph = new JavaGraphAnalyzer().analyze(RepositoryTestFixtures.storedPaymentService());

        GraphNodeDraft check = node(graph.nodes(), "check", "METHOD");
        GraphNodeDraft isWithinLimit = node(graph.nodes(), "isWithinLimit", "METHOD");
        GraphNodeDraft process = node(graph.nodes(), "process", "METHOD");
        GraphNodeDraft insertPayment = node(graph.nodes(), "insertPayment", "METHOD");
        GraphNodeDraft payment = node(graph.nodes(), "Payment", "CLASS");
        GraphNodeDraft paymentTable = node(graph.nodes(), "payments", "DATABASE_TABLE");
        GraphNodeDraft endpoint = node(graph.nodes(), "POST /api/payments", "API_ENDPOINT");
        GraphNodeDraft test = node(graph.nodes(), "storesAmountWithinDailyLimit", "METHOD");
        GraphNodeDraft controller = node(graph.nodes(), "PaymentController", "CLASS");
        GraphNodeDraft service = node(graph.nodes(), "PaymentService", "CLASS");

        assertThat(edge(graph.edges(), "CALLS", check.id(), isWithinLimit.id()).evidence())
                .contains("isWithinLimit");
        assertThat(edge(graph.edges(), "CALLS", process.id(), check.id())).isNotNull();
        assertThat(edge(graph.edges(), "CALLS", process.id(), insertPayment.id())).isNotNull();
        assertThat(edge(graph.edges(), "CALLS", test.id(), process.id())).isNotNull();
        assertThat(edge(graph.edges(), "HANDLED_BY", endpoint.id(), null)).isNotNull();
        assertThat(edge(graph.edges(), "MAPS_TO_TABLE", payment.id(), paymentTable.id())).isNotNull();
        assertThat(edge(graph.edges(), "ACCESSES_ENTITY", insertPayment.id(), payment.id())).isNotNull();

        assertThat(test.test()).isTrue();
        assertThat(endpoint.httpMethod()).isEqualTo("POST");
        assertThat(endpoint.route()).isEqualTo("/api/payments");
        assertThat(paymentTable.tableName()).isEqualTo("payments");
        assertThat(payment.packageName()).isEqualTo("com.acme.payment");
        assertThat(controller.annotations()).contains("RestController").contains("RequestMapping");
        assertThat(service.annotations()).contains("Service");
        assertThat(endpoint.annotations()).isEqualTo("PostMapping");
        assertThat(process.annotations()).isNull();
        assertThat(graph.nodes())
                .filteredOn(node -> "METHOD".equals(node.kind()) && "rejectsAmountsAboveDailyLimit".equals(node.name()))
                .allMatch(GraphNodeDraft::test);
        assertThat(graph.edges()).allSatisfy(edge -> {
            assertThat(edge.targetNodeId()).isNotNull();
            assertThat(edge.lineNumber()).isPositive();
            assertThat(edge.evidence()).isNotBlank();
        });
        assertThat(graph.nodes()).anyMatch(node -> "FILE".equals(node.kind())
                && node.filePath().endsWith("PaymentServiceTest.java") && node.test());
    }

    private GraphNodeDraft node(List<GraphNodeDraft> nodes, String name, String kind) {
        return nodes.stream()
                .filter(node -> kind.equals(node.kind()) && name.equals(node.name()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing " + kind + " " + name));
    }

    private GraphEdgeDraft edge(List<GraphEdgeDraft> edges, String kind, UUID source, UUID target) {
        return edges.stream()
                .filter(edge -> kind.equals(edge.kind()) && source.equals(edge.sourceNodeId())
                        && (target == null || target.equals(edge.targetNodeId())))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing edge " + kind));
    }
}
