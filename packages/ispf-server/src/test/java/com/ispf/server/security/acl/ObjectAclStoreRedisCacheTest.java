package com.ispf.server.security.acl;

import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Reproduces the ISPF_REDIS_ENABLED=true failure: RedisCacheConfig serializes cache values with
 * GenericJacksonJsonRedisSerializer(objectMapper) without type information, so a cached
 * List<ObjectAclEntry> is read back as a list of LinkedHashMap and ObjectAccessService failed
 * with ClassCastException for every non-admin permission check.
 */
class ObjectAclStoreRedisCacheTest {

    private static final String PATH = "root";

    private final ObjectAclStore.ObjectAclEntry entry = new ObjectAclStore.ObjectAclEntry(
            UUID.fromString("0b1c6a52-3f0e-4c1e-9f55-2d7f1d3a9b10"),
            PATH,
            "USER",
            "operator",
            "READ",
            Instant.parse("2026-08-14T09:30:15.123456Z")
    );

    @Test
    void redisRoundTripOfCachedEntriesLosesTheirType() {
        Object roundTripped = redisRoundTrip(List.of(entry));

        assertThat(roundTripped).isInstanceOf(List.class);
        assertThat(((List<?>) roundTripped).get(0)).isNotInstanceOf(ObjectAclStore.ObjectAclEntry.class);
        @SuppressWarnings("unchecked")
        List<ObjectAclStore.ObjectAclEntry> unsafe = (List<ObjectAclStore.ObjectAclEntry>) roundTripped;
        assertThatThrownBy(() -> unsafe.get(0).permission()).isInstanceOf(ClassCastException.class);
    }

    @Test
    void findEffectiveEntriesReturnsTypedEntriesFromRedisShapedCacheValue() {
        Cache cache = new ConcurrentMapCache("objectAcl");
        cache.put(PATH, redisRoundTrip(List.of(entry)));
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ObjectAclStore store = new ObjectAclStore(jdbc, cacheManager(cache));

        List<ObjectAclStore.ObjectAclEntry> entries = store.findEffectiveEntries(PATH);

        assertThat(entries).containsExactly(entry);
        assertThat(entries.get(0).permission()).isEqualTo("READ");
        verifyNoInteractions(jdbc);
    }

    @Test
    @SuppressWarnings("unchecked")
    void unreadableCacheValueIsEvictedAndReloadedFromDatabase() {
        Cache cache = new ConcurrentMapCache("objectAcl");
        cache.put(PATH, List.of("garbage"));
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(PATH))).thenReturn(List.of(entry));
        ObjectAclStore store = new ObjectAclStore(jdbc, cacheManager(cache));

        assertThat(store.findEffectiveEntries(PATH)).containsExactly(entry);
        assertThat(cache.get(PATH).get()).isEqualTo(List.of(entry));
    }

    @Test
    void typedCacheValuePassesThroughAndUnknownShapeIsRejected() {
        assertThat(ObjectAclStore.toEntries(List.of(entry))).containsExactly(entry);
        assertThat(ObjectAclStore.toEntries("not a list")).isNull();
    }

    private static Object redisRoundTrip(Object value) {
        GenericJacksonJsonRedisSerializer serializer = new GenericJacksonJsonRedisSerializer(JsonMapper.builder().build());
        return serializer.deserialize(serializer.serialize(value));
    }

    private static CacheManager cacheManager(Cache cache) {
        CacheManager manager = mock(CacheManager.class);
        when(manager.getCache("objectAcl")).thenReturn(cache);
        return manager;
    }
}