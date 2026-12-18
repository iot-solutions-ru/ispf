package com.ispf.server.api;

import com.ispf.server.report.ScheduledReportJobs;
import com.ispf.server.report.ReportArchive;
import com.ispf.server.report.ReportExportFormat;
import com.ispf.server.report.ReportExportService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reports/by-path/archive")
public class ReportArchiveController {
    private final ReportArchive archive;
    private final ReportExportService exports;

    private final ScheduledReportJobs scheduled;

    public ReportArchiveController(ReportArchive archive, ReportExportService exports,
                                   ScheduledReportJobs scheduled) {
        this.scheduled = scheduled;
        this.archive = archive;
        this.exports = exports;
    }

    @PostMapping
    public ReportArchive.Entry create(@RequestParam String path,
                                      @RequestBody(required = false) ReportController.RunRequest request,
                                      Authentication user) {
        return archive.create(path, request == null || request.parameters() == null ? Map.of() : request.parameters(), user);
    }

    @GetMapping
    public List<ReportArchive.Entry> list(@RequestParam String path, Authentication user) {
        return archive.list(path, user);
    }

    @GetMapping("/{id}")
    public Map<String, Object> read(@RequestParam String path, @PathVariable UUID id, Authentication user) {
        return archive.read(path, id, user);
    }

    @PostMapping("/{id}/render")
    public Map<String, Boolean> retryExport(@RequestParam String path, @PathVariable UUID id, Authentication user) {
        archive.retryExport(path, id, user, exports);
        return Map.of("ready", true);
    }

    @PostMapping("/{id}/notify")
    public Map<String, Boolean> notifyOwner(@RequestParam String path, @PathVariable UUID id, Authentication user) {
        scheduled.send(path, id, user);
        return Map.of("notified", true);
    }

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@RequestParam String path, @PathVariable UUID id,
                                          @RequestParam String format, Authentication user) {
        var file = archive.export(path, id, user, ReportExportFormat.parse(format), exports);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()));
        if (file.templateFallback()) response.header("X-ISPF-Template-Fallback", "true");
        return response.body(file.content());
    }
}
