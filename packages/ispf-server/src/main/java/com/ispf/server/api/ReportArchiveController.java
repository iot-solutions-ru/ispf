package com.ispf.server.api;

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

    public ReportArchiveController(ReportArchive archive, ReportExportService exports) {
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

    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@RequestParam String path, @PathVariable UUID id,
                                          @RequestParam String format, Authentication user) {
        var result = archive.read(path, id, user);
        var file = exports.exportArchived((String) result.get("path"), ReportExportFormat.parse(format), result);
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.filename()).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()));
        if (file.templateFallback()) response.header("X-ISPF-Template-Fallback", "true");
        return response.body(file.content());
    }
}
