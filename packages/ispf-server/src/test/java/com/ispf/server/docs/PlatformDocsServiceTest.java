package com.ispf.server.docs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlatformDocsServiceTest {

    @TempDir
    Path tempDocs;

    @Test
    void rejectsUnknownSlug() {
        PlatformDocsService service = new PlatformDocsService(null);
        ResponseStatusException missing = assertThrows(
                ResponseStatusException.class,
                () -> service.readDocument("en", "not-a-real-doc")
        );
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
        ResponseStatusException traversal = assertThrows(
                ResponseStatusException.class,
                () -> service.readDocument("en", "../secret")
        );
        assertEquals(HttpStatus.NOT_FOUND, traversal.getStatusCode());
    }

    @Test
    void readsAllowlistedDocFromConfiguredRoot() throws Exception {
        Path en = tempDocs.resolve("en");
        Files.createDirectories(en);
        Files.writeString(en.resolve("learn.md"), "# Temp learn\n\nBody.\n");
        PlatformDocsService service = new PlatformDocsService(tempDocs.toString());
        var doc = service.readDocument("en", "learn");
        assertEquals("learn", doc.get("slug"));
        assertEquals("Temp learn", doc.get("title"));
        assertTrue(((String) doc.get("markdown")).contains("Body."));
    }

    @Test
    void rejectsPathOutsideLocaleRoot() throws Exception {
        Path en = tempDocs.resolve("en");
        Files.createDirectories(en);
        Files.writeString(en.resolve("learn.md"), "# Learn\n");
        Files.writeString(tempDocs.resolve("secret.md"), "# Secret\n");
        PlatformDocsService service = new PlatformDocsService(tempDocs.toString());
        // Slug must be allowlisted; traversal-looking names stay unknown.
        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> service.readDocument("en", "../secret")
        );
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    void listsKnownDocsWhenRepoPresent() {
        PlatformDocsService service = new PlatformDocsService(null);
        var catalog = service.listCatalog("en");
        assertTrue(catalog.stream().noneMatch(row -> row.get("slug") == null));
        assertFalse(catalog.stream().anyMatch(row -> "../".equals(row.get("slug"))));
    }
}
