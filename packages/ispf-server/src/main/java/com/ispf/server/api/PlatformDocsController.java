package com.ispf.server.api;

import com.ispf.server.docs.PlatformDocsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/platform/docs")
public class PlatformDocsController {

    private final PlatformDocsService docsService;

    public PlatformDocsController(PlatformDocsService docsService) {
        this.docsService = docsService;
    }

    @GetMapping
    public List<Map<String, String>> catalog(@RequestParam(defaultValue = "en") String locale) {
        return docsService.listCatalog(locale);
    }

    @GetMapping("/{locale}/{slug}")
    public Map<String, Object> document(
            @PathVariable String locale,
            @PathVariable String slug
    ) {
        return docsService.readDocument(locale, slug);
    }
}
