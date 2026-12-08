package com.ispf.server.security.acl;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Repository
public class ObjectAclStore {

    private static final String CACHE_NAME = "objectAcl";

    private final JdbcTemplate jdbcTemplate;
    private final CacheManager cacheManager;

    public ObjectAclStore(JdbcTemplate jdbcTemplate, CacheManager cacheManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.cacheManager = cacheManager;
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
            // A Redis-backed cache stores values without type information, so a cached
            // List<ObjectAclEntry> can come back as a list of plain maps. Convert defensively
            // and fall back to the database when the cached shape is not understood.
            List<ObjectAclEntry> cached = toEntries(wrapper.get());
            if (cached != null) {
                return cached;
            }
            cache.evict(objectPath);
        }
        List<ObjectAclEntry> loaded = loadEffectiveEntries(objectPath);
        cache.put(objectPath, loaded);
        return loaded;
    }

    static List<ObjectAclEntry> toEntries(Object cachedValue) {
        if (!(cachedValue instanceof Collection<?> values)) {
            return null;
        }
        List<ObjectAclEntry> entries = new ArrayList<>(values.size());
        for (Object value : values) {
            if (value instanceof ObjectAclEntry entry) {
                entries.add(entry);
            } else if (value instanceof Map<?, ?> map) {
                ObjectAclEntry entry = fromMap(map);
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

    private static ObjectAclEntry fromMap(Map<?, ?> map) {
        try {
            Object id = map.get("id");
            Object objectPath = map.get("objectPath");
            Object principalType = map.get("principalType");
            Object principalId = map.get("principalId");
            Object permission = map.get("permission");
            if (principalType == null || principalId == null || permission == null) {
                return null;
            }
            return new ObjectAclEntry(
                    id == null ? null : UUID.fromString(id.toString()),
                    objectPath == null ? null : objectPath.toString(),
                    principalType.toString(),
                    principalId.toString(),
                    permission.toString(),
                    toInstant(map.get("createdAt"))
            );
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static Instant toInstant(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            BigDecimal seconds = new BigDecimal(number.toString());
            long whole = seconds.longValue();
            long nanos = seconds.subtract(BigDecimal.valueOf(whole)).movePointRight(9).longValue();
            return Instant.ofEpochSecond(whole, nanos);
        }
        return Instant.parse(value.toString());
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
