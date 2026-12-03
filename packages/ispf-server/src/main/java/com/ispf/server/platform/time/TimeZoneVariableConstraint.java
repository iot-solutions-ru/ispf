package com.ispf.server.platform.time;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectVariableConstraint;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * {@code timeZone} on every object except a schedule. A schedule zone is checked by
 * {@code ScheduleVariableConstraint} with the schedule create/update message and blank-to-UTC
 * rule. Here a blank value stays blank so resolution can inherit the parent zone. Any other
 * value must be an IANA id; the stored text is the canonical id from {@link PlatformTimeZones#normalize}.
 */
@Component
public class TimeZoneVariableConstraint implements ObjectVariableConstraint {

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() != ObjectType.SCHEDULE
                && "timeZone".equals(variableName);
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        if (value == null || value.rowCount() == 0) {
            return value;
        }
        Object raw = value.firstRow().get("value");
        if (raw == null) {
            return value;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return value;
        }
        String canonical = PlatformTimeZones.normalize(text);
        if (raw instanceof String existing && existing.equals(canonical)) {
            return value;
        }
        return DataRecord.single(value.schema(), Map.of("value", canonical));
    }
}
