package com.ispf.core.object;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;

/**
 * In-memory implementation of the object tree. Production deployments will persist via PostgreSQL.
 */
public class ObjectTree {

    private final NavigableMap<String, PlatformObject> nodesByPath = new ConcurrentSkipListMap<>();
    private final Map<String, PlatformObject> nodesById = new ConcurrentHashMap<>();
    /** Direct children by parent path — avoids O(n) scan on every childrenOf(). */
    private volatile Map<String, Set<String>> childPathsByParent = new ConcurrentHashMap<>();
    /** Secondary index by {@link ObjectType} for fast type-scoped lookups without scanning the whole tree. */
    private volatile Map<ObjectType, Set<String>> pathsByType = new ConcurrentHashMap<>();

    public ObjectTree() {
        PlatformObject root = new PlatformObject(
                "root",
                "root",
                ObjectType.ROOT,
                "ISPF Root",
                "IoT Solutions Platform Framework root object",
                null
        );
        register(root);
    }

    public PlatformObject register(PlatformObject node) {
        if (node == null || !ObjectTreeTenantContext.isValidPath(node.path())) {
            throw new IllegalArgumentException("Invalid object path: " + (node == null ? null : node.path()));
        }
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (!ObjectTreeTenantContext.isCanonicalVisible(node.path(), scope)) {
            throw new IllegalArgumentException("Object path is outside current tenant scope: " + node.path());
        }
        if (nodesByPath.putIfAbsent(node.path(), node) != null) {
            throw new IllegalArgumentException("Object already exists: " + node.path());
        }
        PlatformObject previousById = nodesById.putIfAbsent(node.id(), node);
        if (previousById != null) {
            nodesByPath.remove(node.path(), node);
            throw new IllegalArgumentException(
                    "Object id already registered: " + node.id() + " (existing path " + previousById.path() + ")"
            );
        }
        parentPathOf(node.path()).ifPresent(parent ->
                childPathsByParent.computeIfAbsent(parent, ignored -> ConcurrentHashMap.newKeySet()).add(node.path())
        );
        indexType(node.path(), node.type());
        return node;
    }

    public void updateNodeType(String path, ObjectType newType) {
        if (newType == null) {
            throw new IllegalArgumentException("type is required");
        }
        PlatformObject node = require(path);
        String canonicalPath = node.path();
        synchronized (node) {
            ObjectType previous = node.type();
            if (previous == newType) {
                indexType(canonicalPath, newType);
                return;
            }
            node.setType(newType);
            unindexType(canonicalPath, previous);
            indexType(canonicalPath, newType);
        }
    }

    private void indexType(String path, ObjectType type) {
        if (path != null && type != null) {
            pathsByType.computeIfAbsent(type, ignored -> ConcurrentHashMap.newKeySet()).add(path);
        }
    }

    private void unindexType(String path, ObjectType type) {
        if (path == null || type == null) {
            return;
        }
        Set<String> paths = pathsByType.get(type);
        if (paths != null) {
            paths.remove(path);
        }
    }

    /**
     * Resolves {@code path} within the current {@link ObjectTreeTenantContext}, returning the canonical
     * storage path when valid and visible, or {@link Optional#empty()} otherwise.
     */
    public Optional<String> resolveVisiblePath(String path) {
        return resolveVisiblePath(path, ObjectTreeTenantContext.current());
    }

    /**
     * Resolves {@code path} within the current {@link ObjectTreeTenantContext} or throws
     * {@link ObjectNotFoundException} with the caller's requested {@code path}.
     */
    public String requireVisiblePath(String path) {
        return resolveVisiblePath(path).orElseThrow(() -> new ObjectNotFoundException(path));
    }

    private Optional<String> resolveVisiblePath(String path, ObjectTreeTenantContext.Scope scope) {
        if (!ObjectTreeTenantContext.isValidPath(path)) {
            return Optional.empty();
        }
        String canonical = ObjectTreeTenantContext.canonicalizeInputPath(path, scope);
        if (!ObjectTreeTenantContext.isCanonicalVisible(canonical, scope)) {
            return Optional.empty();
        }
        return Optional.of(canonical);
    }

    public Optional<PlatformObject> findByPath(String path) {
        return resolveVisiblePath(path)
                .flatMap(canonical -> Optional.ofNullable(nodesByPath.get(canonical)));
    }

    public Optional<PlatformObject> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        PlatformObject node = nodesById.get(id);
        if (node == null || !ObjectTreeTenantContext.isCanonicalVisible(node.path())) {
            return Optional.empty();
        }
        return Optional.of(node);
    }

    /** Ensures {@code childPath} appears under its parent in {@link #childrenOf(String)}. Idempotent. */
    public void ensureParentLink(String childPath) {
        String canonical = resolveVisiblePath(childPath).orElse(null);
        if (canonical == null || ObjectTreeTenantContext.ROOT_PATH.equals(canonical)) {
            return;
        }
        if (nodesByPath.get(canonical) == null) {
            return;
        }
        parentPathOf(canonical).ifPresent(parent ->
                childPathsByParent.computeIfAbsent(parent, ignored -> ConcurrentHashMap.newKeySet()).add(canonical)
        );
    }

    /** Rebuilds the parent→children and type indexes from registered nodes (startup / repair). */
    public void rebuildChildIndex() {
        Map<String, Set<String>> rebuiltChildren = new ConcurrentHashMap<>();
        Map<ObjectType, Set<String>> rebuiltTypes = new ConcurrentHashMap<>();
        for (PlatformObject node : nodesByPath.values()) {
            String nodePath = node.path();
            if (nodePath != null && !nodePath.isBlank() && !ObjectTreeTenantContext.ROOT_PATH.equals(nodePath)) {
                parentPathOf(nodePath).ifPresent(parent ->
                        rebuiltChildren.computeIfAbsent(parent, ignored -> ConcurrentHashMap.newKeySet()).add(nodePath)
                );
            }
            ObjectType nodeType = node.type();
            if (nodePath != null && nodeType != null) {
                rebuiltTypes.computeIfAbsent(nodeType, ignored -> ConcurrentHashMap.newKeySet()).add(nodePath);
            }
        }
        childPathsByParent = rebuiltChildren;
        pathsByType = rebuiltTypes;
    }

    public List<PlatformObject> childrenOf(String parentPath) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        String canonicalParent = resolveVisiblePath(parentPath, scope).orElse(null);
        if (canonicalParent == null) {
            return List.of();
        }
        if (scope.isTenant() && ObjectTreeTenantContext.ROOT_PATH.equals(canonicalParent)) {
            PlatformObject tenantPlatform = nodesByPath.get(
                    ObjectTreeTenantContext.tenantPlatformRoot(scope.tenantId())
            );
            return tenantPlatform != null ? List.of(tenantPlatform) : List.of();
        }
        Set<String> childPaths = childPathsByParent.get(canonicalParent);
        if (childPaths == null || childPaths.isEmpty()) {
            return List.of();
        }
        List<PlatformObject> children = new ArrayList<>(childPaths.size());
        for (String path : childPaths) {
            PlatformObject node = nodesByPath.get(path);
            if (node != null && ObjectTreeTenantContext.isCanonicalVisible(node.path(), scope)) {
                children.add(node);
            }
        }
        children.sort(Comparator.comparingInt(PlatformObject::sortOrder)
                .thenComparing(PlatformObject::displayName, String.CASE_INSENSITIVE_ORDER));
        return children;
    }

    /**
     * Returns all nodes whose path starts with {@code prefix} in O(log N + K) time via the sorted path map,
     * scoped to the active {@link ObjectTreeTenantContext}.
     */
    public List<PlatformObject> findByPathPrefix(String prefix) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (prefix == null || prefix.isBlank()) {
            return all(scope);
        }
        if (!ObjectTreeTenantContext.isValidPrefix(prefix)) {
            return List.of();
        }
        if (scope.isUnscoped()) {
            return List.copyOf(sliceByPrefix(prefix).values());
        }
        if (scope.isGlobalPlatform()) {
            if (ObjectTreeTenantContext.isTenantNamespacePrefix(prefix)) {
                return List.of();
            }
            return filterVisible(sliceByPrefix(prefix).values(), scope);
        }
        String platform = ObjectTreeTenantContext.tenantPlatformRoot(scope.tenantId());
        if (ObjectTreeTenantContext.ROOT_PATH.equals(prefix)) {
            return all(scope);
        }
        if ("root.".equals(prefix)) {
            return filterVisible(sliceByPrefix(platform).values(), scope);
        }
        String canonicalPrefix = ObjectTreeTenantContext.canonicalizePrefix(prefix, scope);
        if (!platform.equals(canonicalPrefix) && !canonicalPrefix.startsWith(platform + ".")) {
            return List.of();
        }
        return filterVisible(sliceByPrefix(canonicalPrefix).values(), scope);
    }

    /**
     * Returns all nodes matching any of {@code types} via the secondary type index,
     * scoped to the active {@link ObjectTreeTenantContext}.
     */
    public List<PlatformObject> findByTypes(Set<ObjectType> types) {
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        if (types == null || types.isEmpty()) {
            return all(scope);
        }
        List<PlatformObject> result = new ArrayList<>();
        for (ObjectType type : EnumSet.copyOf(types)) {
            Set<String> paths = pathsByType.get(type);
            if (paths == null || paths.isEmpty()) {
                continue;
            }
            for (String path : paths) {
                if (!ObjectTreeTenantContext.isCanonicalVisible(path, scope)) {
                    continue;
                }
                PlatformObject node = nodesByPath.get(path);
                if (node != null && node.type() == type) {
                    result.add(node);
                }
            }
        }
        return result;
    }

    /**
     * Returns candidate nodes narrowed by static path prefix and optional {@link ObjectType} filter,
     * avoiding full-tree iteration whenever a prefix or type constraint is present.
     */
    public List<PlatformObject> findCandidates(String pathPrefix, Set<ObjectType> types) {
        boolean hasPrefix = pathPrefix != null && !pathPrefix.isBlank();
        boolean hasTypes = types != null && !types.isEmpty();
        if (!hasPrefix && !hasTypes) {
            return all();
        }
        if (hasPrefix) {
            List<PlatformObject> byPrefix = findByPathPrefix(pathPrefix);
            if (!hasTypes || byPrefix.isEmpty()) {
                return byPrefix;
            }
            List<PlatformObject> filtered = new ArrayList<>(byPrefix.size());
            for (PlatformObject node : byPrefix) {
                if (types.contains(node.type())) {
                    filtered.add(node);
                }
            }
            return filtered;
        }
        return findByTypes(types);
    }

    private NavigableMap<String, PlatformObject> sliceByPrefix(String prefix) {
        String upperBound = nextLexicographicPrefix(prefix);
        return upperBound != null
                ? nodesByPath.subMap(prefix, true, upperBound, false)
                : nodesByPath.tailMap(prefix, true);
    }

    private static List<PlatformObject> filterVisible(
            java.util.Collection<PlatformObject> candidates,
            ObjectTreeTenantContext.Scope scope
    ) {
        List<PlatformObject> visible = new ArrayList<>(candidates.size());
        for (PlatformObject node : candidates) {
            if (ObjectTreeTenantContext.isCanonicalVisible(node.path(), scope)) {
                visible.add(node);
            }
        }
        return visible;
    }

    private static String nextLexicographicPrefix(String prefix) {
        for (int i = prefix.length() - 1; i >= 0; i--) {
            char ch = prefix.charAt(i);
            if (ch < Character.MAX_VALUE) {
                return prefix.substring(0, i) + (char) (ch + 1);
            }
        }
        return null;
    }

    /** Visit visible nodes in path order without a full snapshot. False stops the traversal.
     * Concurrent changes may be observed, as with the underlying skip-list iterator. */
    public void visitVisibleWhile(java.util.function.Predicate<PlatformObject> visitor) {
        var scope = ObjectTreeTenantContext.current();
        var candidates = nodesByPath;
        if (!scope.isUnscoped() && !scope.isGlobalPlatform()) {
            PlatformObject root = nodesByPath.get(ObjectTreeTenantContext.ROOT_PATH);
            if (root != null && !visitor.test(root)) return;
            candidates = sliceByPrefix(ObjectTreeTenantContext.tenantPlatformRoot(scope.tenantId()));
        }
        for (PlatformObject node : candidates.values()) {
            if (ObjectTreeTenantContext.isCanonicalVisible(node.path(), scope) && !visitor.test(node)) return;
        }
    }

    public List<PlatformObject> all() {
        return all(ObjectTreeTenantContext.current());
    }

    private List<PlatformObject> all(ObjectTreeTenantContext.Scope scope) {
        if (scope.isUnscoped()) {
            return List.copyOf(nodesByPath.values());
        }
        if (scope.isGlobalPlatform()) {
            return filterVisible(nodesByPath.values(), scope);
        }
        String platform = ObjectTreeTenantContext.tenantPlatformRoot(scope.tenantId());
        List<PlatformObject> visible = new ArrayList<>();
        PlatformObject root = nodesByPath.get(ObjectTreeTenantContext.ROOT_PATH);
        if (root != null) {
            visible.add(root);
        }
        for (PlatformObject node : sliceByPrefix(platform).values()) {
            if (ObjectTreeTenantContext.isCanonicalVisible(node.path(), scope)) {
                visible.add(node);
            }
        }
        return visible;
    }

    public PlatformObject require(String path) {
        return findByPath(path).orElseThrow(() -> new ObjectNotFoundException(path));
    }

    public String resolveChildPath(String parentPath, String name) {
        if (parentPath == null || parentPath.isBlank()) {
            throw new IllegalArgumentException("parentPath is required");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("child name is required");
        }
        String trimmed = name.trim();
        if (trimmed.indexOf('.') >= 0) {
            throw new IllegalArgumentException("child name must not contain '.': " + name);
        }
        if (!isValidChildSegment(trimmed)) {
            throw new IllegalArgumentException("child name contains invalid characters: " + name);
        }
        if (!ObjectTreeTenantContext.isValidPath(parentPath)) {
            throw new IllegalArgumentException("Invalid parentPath: " + parentPath);
        }
        ObjectTreeTenantContext.Scope scope = ObjectTreeTenantContext.current();
        String canonicalParent = ObjectTreeTenantContext.canonicalizeInputPath(parentPath, scope);
        if (!ObjectTreeTenantContext.isCanonicalVisible(canonicalParent, scope)) {
            throw new ObjectNotFoundException(parentPath);
        }
        if (scope.isTenant() && ObjectTreeTenantContext.ROOT_PATH.equals(canonicalParent)) {
            throw new IllegalArgumentException("Cannot create object outside tenant platform: " + parentPath);
        }
        if (scope.isGlobalPlatform()
                && ObjectTreeTenantContext.ROOT_PATH.equals(canonicalParent)
                && "tenant".equals(trimmed)) {
            throw new IllegalArgumentException("Cannot create tenant namespace from global platform scope");
        }
        return canonicalParent + "." + trimmed;
    }

    public void delete(String path) {
        if (ObjectTreeTenantContext.ROOT_PATH.equals(path)) {
            throw new IllegalArgumentException("Cannot delete root object");
        }
        String canonical = requireVisiblePath(path);
        if (ObjectTreeTenantContext.ROOT_PATH.equals(canonical)) {
            throw new IllegalArgumentException("Cannot delete root object");
        }
        List<String> toRemove = new ArrayList<>();
        if (nodesByPath.containsKey(canonical)) {
            toRemove.add(canonical);
        }
        String subtreePrefix = canonical + ".";
        String subtreeUpper = nextLexicographicPrefix(subtreePrefix);
        NavigableMap<String, PlatformObject> descendants = subtreeUpper != null
                ? nodesByPath.subMap(subtreePrefix, true, subtreeUpper, false)
                : nodesByPath.tailMap(subtreePrefix, true);
        toRemove.addAll(descendants.keySet());
        toRemove.sort((a, b) -> Integer.compare(b.length(), a.length()));
        if (toRemove.isEmpty()) {
            throw new ObjectNotFoundException(path);
        }
        for (String p : toRemove) {
            PlatformObject removed = nodesByPath.remove(p);
            if (removed != null) {
                nodesById.remove(removed.id());
                unindexType(p, removed.type());
                parentPathOf(p).ifPresent(parent -> {
                    Set<String> siblings = childPathsByParent.get(parent);
                    if (siblings != null) {
                        siblings.remove(p);
                        if (siblings.isEmpty()) {
                            childPathsByParent.remove(parent);
                        }
                    }
                });
                childPathsByParent.remove(p);
            }
        }
    }

    private static boolean isValidChildSegment(String segment) {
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

    private static Optional<String> parentPathOf(String path) {
        if (ObjectTreeTenantContext.ROOT_PATH.equals(path)) {
            return Optional.empty();
        }
        int dot = path.lastIndexOf('.');
        if (dot <= 0) {
            return Optional.empty();
        }
        return Optional.of(path.substring(0, dot));
    }
}
