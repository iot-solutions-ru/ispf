package com.ispf.server.application.bundle;

import com.ispf.server.audit.AuditActor;
import com.ispf.server.audit.AuditActorKind;
import com.ispf.server.audit.AuditActorResolver;
import com.ispf.server.audit.AuditEventService;
import com.ispf.server.audit.AuditTextRedactor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Writes one {@code audit_events} row (category {@code bundle}) per bundle change: deploy, import,
 * rollback, delete and bundle-object create/update, on success and on failure.
 *
 * <p>The outermost operation on a thread owns the event. A rollback that redeploys, or an uninstall
 * that removes bundle objects, is recorded once under the outer action. An audit write that fails is
 * logged and does not change the outcome of the operation. Operations that end with an {@link Error}
 * are recorded as failures too, except {@link VirtualMachineError}s (out of memory, stack overflow),
 * which are only logged and rethrown at once.
 */
@Service
public class BundleChangeAudit {

    public static final String ACTION_DEPLOY = "bundle.deploy";
    public static final String ACTION_IMPORT = "bundle.import";
    public static final String ACTION_ROLLBACK = "bundle.rollback";
    public static final String ACTION_DELETE = "bundle.delete";
    public static final String ACTION_OBJECTS_CREATE = "bundle.objects.create";
    public static final String ACTION_OBJECTS_UPDATE = "bundle.objects.update";

    static final int MAX_ERROR_SAMPLES = 3;
    static final int MAX_ERROR_LENGTH = 300;

    private static final Logger log = LoggerFactory.getLogger(BundleChangeAudit.class);
    private static final ThreadLocal<AuditActor> CURRENT = new ThreadLocal<>();
    private static final Set<String> NON_SECTION_KEYS = Set.of("version", "license", "formatVersion");

    private final AuditEventService auditEventService;
    private final AuditActorResolver actorResolver;
    private final ApplicationBundleSnapshotStore snapshotStore;
    private final ObjectMapper objectMapper;

    public BundleChangeAudit(
            AuditEventService auditEventService,
            AuditActorResolver actorResolver,
            ApplicationBundleSnapshotStore snapshotStore,
            ObjectMapper objectMapper
    ) {
        this.auditEventService = auditEventService;
        this.actorResolver = actorResolver;
        this.snapshotStore = snapshotStore;
        this.objectMapper = objectMapper;
    }

    /**
     * @param action        one of the {@code ACTION_*} constants
     * @param appId         application / package id
     * @param bundleVersion target version when known up front (rollback target, deploy manifest version)
     * @param manifest      manifest being applied, for the diff summary; null for rollback and delete
     * @param source        entry point label ({@code git}, {@code marketplace}, …); null when not set
     * @param extra         additional details, e.g. Git ref and sha
     */
    public record Change(
            String action,
            String appId,
            String bundleVersion,
            ApplicationBundleDeployService.BundleManifest manifest,
            String source,
            Map<String, Object> extra
    ) {
        public static Change of(String action, String appId, ApplicationBundleDeployService.BundleManifest manifest) {
            return new Change(action, appId, manifest != null ? manifest.version() : null, manifest, null, Map.of());
        }

        public static Change of(String action, String appId, String bundleVersion) {
            return new Change(action, appId, bundleVersion, null, null, Map.of());
        }

        public Change withSource(String value) {
            return new Change(action, appId, bundleVersion, manifest, value, extra);
        }

        public Change withExtra(String key, Object value) {
            Map<String, Object> merged = new LinkedHashMap<>(extra);
            if (value != null) {
                merged.put(key, value);
            }
            return new Change(action, appId, bundleVersion, manifest, source, merged);
        }
    }

    @FunctionalInterface
    public interface Operation<T, E extends Exception> {
        T run() throws E;
    }

    public <T, E extends Exception> T record(Change change, Operation<T, E> operation) throws E {
        if (CURRENT.get() != null) {
            return operation.run();
        }
        AuditActor actor = resolveActorSafely();
        CURRENT.set(actor);
        Optional<ApplicationBundleSnapshotStore.BundleSnapshot> before = findActiveSafely(change.appId());
        T result;
        try {
            result = operation.run();
        } catch (Exception ex) {
            write(change, actor, before, null, ex);
            throw ex;
        } catch (VirtualMachineError fatal) {
            log.error("Bundle audit skipped for {} {}: {}", change.action(), change.appId(), fatal.toString());
            throw fatal;
        } catch (Error error) {
            write(change, actor, before, null, error);
            throw error;
        } finally {
            CURRENT.remove();
        }
        write(change, actor, before, result, null);
        return result;
    }

    /**
     * Records a change that was refused before its operation could start (for example a Git pull
     * whose remote could not be fetched). Inside another audited operation nothing is written.
     */
    public void recordFailure(Change change, Throwable failure) {
        if (CURRENT.get() != null) {
            return;
        }
        write(change, resolveActorSafely(), findActiveSafely(change.appId()), null, failure);
    }

    /** Actor of the operation in progress on this thread, or a fresh resolution outside one. */
    public AuditActor currentActor() {
        AuditActor current = CURRENT.get();
        return current != null ? current : resolveActorSafely();
    }

    private AuditActor resolveActorSafely() {
        try {
            return actorResolver.resolve();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable ex) {
            log.warn("Bundle audit: actor resolution failed: {}", ex.toString());
            return new AuditActor(null, AuditActorKind.UNKNOWN, "other",
                    null, false, null, null, null, null);
        }
    }

    private Optional<ApplicationBundleSnapshotStore.BundleSnapshot> findActiveSafely(String appId) {
        if (appId == null || appId.isBlank()) {
            return Optional.empty();
        }
        try {
            Optional<ApplicationBundleSnapshotStore.BundleSnapshot> active = snapshotStore.findActive(appId.trim());
            return active != null ? active : Optional.empty();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable ex) {
            log.debug("Bundle audit: previous version lookup failed: {}", ex.toString());
            return Optional.empty();
        }
    }

    private void write(
            Change change,
            AuditActor actor,
            Optional<ApplicationBundleSnapshotStore.BundleSnapshot> before,
            Object result,
            Throwable failure
    ) {
        try {
            Map<String, Object> details = buildDetails(change, actor, before, result, failure);
            auditEventService.logInNewTransaction(
                    AuditEventService.CATEGORY_BUNDLE,
                    change.action(),
                    actor.actorLabel(),
                    "application",
                    change.appId(),
                    details
            );
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable ex) {
            log.error("Bundle audit write failed for {} {}: {}", change.action(), change.appId(), ex.toString());
        }
    }

    Map<String, Object> buildDetails(
            Change change,
            AuditActor actor,
            Optional<ApplicationBundleSnapshotStore.BundleSnapshot> before,
            Object result,
            Throwable failure
    ) {
        Map<String, Object> resultMap = asMap(result);
        String status = failure != null ? "ERROR" : stringValue(resultMap.get("status"), "OK");

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("outcome", outcome(status, failure));
        details.put("status", status);
        details.putAll(actor.toDetails());

        String version = change.bundleVersion() != null
                ? change.bundleVersion()
                : stringValue(resultMap.get("version"), null);
        if (version != null) {
            details.put("bundleVersion", version);
        }
        before.ifPresent(snapshot -> details.put("previousVersion", snapshot.bundleVersion()));
        if (change.source() != null) {
            details.put("source", change.source());
        }
        details.putAll(change.extra());
        if (resultMap.get("rolledBackTo") != null) {
            details.put("rolledBackTo", resultMap.get("rolledBackTo"));
        }

        String afterManifestJson = afterManifestJson(change, version, failure);
        if (afterManifestJson != null) {
            details.put("manifestSha256", sha256(afterManifestJson));
            Map<String, Object> diff = diffSummary(
                    before.map(ApplicationBundleSnapshotStore.BundleSnapshot::manifestJson).orElse(null),
                    afterManifestJson
            );
            if (!diff.isEmpty()) {
                details.put("diff", diff);
            }
        }

        putCount(details, "applied", resultMap.get("applied"));
        putCount(details, "removed", resultMap.get("removed"));
        putCount(details, "skipped", resultMap.get("skipped"));
        if (resultMap.get("snapshot") != null) {
            details.put("snapshot", resultMap.get("snapshot"));
        }
        Object rawErrors = resultMap.get("errors");
        if (rawErrors == null && resultMap.get("validation") instanceof Map<?, ?> validation) {
            rawErrors = validation.get("errors");
        }
        List<String> errors = errorSamples(rawErrors);
        if (rawErrors instanceof List<?> list && !list.isEmpty()) {
            details.put("errorCount", list.size());
            details.put("errors", errors);
        }
        if (failure != null) {
            details.put("error", safeText(failure.getClass().getSimpleName() + ": " + failure.getMessage()));
        }
        return details;
    }

    private String afterManifestJson(Change change, String version, Throwable failure) {
        try {
            if (change.manifest() != null) {
                return objectMapper.writeValueAsString(change.manifest());
            }
            if (failure == null && ACTION_ROLLBACK.equals(change.action()) && version != null) {
                return snapshotStore.findByVersion(change.appId(), version)
                        .map(ApplicationBundleSnapshotStore.BundleSnapshot::manifestJson)
                        .orElse(null);
            }
        } catch (RuntimeException ex) {
            log.debug("Bundle audit: manifest digest skipped: {}", ex.getMessage());
        }
        return null;
    }

    /**
     * Per-section counts of added / removed / changed items between two manifests, plus the names of
     * changed non-list fields. Items are matched by their identifying fields (path, name, id, …).
     */
    @SuppressWarnings("unchecked")
    Map<String, Object> diffSummary(String beforeJson, String afterJson) {
        Map<String, Object> beforeMap = beforeJson == null ? Map.of() : readMap(beforeJson);
        Map<String, Object> afterMap = afterJson == null ? Map.of() : readMap(afterJson);
        Map<String, Object> sections = new LinkedHashMap<>();
        List<String> changedFields = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>(afterMap.keySet());
        keys.addAll(beforeMap.keySet());
        for (String key : keys) {
            if (NON_SECTION_KEYS.contains(key)) {
                continue;
            }
            Object beforeValue = beforeMap.get(key);
            Object afterValue = afterMap.get(key);
            if (beforeValue instanceof List<?> || afterValue instanceof List<?>) {
                Map<String, Integer> counts = diffList(
                        beforeValue instanceof List<?> b ? (List<Object>) b : List.of(),
                        afterValue instanceof List<?> a ? (List<Object>) a : List.of()
                );
                if (!counts.isEmpty()) {
                    sections.put(key, counts);
                }
            } else if (!Objects.equals(beforeValue, afterValue)) {
                changedFields.add(key);
            }
        }
        Map<String, Object> diff = new LinkedHashMap<>();
        if (!sections.isEmpty()) {
            diff.put("sections", sections);
        }
        if (!changedFields.isEmpty()) {
            diff.put("changedFields", changedFields);
        }
        return diff;
    }

    private static Map<String, Integer> diffList(List<Object> before, List<Object> after) {
        Map<String, Object> beforeByKey = indexByKey(before);
        Map<String, Object> afterByKey = indexByKey(after);
        int added = 0;
        int changed = 0;
        for (Map.Entry<String, Object> entry : afterByKey.entrySet()) {
            if (!beforeByKey.containsKey(entry.getKey())) {
                added++;
            } else if (!Objects.equals(beforeByKey.get(entry.getKey()), entry.getValue())) {
                changed++;
            }
        }
        int removed = 0;
        for (String key : beforeByKey.keySet()) {
            if (!afterByKey.containsKey(key)) {
                removed++;
            }
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        if (added > 0) {
            counts.put("added", added);
        }
        if (removed > 0) {
            counts.put("removed", removed);
        }
        if (changed > 0) {
            counts.put("changed", changed);
        }
        return counts;
    }

    private static Map<String, Object> indexByKey(List<Object> items) {
        Map<String, Object> indexed = new LinkedHashMap<>();
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            String key = itemKey(item);
            if (key == null || indexed.containsKey(key)) {
                key = "#" + i + ":" + key;
            }
            indexed.put(key, item);
        }
        return indexed;
    }

    private static final List<String> IDENTITY_FIELDS = List.of(
            "parentPath", "objectPath", "path", "name", "id", "reportId", "scheduleId",
            "appId", "functionName", "variable"
    );

    private static String itemKey(Object item) {
        if (!(item instanceof Map<?, ?> map)) {
            return String.valueOf(item);
        }
        StringBuilder key = new StringBuilder();
        for (String field : IDENTITY_FIELDS) {
            Object value = map.get(field);
            if (value != null && !String.valueOf(value).isBlank()) {
                key.append(field).append('=').append(value).append('|');
            }
        }
        return key.isEmpty() ? null : key.toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readMap(String json) {
        try {
            Object parsed = objectMapper.readValue(json, Object.class);
            return parsed instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
        } catch (RuntimeException ex) {
            return Map.of();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object result) {
        Object body = result instanceof ResponseEntity<?> entity ? entity.getBody() : result;
        return body instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    static String outcome(String status, Throwable failure) {
        if (failure != null) {
            return "failure";
        }
        return switch (status) {
            case "OK" -> "success";
            case "PARTIAL" -> "partial";
            default -> "failure";
        };
    }

    private static void putCount(Map<String, Object> details, String key, Object value) {
        if (value instanceof List<?> list) {
            details.put(key, list.size());
        }
    }

    private static List<String> errorSamples(Object errors) {
        if (!(errors instanceof List<?> list)) {
            return List.of();
        }
        return list.stream().limit(MAX_ERROR_SAMPLES).map(item -> safeText(String.valueOf(item))).toList();
    }

    /** Redacts credentials first, so truncation never leaves part of a secret behind. */
    static String safeText(String value) {
        return truncate(AuditTextRedactor.redact(value));
    }

    static String truncate(String value) {
        if (value == null || value.length() <= MAX_ERROR_LENGTH) {
            return value;
        }
        return value.substring(0, MAX_ERROR_LENGTH) + "…";
    }

    private static String stringValue(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            return null;
        }
    }
}
