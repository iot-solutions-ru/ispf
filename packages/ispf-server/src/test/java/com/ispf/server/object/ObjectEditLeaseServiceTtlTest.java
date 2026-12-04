package com.ispf.server.object;

import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ObjectEditLeaseServiceTtlTest {

    private static final String PREFIX = "root.platform.devices.lease-proof";

    @Test
    void rejectsNonPositiveTtlBeforeInsert() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectEditLeaseService service = new ObjectEditLeaseService(jdbcTemplate, mock(ObjectManager.class));

        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class, () ->
                service.acquire(PREFIX, "admin", Duration.ofMinutes(0)));
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class, () ->
                service.acquire(PREFIX, "admin", Duration.ofMinutes(-1)));

        assertEquals("Edit lease ttl must be positive", zero.getMessage());
        assertEquals("Edit lease ttl must be positive", negative.getMessage());
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void missingPrefixIsRejectedBeforeInsert() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectManager objectManager = mock(ObjectManager.class);
        when(objectManager.require("root.platform.devices.missing"))
                .thenThrow(new ObjectNotFoundException("root.platform.devices.missing"));
        ObjectEditLeaseService service = new ObjectEditLeaseService(jdbcTemplate, objectManager);

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.acquire("root.platform.devices.missing", "admin", Duration.ofMinutes(5)));

        assertEquals("Unknown object: root.platform.devices.missing", missing.getMessage());
        assertEquals(ObjectNotFoundException.class, missing.getCause().getClass());
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void existingPrefixIsStored() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectManager objectManager = mock(ObjectManager.class);
        when(objectManager.require(PREFIX)).thenReturn(new PlatformObject(
                "lease-proof",
                PREFIX,
                ObjectType.DEVICE,
                "lease-proof",
                "",
                null
        ));
        ObjectEditLeaseService.EditLease stored = new ObjectEditLeaseService.EditLease(
                "id",
                PREFIX,
                "admin",
                Instant.now().plus(Duration.ofMinutes(5)),
                Instant.now()
        );
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any(Timestamp.class)))
                .thenReturn(List.of(stored));
        ObjectEditLeaseService service = new ObjectEditLeaseService(jdbcTemplate, objectManager);

        ObjectEditLeaseService.EditLease acquired = service.acquire(PREFIX, "admin", Duration.ofMinutes(5));

        assertEquals(PREFIX, acquired.pathPrefix());
        verify(jdbcTemplate, atLeastOnce()).update(contains("INSERT INTO object_edit_leases"), any(), eq(PREFIX), eq("admin"), any(), any());
    }
}
