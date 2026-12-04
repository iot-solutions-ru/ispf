package com.ispf.server.schedule;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectVariableConstraint;
import org.springframework.stereotype.Component;

/**
 * Schedule variable writes use the same parsers as schedule create and update.
 */
@Component
public class ScheduleVariableConstraint implements ObjectVariableConstraint {

    private final ScheduleObjectService scheduleObjectService;

    public ScheduleVariableConstraint(ScheduleObjectService scheduleObjectService) {
        this.scheduleObjectService = scheduleObjectService;
    }

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() == ObjectType.SCHEDULE
                && ScheduleObjectService.isExternalScheduleField(variableName);
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        return scheduleObjectService.validateAndNormalizeExternalScheduleField(node, variableName, value);
    }
}
