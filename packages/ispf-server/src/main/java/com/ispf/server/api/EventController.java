package com.ispf.server.api;

import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.ObjectEvent;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.api.dto.DataRecordPayloadRequest;
import com.ispf.server.event.EventService;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.tenant.TenantPaths;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import java.time.Instant;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@RestController
@RequestMapping("/api/v1/events")
public class EventController {

    private final EventService eventService;
    private final ObjectAccessService objectAccessService;
    private final ObjectManager objectManager;
    private final TenantScopeService tenantScopeService;
    private final TenantVirtualRootService tenantVirtualRootService;

    public EventController(
            EventService eventService,
            ObjectAccessService objectAccessService,
            ObjectManager objectManager,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.eventService = eventService;
        this.objectAccessService = objectAccessService;
        this.objectManager = objectManager;
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    @GetMapping
    public List<ObjectEvent> list(
            @RequestParam(required = false) String objectPath,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String filterPath,
            @RequestParam(required = false) String expr,
            @RequestParam(required = false) Instant before,
            @RequestParam(required = false) String beforeId,
            Authentication authentication
    ) {
        String canonicalObject = canonicalizeOptional(objectPath, authentication);
        String canonicalFilter = canonicalizeOptional(filterPath, authentication);
        if (canonicalObject != null) {
            tenantScopeService.requirePathInScope(canonicalObject, authentication);
            objectAccessService.requireRead(canonicalObject, authentication);
            objectManager.require(canonicalObject);
        }
        if (canonicalFilter != null) {
            tenantScopeService.requirePathInScope(canonicalFilter, authentication);
            objectAccessService.requireRead(canonicalFilter, authentication);
        }
        try {
            return eventService.list(canonicalObject, limit, canonicalFilter, expr, before, beforeId).stream()
                    .filter(event -> tenantScopeService.isPathVisible(event.objectPath(), authentication))
                    .filter(event -> objectAccessService.canRead(event.objectPath(), authentication))
                    .map(event -> virtualizeEvent(event, authentication))
                    .toList();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    @GetMapping("/journal-status")
    public Map<String, Object> journalStatus(
            @RequestParam(required = false) String objectPath,
            Authentication authentication
    ) {
        String canonical = canonicalizeOptional(objectPath, authentication);
        if (canonical != null) {
            tenantScopeService.requirePathInScope(canonical, authentication);
            objectAccessService.requireRead(canonical, authentication);
            objectManager.require(canonical);
        }
        return eventService.journalStatus(canonical);
    }

    @PostMapping("/journal/purge")
    public Map<String, Object> purgeJournal(
            @RequestBody PurgeJournalRequest request,
            Authentication authentication
    ) {
        if (request == null || request.olderThan() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "olderThan is required");
        }
        String canonical = canonicalizeOptional(request.objectPath(), authentication);
        Optional<String> tenantId = tenantScopeService.resolveTenantId(authentication);
        if (tenantId.isPresent()) {
            if (!com.ispf.server.config.IspfRoles.isTenantAdmin(authentication)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required");
            }
            canonical = tenantPurgeScope(canonical, TenantPaths.tenantRoot(tenantId.get()));
        } else if (canonical == null || canonical.isBlank()) {
            objectAccessService.requireAdmin(authentication);
        } else {
            tenantScopeService.requirePathInScope(canonical, authentication);
            if (!com.ispf.server.config.IspfRoles.isGlobalAdmin(authentication)
                    && !com.ispf.server.config.IspfRoles.isTenantAdmin(authentication)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin access required");
            }
        }
        try {
            long deleted = eventService.purgeJournal(request.olderThan(), canonical);
            return Map.of(
                    "deleted", deleted,
                    "olderThan", request.olderThan().toString(),
                    "objectPath", canonical == null ? "" : canonical
            );
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        } catch (UnsupportedOperationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage());
        }
    }

    public record PurgeJournalRequest(Instant olderThan, String objectPath) {
    }

    /**
     * A tenant purges only its own subtree: a blank path or an ancestor of the tenant root (such as
     * {@code root}) means the whole tenant, and any other path outside the tenant is refused.
     */
    static String tenantPurgeScope(String canonical, String tenantRoot) {
        if (canonical == null || canonical.isBlank()) {
            return tenantRoot;
        }
        String path = canonical.trim();
        if (path.equals(tenantRoot) || path.startsWith(tenantRoot + ".")) {
            return path;
        }
        if (tenantRoot.startsWith(path + ".")) {
            return tenantRoot;
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "objectPath is outside the tenant");
    }

    @PostMapping("/fire")
    public ObjectEvent fire(
            @RequestParam String objectPath,
            @RequestParam String eventName,
            @RequestParam(required = false) String appId,
            @RequestParam(required = false) Instant occurredAt,
            @RequestBody(required = false) DataRecordPayloadRequest payload,
            Authentication authentication
    ) {
        String canonical = tenantVirtualRootService.toCanonical(objectPath, authentication);
        tenantScopeService.requirePathInScope(canonical, authentication);
        PlatformObject node = objectManager.require(canonical);
        EventDescriptor descriptor = node.events().get(eventName);
        if (descriptor == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event: " + eventName);
        }
        objectAccessService.requireMemberInvoke(
                canonical,
                "event",
                eventName,
                descriptor.invokeRoles(),
                authentication
        );
        return virtualizeEvent(
                eventService.fire(canonical, eventName, payload, appId, occurredAt),
                authentication
        );
    }

    private String canonicalizeOptional(String path, Authentication authentication) {
        if (path == null || path.isBlank()) {
            return null;
        }
        return tenantVirtualRootService.toCanonical(path, authentication);
    }

    private ObjectEvent virtualizeEvent(ObjectEvent event, Authentication authentication) {
        String virtual = tenantVirtualRootService.toVirtual(event.objectPath(), authentication);
        if (virtual == null || virtual.equals(event.objectPath())) {
            return event;
        }
        return new ObjectEvent(
                event.id(),
                Objects.requireNonNullElse(virtual, event.objectPath()),
                event.eventName(),
                event.level(),
                event.payload(),
                event.timestamp()
        );
    }
}
