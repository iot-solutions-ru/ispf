package com.ispf.server.workflow;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTreeTenantContext;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.spi.WorkflowObjectAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowWebhookIndexTenantTest {

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    private static final String ALPHA = "root.tenant.alpha.platform.workflows.hook";
    private static final String BETA = "root.tenant.beta.platform.workflows.hook";
    private static final String GLOBAL = "root.platform.workflows.hook";

    private final FakeWorkflowObjectAccess access = new FakeWorkflowObjectAccess();
    private final Map<String, PlatformObject> nodes = access.nodes;
    private final FakeClusterLeases leases = new FakeClusterLeases();
    private WorkflowWebhookIndex index;

    @BeforeEach
    void setUp() {
        ObjectTreeTenantContext.clear();
        index = new WorkflowWebhookIndex(access, leases.replica("node-a"));
    }

    @AfterEach
    void tearDown() {
        ObjectTreeTenantContext.clear();
    }

    @Test
    void sameSlugInTwoTenantsNeverResolvesToTheOtherTenantsWorkflow() {
        workflow(ALPHA, "orders", "ACTIVE");
        workflow(BETA, "orders", "ACTIVE");
        index.rebuild();

        ObjectTreeTenantContext.runWithTenant("alpha", () ->
                assertThat(index.resolve("orders")).contains(ALPHA));
        ObjectTreeTenantContext.runWithTenant("beta", () ->
                assertThat(index.resolve("orders")).contains(BETA));
    }

    @Test
    void ambiguousSlugOnTheUnscopedPublicEndpointResolvesToNothingInsteadOfLastWins() {
        workflow(ALPHA, "orders", "ACTIVE");
        workflow(BETA, "orders", "ACTIVE");
        index.rebuild();

        assertThat(index.resolve("orders")).isEmpty();

        nodes.remove(BETA);
        index.rebuild();
        assertThat(index.resolve("orders")).contains(ALPHA);
    }

    @Test
    void incrementalIndexingDoesNotOverwriteAnotherWorkflowsSlug() {
        workflow(ALPHA, "orders", "ACTIVE");
        index.indexPath(ALPHA);
        workflow(BETA, "orders", "ACTIVE");
        index.indexPath(BETA);

        assertThat(index.resolve("orders")).isEmpty();
        ObjectTreeTenantContext.runWithTenant("alpha", () ->
                assertThat(index.resolve("orders")).contains(ALPHA));
    }

    @Test
    void activationIsRejectedWhenAnotherWorkflowOwnsTheSlugWithoutNamingIt() {
        workflow(ALPHA, "orders", "ACTIVE");
        index.rebuild();

        assertThatThrownBy(() -> index.claimSlug(BETA, "orders", () -> { }))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("webhookSlug is already in use: orders")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("alpha"));
        index.claimSlug(ALPHA, "orders", () -> { });
        index.claimSlug(BETA, "free-slug", () -> { });
        index.claimSlug(BETA, "", () -> { });
    }

    @Test
    void draftWorkflowsAreNotIndexedAndGlobalWorkflowsAreHiddenFromTenants() {
        workflow(GLOBAL, "billing", "ACTIVE");
        workflow(ALPHA, "drafty", "DRAFT");
        index.rebuild();

        assertThat(index.resolve("drafty")).isEmpty();
        assertThat(index.resolve("billing")).contains(GLOBAL);
        ObjectTreeTenantContext.runWithTenant("alpha", () ->
                assertThat(index.resolve("billing")).isEmpty());
    }

    @Test
    void rebuildSwapsInTheNewIndexSoReadersDuringARebuildNeverSeeAnEmptyIndex() throws Exception {
        workflow(ALPHA, "orders", "ACTIVE");
        index.rebuild();
        int callsBefore = access.allCalls.get();
        access.allDelayMs = 150;

        Thread rebuilder = new Thread(index::rebuild);
        rebuilder.start();
        Thread.sleep(30);
        for (int i = 0; i < 20; i++) {
            assertThat(index.resolve("orders")).contains(ALPHA);
        }
        rebuilder.join();

        assertThat(access.allCalls.get() - callsBefore).isEqualTo(1);
    }

    @Test
    void concurrentActivationsOfOneSlugCannotBothPass() throws Exception {
        for (int round = 0; round < 25; round++) {
            nodes.clear();
            index.rebuild();
            workflow(ALPHA, "race" + round, "DRAFT");
            workflow(BETA, "race" + round, "DRAFT");
            String slug = "race" + round;
            java.util.concurrent.CyclicBarrier barrier = new java.util.concurrent.CyclicBarrier(2);
            java.util.concurrent.atomic.AtomicInteger accepted = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger rejected = new java.util.concurrent.atomic.AtomicInteger();
            List<Thread> threads = new ArrayList<>();
            for (String path : List.of(ALPHA, BETA)) {
                Thread thread = new Thread(() -> {
                    try {
                        barrier.await();
                        index.claimSlug(path, slug, () -> {
                            nodes.get(path).setVariableValue("status", DataRecord.single(STRING_VALUE, Map.of("value", "ACTIVE")));
                            index.indexPath(path);
                        });
                        accepted.incrementAndGet();
                    } catch (IllegalArgumentException ex) {
                        rejected.incrementAndGet();
                    } catch (Exception ex) {
                        throw new IllegalStateException(ex);
                    }
                });
                threads.add(thread);
                thread.start();
            }
            for (Thread thread : threads) {
                thread.join();
            }
            assertThat(accepted.get()).as("round %d accepted", round).isEqualTo(1);
            assertThat(rejected.get()).as("round %d rejected", round).isEqualTo(1);
            assertThat(index.resolve(slug)).isPresent();
        }
    }

    @Test
    void twoReplicasThatDoNotYetSeeEachOthersActivationCannotBothClaimOneSlug() {
        FakeWorkflowObjectAccess replicaBTree = new FakeWorkflowObjectAccess();
        WorkflowWebhookIndex replicaB = new WorkflowWebhookIndex(replicaBTree, leases.replica("node-b"));
        workflow(ALPHA, "orders", "DRAFT");
        replicaBTree.nodes.put(BETA, draft(BETA, "orders"));

        index.claimSlug(ALPHA, "orders", () -> activate(nodes, ALPHA));

        assertThatThrownBy(() -> replicaB.claimSlug(BETA, "orders", () -> activate(replicaBTree.nodes, BETA)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("webhookSlug is already in use: orders");
        assertThat(replicaBTree.nodes.get(BETA).getVariable("status").orElseThrow().value().orElseThrow()
                .firstRow().get("value")).isEqualTo("DRAFT");

        index.claimSlug(ALPHA, "orders", () -> { });
        replicaB.claimSlug(BETA, "other", () -> { });
    }

    @Test
    void slugLeaseLapsesAfterItsTtlSoTheLocalCheckTakesOverOnceTheActivationHasReplicated() {
        FakeWorkflowObjectAccess replicaBTree = new FakeWorkflowObjectAccess();
        WorkflowWebhookIndex replicaB = new WorkflowWebhookIndex(replicaBTree, leases.replica("node-b"));
        workflow(ALPHA, "orders", "DRAFT");
        index.claimSlug(ALPHA, "orders", () -> activate(nodes, ALPHA));

        leases.nowMs.addAndGet(WorkflowWebhookIndex.SLUG_CLAIM_TTL.toMillis() + 1);
        replicaBTree.nodes.put(ALPHA, nodes.get(ALPHA));
        replicaBTree.nodes.put(BETA, draft(BETA, "orders"));

        assertThatThrownBy(() -> replicaB.claimSlug(BETA, "orders", () -> activate(replicaBTree.nodes, BETA)))
                .isInstanceOf(IllegalArgumentException.class);

        replicaBTree.nodes.get(ALPHA).setVariableValue("status", text("DRAFT"));
        replicaB.claimSlug(BETA, "orders", () -> activate(replicaBTree.nodes, BETA));
    }

    @Test
    void aFailedActivationReleasesTheSlugLease() {
        workflow(ALPHA, "orders", "DRAFT");
        String lockName = WorkflowWebhookIndex.slugClaimLockName("orders");

        assertThatThrownBy(() -> index.claimSlug(ALPHA, "orders", () -> {
            throw new IllegalStateException("write failed");
        })).hasMessage("write failed");

        assertThat(leases.isLeased(lockName)).isFalse();
    }

    @Test
    void anUnreadableLeaseTableRejectsTheActivation() {
        workflow(ALPHA, "orders", "DRAFT");
        leases.failing = true;
        boolean[] ran = {false};

        assertThatThrownBy(() -> index.claimSlug(ALPHA, "orders", () -> ran[0] = true))
                .isInstanceOf(WorkflowWebhookIndexUnavailableException.class)
                .hasMessage("Workflow webhook slug lease unavailable; retry later");
        assertThat(ran[0]).isFalse();
    }

    @Test
    void aFailedTreeScanKeepsTheIndexAndRejectsGuardedWritesInsteadOfSeeingNoOwners() {
        workflow(ALPHA, "orders", "ACTIVE");
        workflow(BETA, "orders", "DRAFT");
        index.rebuild();
        access.scanFails = true;

        index.rebuild();
        assertThat(index.resolve("orders")).contains(ALPHA);

        boolean[] wrote = {false};
        assertThatThrownBy(() -> index.claimSlug(BETA, "orders", () -> wrote[0] = true))
                .isInstanceOf(WorkflowWebhookIndexUnavailableException.class)
                .hasMessage("Workflow webhook index unavailable; retry later")
                .hasCauseInstanceOf(IllegalStateException.class);
        assertThat(wrote[0]).isFalse();
        assertThat(index.resolve("orders")).contains(ALPHA);
        assertThat(leases.isLeased(WorkflowWebhookIndex.slugClaimLockName("orders"))).isFalse();

        access.scanFails = false;
        assertThatThrownBy(() -> index.claimSlug(BETA, "orders", () -> wrote[0] = true))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aDeactivationStillRunsWhenTheTreeScanFails() {
        workflow(ALPHA, "orders", "ACTIVE");
        index.rebuild();
        access.scanFails = true;

        index.guardedWrite(ALPHA, () -> "", () -> nodes.get(ALPHA).setVariableValue("status", text("DRAFT")));

        assertThat(nodes.get(ALPHA).getVariable("status").orElseThrow().value().orElseThrow()
                .firstRow().get("value")).isEqualTo("DRAFT");
        assertThat(index.resolve("orders")).isEmpty();
    }

    private static void activate(Map<String, PlatformObject> tree, String path) {
        tree.get(path).setVariableValue("status", text("ACTIVE"));
    }

    private PlatformObject draft(String path, String slug) {
        PlatformObject node = new PlatformObject(path, path, ObjectType.WORKFLOW, path, "", null);
        node.addVariable(variable("webhookSlug", slug));
        node.addVariable(variable("status", "DRAFT"));
        return node;
    }

    private static DataRecord text(String value) {
        return DataRecord.single(STRING_VALUE, Map.of("value", value));
    }

    private void workflow(String path, String slug, String status) {
        PlatformObject node = new PlatformObject(path, path, ObjectType.WORKFLOW, path, "", null);
        node.addVariable(variable("webhookSlug", slug));
        node.addVariable(variable("status", status));
        nodes.put(path, node);
    }

    private static com.ispf.core.object.Variable variable(String name, String value) {
        return new com.ispf.core.object.Variable(
                name,
                STRING_VALUE,
                true,
                true,
                DataRecord.single(STRING_VALUE, Map.of("value", value))
        );
    }
}
