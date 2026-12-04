package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.PlatformObject;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * All {@link ObjectVariableConstraint} beans. {@link ObjectVariableService} runs this on
 * persisted writes and on in-memory runtime writes, so REST, agent tools, scripts, and
 * bundle upserts that call those methods share one gate.
 */
@Component
public class ObjectVariableConstraintRegistry {

    private final List<ObjectVariableConstraint> constraints;

    public ObjectVariableConstraintRegistry(List<ObjectVariableConstraint> constraints) {
        this.constraints = constraints == null ? List.of() : List.copyOf(constraints);
    }

    public List<ObjectVariableConstraint> constraints() {
        return constraints;
    }

    public DataRecord normalize(PlatformObject node, String name, DataRecord value) {
        if (node == null || name == null || value == null || constraints.isEmpty()) {
            return value;
        }
        DataRecord current = value;
        for (ObjectVariableConstraint constraint : constraints) {
            if (!constraint.applies(node, name)) {
                continue;
            }
            DataRecord next = constraint.validateAndNormalize(node, name, current);
            if (next != null) {
                current = next;
            }
        }
        return current;
    }
}
