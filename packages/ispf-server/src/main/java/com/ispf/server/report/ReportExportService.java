package com.ispf.server.report;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import java.util.Locale;
@Service
public class ReportExportService {

    private final ReportService reportService;
    private final ReportTemplateStore templateStore;
    private final LibreOfficeDocumentConverter libreOfficeDocumentConverter;
    private final ReportTemplateRouter templateRouter;

    public ReportExportService(
            ReportService reportService,
            ReportTemplateStore templateStore,
            LibreOfficeDocumentConverter libreOfficeDocumentConverter,
            ReportTemplateRouter templateRouter
    ) {
        this.reportService = reportService;
        this.templateStore = templateStore;
        this.libreOfficeDocumentConverter = libreOfficeDocumentConverter;
        this.templateRouter = templateRouter;
    }

    @Transactional(readOnly = true)
    public ExportedFile export(String path, ReportExportFormat format, Map<String, Object> parameters) {
        return switch (format) {
            case CSV -> csv(path, parameters);
            case HTML -> exportHtml(path, parameters);
            case XLSX -> exportWithTemplate(path, parameters, ReportExportFormat.XLSX);
            case XLS -> exportWithTemplate(path, parameters, ReportExportFormat.XLS);
            case PDF -> exportWithTemplate(path, parameters, ReportExportFormat.PDF);
            case DOCX -> throw docxTemplateUnsupported();
        };
    }

    private ExportedFile csv(String path, Map<String, Object> parameters) {
        byte[] content = reportService.exportCsv(path, parameters);
        return new ExportedFile(
                content,
                ReportService.reportIdFromPath(path) + ".csv",
                ReportExportFormat.CSV.contentType()
        );
    }

    private ExportedFile exportHtml(String path, Map<String, Object> parameters) {
        return file(path, ReportExportFormat.HTML, reportService.exportHtmlTable(path, parameters), false);
    }

    private ExportedFile exportWithTemplate(String path, Map<String, Object> parameters, ReportExportFormat target) {
        Optional<ReportTemplateStore.StoredTemplate> stored = templateStore.find(path);
        // Keep one result even if the renderer fails. A second query could observe different rows.
        Map<String, Object> result = reportService.run(path, parameters);
        return render(path, target, result, stored);
    }

    public ExportedFile exportArchived(String path, ReportExportFormat target, Map<String, Object> result) {
        return switch (target) {
            case CSV -> file(path, target, ReportTableExport.toCsv(result), false);
            case HTML -> file(path, target, ReportTableExport.toHtmlTable(result), false);
            case XLS, XLSX, PDF -> render(path, target, result, templateStore.find(path));
            case DOCX -> throw docxTemplateUnsupported();
        };
    }

    private ExportedFile render(String path, ReportExportFormat target, Map<String, Object> result,
                                Optional<ReportTemplateStore.StoredTemplate> stored) {
        if (stored.isPresent()) {
            ReportTemplateStore.StoredTemplate template = stored.get();
            String format = template.format().toLowerCase(Locale.ROOT);
            if ("xls".equals(format) || "xlsx".equals(format)) {
                ReportService.ReportView report = reportService.getReport(path);
                try {
                    return fromTemplate(report, template, result, target, format);
                } catch (IllegalArgumentException ex) {
                    if (template.strict() || LibreOfficeSupport.isLibreOfficeRequiredError(ex.getMessage())) throw ex;
                    // Preserve the established plain-table fallback and report it to the caller.
                }
            }
        }
        if (stored.isPresent() && stored.get().strict()) {
            throw new IllegalArgumentException("Strict report requires an XLS or XLSX template");
        }
        byte[] content = switch (target) {
            case XLS -> ReportTableExport.toXlsTable(result);
            case XLSX -> ReportTableExport.toXlsxTable(result);
            case PDF -> libreOfficeDocumentConverter.convertSpreadsheetToPdf(ReportTableExport.toXlsxTable(result), "xlsx");
            default -> throw new IllegalArgumentException("Expected a spreadsheet or PDF");
        };
        return file(path, target, content, stored.isPresent());
    }

    private ExportedFile fromTemplate(
            ReportService.ReportView report, ReportTemplateStore.StoredTemplate template, Map<String, Object> result,
            ReportExportFormat target, String format
    ) {
        ReportExportFormat nativeFormat = "xls".equals(format) ? ReportExportFormat.XLS : ReportExportFormat.XLSX;
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.get("rows");
        byte[] bytes = templateRouter.fillSpreadsheet(report, template, rows, nativeFormat).content();
        if (bytes.length == 0) throw new IllegalArgumentException("Empty template result");
        // POI produces binary workbooks. A text search misses numeric cells and compressed XML.
        if (target == ReportExportFormat.PDF) {
            if (nativeFormat == ReportExportFormat.XLS) {
                bytes = libreOfficeDocumentConverter.convertSpreadsheet(bytes, format, "xlsx");
            }
            bytes = libreOfficeDocumentConverter.convertSpreadsheetToPdf(bytes, "xlsx");
        } else if (target != nativeFormat) {
            bytes = libreOfficeDocumentConverter.convertSpreadsheet(bytes, format, target.fileExtension());
        }
        return file(report.path(), target, bytes, false);
    }

    private static ExportedFile file(String path, ReportExportFormat format, byte[] bytes, boolean fallback) {
        return new ExportedFile(bytes, ReportService.reportIdFromPath(path) + "." + format.fileExtension(),
                format.contentType(), fallback);
    }

    private IllegalArgumentException docxTemplateUnsupported() {
        return new IllegalArgumentException(
                "DOCX templated export is not available. Use XLSX Band1 spreadsheet templates instead."
        );
    }

    public record ExportedFile(byte[] content, String filename, String contentType, boolean templateFallback) {
        public ExportedFile(byte[] content, String filename, String contentType) {
            this(content, filename, contentType, false);
        }
    }
}
