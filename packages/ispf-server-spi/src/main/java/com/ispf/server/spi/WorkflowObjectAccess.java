package com.ispf.server.spi;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;

import java.util.List;
import java.util.Optional;

/**
 * Object-tree reads and workflow-variable writes used by the workflow package.
 * Implemented beside {@code ObjectManager}; the workflow package must not import it.
 */
public interface WorkflowObjectAccess {

    boolean isInitialized();

    List<PlatformObject> all();

    /** Nodes of one type; implementations backed by a type index avoid a full tree walk. */
    default List<PlatformObject> findByType(ObjectType type) {
        return all().stream().filter(node -> node.type() == type).toList();
    }

    Optional<PlatformObject> findByPath(String path);

    PlatformObject require(String path);

    List<PlatformObject> childrenOf(String path);

    void setVariableValue(String path, String name, DataRecord value);

    default void setSystemVariableValue(String path, String name, DataRecord value) {
        setVariableValue(path, name, value);
    }

    default void setAuthorizedVariableValue(String path, String name, DataRecord value) {
        setVariableValue(path, name, value);
    }

    default void requireAuthorizedVariableRead(String path, String name) {
        // Default no-op for unit test stubs; server implementation enforces VariableAclRequestContext.
    }

    default void requireMemberInvokeEvent(String objectPath, String eventName) {
        // Default no-op for unit test stubs; server implementation enforces ObjectAccessService.
    }

    default void requireMemberInvokeWorkflow(String workflowPath) {
        // Default no-op for unit test stubs; server implementation enforces ObjectAccessService.
    }

    void persistNodeTree(String path);

    void ensureWorkflowStructure(String path);
}
