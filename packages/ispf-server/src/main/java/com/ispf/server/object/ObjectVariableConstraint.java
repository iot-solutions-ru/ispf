package com.ispf.server.object;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.PlatformObject;

/**
 * One check for a constrained variable. Create, update, and every write that goes through
 * {@link ObjectVariableService} use the same implementation, so a direct write cannot store
 * a value the object's own save path would reject or rewrite.
 *
 * <p>{@link #applies} must be disjoint across beans for a given object type and variable name.
 * A constraint returns the value to store. Valid input that needs no rewrite returns the same
 * record. Invalid input throws {@link IllegalArgumentException}, which the REST layer maps to
 * HTTP 400.
 */
public interface ObjectVariableConstraint {

    boolean applies(PlatformObject node, String variableName);

    DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value);
}
