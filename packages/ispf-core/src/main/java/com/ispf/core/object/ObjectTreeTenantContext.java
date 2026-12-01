package com.ispf.core.object;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Supplier;

/**
 * Thread-scoped visibility and virtual-root boundary for {@link ObjectTree}.
 *
 * <p>When a tenant scope is active, the caller's visible subtree is strictly confined to
 * {@code root} and {@code root.tenant.<tenantId>.platform.*} (with virtual {@code root.platform.*}
 * aliases transparently mapped to that tenant partition). Any foreign tenant path, navigation stub
 * ({@code root.tenant}, {@code root.tenant.<id>}), or global {@code root.platform.*} path cannot be
 * resolved or queried.
 *
 * <p>When a global platform background scope is active, {@code root.tenant.*} is hidden so global
 * automation cannot reach tenant partitions. Unscoped mode is reserved for bootstrap, cluster sync,
 * global administrators, and single-tenant deployments.
 */
public final class ObjectTreeTenantContext {

    public static final String ROOT_PATH = "root";
    public static final String VIRTUAL_PLATFORM = "root.platform";
    public static final String TENANTS_ROOT = "root.tenant";
    public static final String TENANT_NAMESPACE_PREFIX = TENANTS_ROOT + ".";

    private static final String VIRTUAL_PLATFORM_DOT = VIRTUAL_PLATFORM + ".";
    private static final String TENANTS_ROOT_DOT = TENANTS_ROOT + ".";
    private static final String PLATFORM_SEGMENT = ".platform";

    private static final ThreadLocal<Scope> CURRENT = ThreadLocal.withInitial(Scope::unscoped);

    private ObjectTreeTenantContext() {
    }

    public enum Kind {
        UNSCOPED,
        GLOBAL_PLATFORM,
        TENANT
    }

    public static final class Scope {

        private static final Scope UNSCOPED = new Scope(Kind.UNSCOPED, null);
        private static final Scope GLOBAL_PLATFORM = new Scope(Kind.GLOBAL_PLATFORM, null);

        private final Kind kind;
        private final String tenantId;

        private Scope(Kind kind, String tenantId) {
            this.kind = kind;
            this.tenantId = tenantId;
        }

        public static Scope unscoped() {
            return UNSCOPED;
        }

        public static Scope globalPlatform() {
            return GLOBAL_PLATFORM;
        }

        public static Scope tenant(String tenantId) {
            if (tenantId == null || tenantId.isBlank()) {
                throw new IllegalArgumentException("tenantId is required");
            }
            String normalized = tenantId.trim();
            if (!isValidTenantId(normalized)) {
                throw new IllegalArgumentException("Invalid tenantId: " + tenantId);
            }
            return new Scope(Kind.TENANT, normalized);
        }

        public Kind kind() {
            return kind;
        }

        public boolean isUnscoped() {
            return kind == Kind.UNSCOPED;
        }

        public boolean isGlobalPlatform() {
            return kind == Kind.GLOBAL_PLATFORM;
        }

        public boolean isTenant() {
            return kind == Kind.TENANT;
        }

        public String tenantId() {
            return tenantId;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Scope that)) {
                return false;
            }
            return kind == that.kind && Objects.equals(tenantId, that.tenantId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, tenantId);
        }

        @Override
        public String toString() {
            return kind == Kind.TENANT ? "TENANT(" + tenantId + ")" : kind.name();
        }
    }

    public static Scope current() {
        return CURRENT.get();
    }

    /**
     * Installs {@code scope} on the current thread and returns the previous scope for {@link #restore(Scope)}.
     */
    public static Scope set(Scope scope) {
        Scope previous = CURRENT.get();
        CURRENT.set(scope != null ? scope : Scope.unscoped());
        return previous;
    }

    public static void restore(Scope previous) {
        if (previous == null || previous.isUnscoped()) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static <T> T callWithScope(Scope scope, Supplier<T> action) {
        Scope previous = set(scope);
        try {
            return action.get();
        } finally {
            restore(previous);
        }
    }

    public static void runWithScope(Scope scope, Runnable action) {
        Scope previous = set(scope);
        try {
            action.run();
        } finally {
            restore(previous);
        }
    }

    public static <T> T callWithTenant(String tenantId, Supplier<T> action) {
        return callWithScope(Scope.tenant(tenantId), action);
    }

    public static void runWithTenant(String tenantId, Runnable action) {
        runWithScope(Scope.tenant(tenantId), action);
    }

    public static <T> T callGlobalPlatform(Supplier<T> action) {
        return callWithScope(Scope.globalPlatform(), action);
    }

    public static void runGlobalPlatform(Runnable action) {
        runWithScope(Scope.globalPlatform(), action);
    }

    public static <T> T callUnscoped(Supplier<T> action) {
        return callWithScope(Scope.unscoped(), action);
    }

    public static void runUnscoped(Runnable action) {
        runWithScope(Scope.unscoped(), action);
    }

    /**
     * Captures the scope of the calling thread and re-installs it around {@code task} on whichever thread runs it.
     * The previous scope of the executing thread is always restored, so pooled threads never keep a stale scope.
     */
    public static Runnable wrap(Runnable task) {
        Objects.requireNonNull(task, "task");
        Scope captured = current();
        return () -> runWithScope(captured, task);
    }

    public static <V> Callable<V> wrap(Callable<V> task) {
        Objects.requireNonNull(task, "task");
        Scope captured = current();
        return () -> {
            Scope previous = set(captured);
            try {
                return task.call();
            } finally {
                restore(previous);
            }
        };
    }

    public static <V> Supplier<V> wrap(Supplier<V> task) {
        Objects.requireNonNull(task, "task");
        Scope captured = current();
        return () -> callWithScope(captured, task);
    }

    /**
     * Runs {@code action} confined to the owner path's partition when invoked from a background/system thread.
     * If a tenant scope is already active on the thread, it is never widened or switched into another tenant.
     */
    public static <T> T callForOwnerPath(String ownerPath, Supplier<T> action) {
        Scope active = current();
        if (active.isTenant()) {
            return action.get();
        }
        Scope target = scopeForOwnerPath(ownerPath, active);
        if (target.equals(active)) {
            return action.get();
        }
        return callWithScope(target, action);
    }

    public static void runForOwnerPath(String ownerPath, Runnable action) {
        Scope active = current();
        if (active.isTenant()) {
            action.run();
            return;
        }
        Scope target = scopeForOwnerPath(ownerPath, active);
        if (target.equals(active)) {
            action.run();
            return;
        }
        runWithScope(target, action);
    }

    public static Scope scopeForOwnerPath(String ownerPath) {
        return scopeForOwnerPath(ownerPath, current());
    }

    private static Scope scopeForOwnerPath(String ownerPath, Scope fallback) {
        if (ownerPath == null || ownerPath.isBlank()) {
            return fallback;
        }
        String trimmed = ownerPath.trim();
        Optional<String> tenantId = extractTenantId(trimmed);
        if (tenantId.isPresent()) {
            return Scope.tenant(tenantId.get());
        }
        if (VIRTUAL_PLATFORM.equals(trimmed) || trimmed.startsWith(VIRTUAL_PLATFORM_DOT)) {
            return Scope.globalPlatform();
        }
        return fallback;
    }

    public static String tenantPlatformRoot(String tenantId) {
        return TENANTS_ROOT_DOT + tenantId + PLATFORM_SEGMENT;
    }

    public static Optional<String> extractTenantId(String path) {
        if (path == null || !path.startsWith(TENANTS_ROOT_DOT)) {
            return Optional.empty();
        }
        int start = TENANTS_ROOT_DOT.length();
        int dot = path.indexOf('.', start);
        String segment = dot < 0 ? path.substring(start) : path.substring(start, dot);
        if (!isValidTenantId(segment)) {
            return Optional.empty();
        }
        return Optional.of(segment);
    }

    public static boolean isTenantNamespacePath(String path) {
        return TENANTS_ROOT.equals(path) || (path != null && path.startsWith(TENANTS_ROOT_DOT));
    }

    public static boolean isTenantNamespacePrefix(String prefix) {
        return isTenantNamespacePath(prefix);
    }

    public static boolean isValidPath(String path) {
        if (path == null || path.isEmpty() || !path.equals(path.trim())) {
            return false;
        }
        if (path.indexOf('\0') >= 0) {
            return false;
        }
        if (!ROOT_PATH.equals(path) && !path.startsWith("root.")) {
            return false;
        }
        if (!hasValidTenantSegment(path)) {
            return false;
        }
        int start = 0;
        int len = path.length();
        while (start < len) {
            int dot = path.indexOf('.', start);
            String segment = dot < 0 ? path.substring(start) : path.substring(start, dot);
            if (!isValidSegment(segment)) {
                return false;
            }
            if (dot < 0) {
                break;
            }
            start = dot + 1;
            if (start == len) {
                return false;
            }
        }
        return true;
    }

    public static boolean isValidPrefix(String prefix) {
        if (prefix == null || prefix.isEmpty() || !prefix.equals(prefix.trim())) {
            return false;
        }
        if (prefix.indexOf('\0') >= 0) {
            return false;
        }
        if (!ROOT_PATH.equals(prefix) && !prefix.startsWith("root.")) {
            return false;
        }
        if (!hasValidTenantSegment(prefix)) {
            return false;
        }
        int start = 0;
        int len = prefix.length();
        while (start < len) {
            int dot = prefix.indexOf('.', start);
            String segment = dot < 0 ? prefix.substring(start) : prefix.substring(start, dot);
            if (!isValidSegment(segment)) {
                return false;
            }
            if (dot < 0) {
                break;
            }
            start = dot + 1;
            if (start == len) {
                // Prefix queries legally end with a single trailing dot (e.g. "root.platform.devices.").
                return true;
            }
        }
        return true;
    }

    public static boolean isCanonicalVisible(String canonicalPath) {
        return isCanonicalVisible(canonicalPath, current());
    }

    public static boolean isCanonicalVisible(String canonicalPath, Scope scope) {
        if (canonicalPath == null || !isValidPath(canonicalPath)) {
            return false;
        }
        if (scope == null || scope.isUnscoped()) {
            return true;
        }
        if (scope.isGlobalPlatform()) {
            return !isTenantNamespacePath(canonicalPath);
        }
        String platform = tenantPlatformRoot(scope.tenantId());
        return ROOT_PATH.equals(canonicalPath)
                || platform.equals(canonicalPath)
                || canonicalPath.startsWith(platform + ".");
    }

    public static String canonicalizeInputPath(String path) {
        return canonicalizeInputPath(path, current());
    }

    public static String canonicalizeInputPath(String path, Scope scope) {
        if (path == null || scope == null || !scope.isTenant() || !isValidPath(path)) {
            return path;
        }
        return rewriteVirtualPlatform(path, scope.tenantId());
    }

    public static String canonicalizePrefix(String prefix) {
        return canonicalizePrefix(prefix, current());
    }

    public static String canonicalizePrefix(String prefix, Scope scope) {
        if (prefix == null || scope == null || !scope.isTenant() || !isValidPrefix(prefix)) {
            return prefix;
        }
        return rewriteVirtualPlatform(prefix, scope.tenantId());
    }

    public static String canonicalizePattern(String pattern) {
        Scope scope = current();
        if (pattern == null || pattern.isBlank() || !scope.isTenant()) {
            return pattern;
        }
        String trimmed = pattern.trim();
        if (trimmed.indexOf('/') >= 0 || trimmed.indexOf('\\') >= 0 || trimmed.indexOf('\0') >= 0) {
            return pattern;
        }
        return rewriteVirtualPlatform(trimmed, scope.tenantId());
    }

    private static String rewriteVirtualPlatform(String pathOrPrefix, String tenantId) {
        if (VIRTUAL_PLATFORM.equals(pathOrPrefix)) {
            return tenantPlatformRoot(tenantId);
        }
        if (pathOrPrefix.startsWith(VIRTUAL_PLATFORM_DOT)) {
            return tenantPlatformRoot(tenantId) + pathOrPrefix.substring(VIRTUAL_PLATFORM.length());
        }
        return pathOrPrefix;
    }

    /**
     * Object names may hold spaces, {@code /} and {@code \} (existing data does); only empty segments and control
     * characters are refused. Isolation does not depend on them: visibility compares whole dot-separated segments,
     * and the tenant id segment is checked strictly by {@link #hasValidTenantSegment}.
     */
    private static boolean isValidSegment(String segment) {
        if (segment.isEmpty()) {
            return false;
        }
        for (int i = 0; i < segment.length(); i++) {
            if (Character.isISOControl(segment.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Under {@code root.tenant.} the tenant id segment must be a plain id (no whitespace, slash or backslash). */
    private static boolean hasValidTenantSegment(String pathOrPrefix) {
        if (!pathOrPrefix.startsWith(TENANTS_ROOT_DOT)) {
            return true;
        }
        int start = TENANTS_ROOT_DOT.length();
        int dot = pathOrPrefix.indexOf('.', start);
        String tenantId = dot < 0 ? pathOrPrefix.substring(start) : pathOrPrefix.substring(start, dot);
        return tenantId.isEmpty() || isValidTenantId(tenantId);
    }

    private static boolean isValidTenantId(String tenantId) {
        if (tenantId == null || tenantId.isEmpty() || ".".equals(tenantId) || "..".equals(tenantId)) {
            return false;
        }
        for (int i = 0; i < tenantId.length(); i++) {
            char ch = tenantId.charAt(i);
            if (ch == '.' || ch == '/' || ch == '\\' || ch == '\0' || Character.isWhitespace(ch)) {
                return false;
            }
        }
        return true;
    }
}
