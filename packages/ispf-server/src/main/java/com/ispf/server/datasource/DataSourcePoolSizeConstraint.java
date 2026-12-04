package com.ispf.server.datasource;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectVariableConstraint;
import org.springframework.stereotype.Component;

/**
 * {@code poolSize} on a data source uses the same bounds as data-source create and update.
 * The registry runs this on every persisted and runtime write, not only the REST controller.
 */
@Component
public class DataSourcePoolSizeConstraint implements ObjectVariableConstraint {

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() == ObjectType.DATA_SOURCE
                && "poolSize".equals(variableName);
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        DataSourceObjectService.validateExternalPoolSize(node, variableName, value);
        return value;
    }
}
