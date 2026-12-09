package com.ispf.server.binding;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectVariableConstraint;
import org.springframework.stereotype.Component;

/**
 * SQL-binding variable writes use the same checks as binding create and update.
 */
@Component
public class SqlBindingVariableConstraint implements ObjectVariableConstraint {

    private final SqlBindingObjectService sqlBindingObjectService;

    public SqlBindingVariableConstraint(SqlBindingObjectService sqlBindingObjectService) {
        this.sqlBindingObjectService = sqlBindingObjectService;
    }

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() == ObjectType.BINDING
                && SqlBindingObjectService.isExternalBindingField(variableName);
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        return sqlBindingObjectService.validateExternalBindingField(node, variableName, value);
    }
}
