package com.ispf.server.security.acl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class ObjectAclStore {

    private static final Logger log = LoggerFactory.getLogger(ObjectAclStore.class);
    private static final String CACHE_NAME = "objectAcl";

    private final JdbcTemplate jdbcTemplate;
    private final CacheManager cacheManager;
    private final ObjectMapper objectMapper;

    public ObjectAclStore(JdbcTemplate jdbcTemplate, CacheManager cacheManager, ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.cacheManager = cacheManager;
        this.objectMapper = objectMapper;
    }

    public List<ObjectAclEntry> listByPath(String objectPath) {
        return jdbcTemplate.query("""
                SELECT id, object_path, principal_type, principal_id, permission, created_at
                FROM object_acl_entries
                WHERE object_path = ?
                ORDER BY principal_type, principal_id, permission
                """,
                (rs, rowNum) -> new ObjectAclEntry(
                        UUID.fromString(rs.getString("id")),
                        rs.getString("object_path"),
                        rs.getString("principal_type"),
                        rs.getString("principal_id"),
                        rs.getString("permission"),
                        rs.getTimestamp("created_at").toInstant()
                ),
                objectPath
        );
    }

    public boolean hasEntriesForPathOrAncestor(String objectPath) {
        String current = objectPath;
        while (current != null && !current.isBlank()) {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM object_acl_entries WHERE object_path = ?",
                    Integer.class,
                    current
            );
            if (count != null && count > 0) {
                return true;
            }
            int dot = current.lastIndexOf('.');
            current = dot == -1 ? null : current.substring(0, dot);
        }
        return false;
    }

    public List<ObjectAclEntry> findEffectiveEntries(String objectPath) {
        Cache cache = cacheManager.getCache(CACHE_NAME);
        if (cache == null) {
            return loadEffectiveEntries(objectPath);
        }
        Cache.ValueWrapper wrapper = cache.get(objectPath);
        if (wrapper != null) {
            // Redis stores this cache without type ids, so a List<ObjectAclEntry> comes back as a
            // list of maps. Jackson binds each map, including record fields added later. An
            // unreadable value is dropped and loaded from the database so it cannot widen access.
            List<ObjectAclEntry> cached = toEntries(wrapper.get(), objectMapper);
            if (cached != null) {
                return cached;
            }
            log.warn(
                    "Unreadable objectAcl cache entry for path {}; evicting and reloading from the database",
                    objectPath
            );
            cache.evict(objectPath);
        }
        List<ObjectAclEntry> loaded = loadEffectiveEntries(objectPath);
        cache.put(objectPath, loaded);
        return loaded;
    }

    static List<ObjectAclEntry> toEntries(Object cachedValue, ObjectMapper objectMapper) {
        if (!(cachedValue instanceof Collection<?> values)) {
            return null;
        }
        List<ObjectAclEntry> entries = new ArrayList<>(values.size());
        for (Object value : values) {
            if (value instanceof ObjectAclEntry entry) {
                entries.add(entry);
            } else if (value instanceof Map<?, ?> map) {
                ObjectAclEntry entry = fromMap(map, objectMapper);
                if (entry == null) {
                    return null;
                }
                entries.add(entry);
            } else {
                return null;
            }
        }
        return List.copyOf(entries);
    }

    private static ObjectAclEntry fromMap(Map<?, ?> map, ObjectMapper objectMapper) {
        Object principalType = map.get("principalType");
        Object principalId = map.get("principalId");
        Object permission = map.get("permission");
        // These three decide access. They have to already be JSON strings: convertValue would
        // otherwise coerce a number, boolean, or nested value into a grant. Every other component,
        // including fields added to ObjectAclEntry later, is bound by Jackson from this map.
        if (!(principalType instanceof String type)
                || !(principalId instanceof String id)
                || !(permission instanceof String grant)) {
            return null;
        }
        try {
            ObjectAclEntry entry = objectMapper.convertValue(map, ObjectAclEntry.class);
            if (entry == null
                    || !type.equals(entry.principalType())
                    || !id.equals(entry.principalId())
                    || !grant.equals(entry.permission())) {
                return null;
            }
            return entry;
        } catch (RuntimeException ex) {
            log.debug("Cached objectAcl map could not be converted to ObjectAclEntry", ex);
            return null;
        }
    }

    private List<ObjectAclEntry> loadEffectiveEntries(String objectPath) {
        String current = objectPath;
        while (current != null && !current.isBlank()) {
            List<ObjectAclEntry> entries = listByPath(current);
            if (!entries.isEmpty()) {
                return entries;
            }
            int dot = current.lastIndexOf('.');
            current = dot == -1 ? null : current.substring(0, dot);
        }
        return List.of();
    }

    public void invalidateEffectiveEntriesCache(String objectPath) {
        Cache cache = cacheManager.getCache(CACHE_NAME);
        if (cache == null) {
            return;
        }
        if (objectPath == null || objectPath.isBlank()) {
            cache.clear();
            return;
        }
        String current = objectPath;
        while (current != null && !current.isBlank()) {
            cache.evict(current);
            int dot = current.lastIndexOf('.');
            current = dot == -1 ? null : current.substring(0, dot);
        }
    }

    public void replaceEntries(String objectPath, List<ObjectAclEntryDraft> drafts) {
        jdbcTemplate.update("DELETE FROM object_acl_entries WHERE object_path = ?", objectPath);
        invalidateEffectiveEntriesCache(objectPath);
        Instant now = Instant.now();
        for (ObjectAclEntryDraft draft : drafts) {
            jdbcTemplate.update("""
                    INSERT INTO object_acl_entries (
                        id, object_path, principal_type, principal_id, permission, created_at
                    ) VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    UUID.randomUUID(),
                    objectPath,
                    draft.principalType(),
                    draft.principalId(),
                    draft.permission(),
                    Timestamp.from(now)
            );
        }
    }

    public record ObjectAclEntryDraft(String principalType, String principalId, String permission) {
    }

    public record ObjectAclEntry(
            UUID id,
            String objectPath,
            String principalType,
            String principalId,
            String permission,
            Instant createdAt
    ) {
    }
}
