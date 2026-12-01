package com.ispf.server.workflow;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.platform.PlatformLeaderLockService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Two replicas with their own trees (activation not yet replicated) share one {@code platform_leader_locks} table. */
class WorkflowWebhookSlugClusterLeaseTest {

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();
    private static final String ALPHA = "root.tenant.alpha.platform.workflows.hook";
    private static final String BETA = "root.tenant.beta.platform.workflows.hook";

    private JdbcTemplate jdbcTemplate;
    private final FakeWorkflowObjectAccess treeA = new FakeWorkflowObjectAccess();
    private final FakeWorkflowObjectAccess treeB = new FakeWorkflowObjectAccess();
    private WorkflowWebhookIndex replicaA;
    private WorkflowWebhookIndex replicaB;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:slug-lease-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1"
        );
        jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("""
                CREATE TABLE platform_leader_locks (
                    lock_name   VARCHAR(128) PRIMARY KEY,
                    holder_id   VARCHAR(64)  NOT NULL,
                    expires_at  TIMESTAMP    NOT NULL
                )
                """);
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        replicaA = new WorkflowWebhookIndex(treeA, new PlatformLeaderLockService(jdbcTemplate, transactionManager));
        replicaB = new WorkflowWebhookIndex(treeB, new PlatformLeaderLockService(jdbcTemplate, transactionManager));
        treeA.nodes.put(ALPHA, workflow(ALPHA));
        treeB.nodes.put(BETA, workflow(BETA));
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.execute("SHUTDOWN");
    }

    @Test
    void secondReplicaCannotClaimASlugTheFirstJustActivated() {
        replicaA.claimSlug(ALPHA, "orders", () -> activate(treeA, ALPHA));

        assertThatThrownBy(() -> replicaB.claimSlug(BETA, "orders", () -> activate(treeB, BETA)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("webhookSlug is already in use: orders");
        assertThat(status(treeB, BETA)).isEqualTo("DRAFT");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform_leader_locks WHERE lock_name = ?",
                Integer.class,
                WorkflowWebhookIndex.slugClaimLockName("orders")
        )).isEqualTo(1);

        replicaB.claimSlug(BETA, "invoices", () -> { });
    }

    @Test
    void aFailedActivationFreesTheSlugForTheOtherReplica() {
        assertThatThrownBy(() -> replicaA.claimSlug(ALPHA, "orders", () -> {
            throw new IllegalStateException("write failed");
        })).hasMessage("write failed");

        replicaB.claimSlug(BETA, "orders", () -> activate(treeB, BETA));
        assertThat(status(treeB, BETA)).isEqualTo("ACTIVE");
    }

    @Test
    void reapplyingTheSameActiveWorkflowOnAnotherReplicaIsNotBlockedByTheFirstReplicasLease() {
        replicaA.claimSlug(ALPHA, "orders", () -> activate(treeA, ALPHA));
        treeB.nodes.put(ALPHA, treeA.nodes.get(ALPHA));

        replicaB.claimSlug(ALPHA, "orders", () -> activate(treeB, ALPHA));
        replicaB.guardedWrite(ALPHA, () -> "orders", () -> { });

        assertThatThrownBy(() -> replicaB.claimSlug(BETA, "orders", () -> activate(treeB, BETA)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("webhookSlug is already in use: orders");
        assertThat(status(treeB, BETA)).isEqualTo("DRAFT");
    }

    private static void activate(FakeWorkflowObjectAccess tree, String path) {
        tree.nodes.get(path).setVariableValue("status", text("ACTIVE"));
    }

    private static Object status(FakeWorkflowObjectAccess tree, String path) {
        return tree.nodes.get(path).getVariable("status").orElseThrow().value().orElseThrow().firstRow().get("value");
    }

    private static PlatformObject workflow(String path) {
        PlatformObject node = new PlatformObject(path, path, ObjectType.WORKFLOW, path, "", null);
        node.addVariable(new Variable("webhookSlug", STRING_VALUE, true, true, text("orders")));
        node.addVariable(new Variable("status", STRING_VALUE, true, true, text("DRAFT")));
        return node;
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING_VALUE, Map.of("value", value));
    }
}
