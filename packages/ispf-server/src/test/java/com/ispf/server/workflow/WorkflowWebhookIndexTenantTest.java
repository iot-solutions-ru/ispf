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
import java.util.LinkedHashMap;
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

    private final Map<String, PlatformObject> nodes = new LinkedHashMap<>();
    private WorkflowWebhookIndex index;

    @BeforeEach
    void setUp() {
        ObjectTreeTenantContext.clear();
        index = new WorkflowWebhookIndex(new FakeAccess());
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

        assertThatThrownBy(() -> index.requireSlugAvailable(BETA, "orders"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("webhookSlug is already in use: orders")
                .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain("alpha"));
        index.requireSlugAvailable(ALPHA, "orders");
        index.requireSlugAvailable(BETA, "free-slug");
        index.requireSlugAvailable(BETA, "");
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

    private final class FakeAccess implements WorkflowObjectAccess {

        @Override
        public boolean isInitialized() {
            return true;
        }

        @Override
        public List<PlatformObject> all() {
            return new ArrayList<>(nodes.values());
        }

        @Override
        public Optional<PlatformObject> findByPath(String path) {
            return Optional.ofNullable(nodes.get(path));
        }

        @Override
        public PlatformObject require(String path) {
            PlatformObject node = nodes.get(path);
            if (node == null) {
                throw new ObjectNotFoundException(path);
            }
            return node;
        }

        @Override
        public List<PlatformObject> childrenOf(String path) {
            return List.of();
        }

        @Override
        public void setVariableValue(String path, String name, DataRecord value) {
        }

        @Override
        public void persistNodeTree(String path) {
        }

        @Override
        public void ensureWorkflowStructure(String path) {
        }
    }
}
