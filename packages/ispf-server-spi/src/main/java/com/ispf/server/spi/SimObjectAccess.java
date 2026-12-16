package com.ispf.server.spi;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Object-tree / history / event access used by ISPF Sim twin bindings.
 * Implemented beside {@code ObjectManager}; sim integration code should prefer this SPI
 * (same seam as {@link WorkflowObjectAccess} for BPMN).
 */
public interface SimObjectAccess {

    boolean isInitialized();

    Optional<PlatformObject> findByPath(String path);

    PlatformObject require(String path);

    List<PlatformObject> childrenOf(String path);

    List<PlatformObject> findByPathPrefix(String prefix);

    /** Candidates for Object Query path patterns (type-indexed when possible). */
    List<PlatformObject> findCandidates(String pathPrefix, Set<ObjectType> types);

    default List<PlatformObject> findByType(ObjectType type) {
        return findCandidates("", EnumSet.of(type));
    }

    /**
     * Read a variable's first-row field (default {@code value}) when the caller may read it.
     * Returns empty when missing or unreadable (never cross-tenant).
     */
    Optional<Object> readVariableField(String objectPath, String variableName, String fieldName);

    /** ACL-gated write of a variable value. */
    void setAuthorizedVariableValue(String objectPath, String variableName, DataRecord value);

    /**
     * System write (job progress / run mirrors) — same seam as {@link WorkflowObjectAccess#setSystemVariableValue}.
     * Prefer {@link #setAuthorizedVariableValue} for user-driven twin write-back.
     */
    default void setSystemVariableValue(String objectPath, String variableName, DataRecord value) {
        setAuthorizedVariableValue(objectPath, variableName, value);
    }

    /** Create a child node (used by sim-model authoring). */
    default PlatformObject create(
            String parentPath,
            String name,
            ObjectType type,
            String displayName,
            String description,
            String templateId
    ) {
        throw new UnsupportedOperationException("create not supported");
    }

    /** Resolve {@code parent.name} without creating. */
    default String resolveChildPath(String parentPath, String name) {
        String parent = parentPath == null ? "" : parentPath.trim();
        if (parent.isEmpty() || "root".equals(parent)) {
            return name;
        }
        return parent.endsWith(".") ? parent + name : parent + "." + name;
    }

    void requireAuthorizedVariableRead(String objectPath, String variableName);

    void requireAuthorizedVariableWrite(String objectPath, String variableName);

    /** Fire an automation event on an object (journal + subscribers). */
    void fireAutomation(String objectPath, String eventName, DataRecord payload);

    /**
     * History query points for a variable field. Empty when history is disabled or unreadable.
     */
    List<Map<String, Object>> queryHistory(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            int limit
    );

    /**
     * History aggregate (sum/avg/min/max/count over buckets or whole window).
     * {@code fn} is one of sum|avg|min|max|count; returns empty when unavailable.
     */
    Optional<Double> aggregateHistory(
            String objectPath,
            String variableName,
            String fieldName,
            Instant from,
            Instant to,
            String fn
    );
}
