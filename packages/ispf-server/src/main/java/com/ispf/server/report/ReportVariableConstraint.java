package com.ispf.server.report;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.object.ObjectVariableConstraint;
import org.springframework.stereotype.Component;

/**
 * Report variable writes use the same checks as report definition save.
 */
@Component
public class ReportVariableConstraint implements ObjectVariableConstraint {

    private final ReportService reportService;

    public ReportVariableConstraint(ReportService reportService) {
        this.reportService = reportService;
    }

    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() == ObjectType.REPORT
                && ReportService.isExternalReportField(variableName);
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        reportService.validateExternalReportField(node, variableName, value);
        return value;
    }
}
