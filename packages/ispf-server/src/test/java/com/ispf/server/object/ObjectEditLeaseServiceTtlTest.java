package com.ispf.server.object;

import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.ObjectTree;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ObjectEditLeaseServiceTtlTest {

    @Test
    void rejectsNonPositiveTtlBeforeInsert() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectEditLeaseService service = new ObjectEditLeaseService(jdbcTemplate, mock(ObjectManager.class));

        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class, () ->
                service.acquire("root.platform.devices.lease-proof", "admin", Duration.ofMinutes(0)));
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class, () ->
                service.acquire("root.platform.devices.lease-proof", "admin", Duration.ofMinutes(-1)));

        assertEquals("Edit lease ttl must be positive", zero.getMessage());
        assertEquals("Edit lease ttl must be positive", negative.getMessage());
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    void missingPrefixIsRejectedBeforeInsert() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        ObjectManager objectManager = mock(ObjectManager.class);
        when(objectManager.tree()).thenReturn(new ObjectTree());
        when(objectManager.require("root.platform.devices.missing"))
                .thenThrow(new ObjectNotFoundException("root.platform.devices.missing"));
        ObjectEditLeaseService service = new ObjectEditLeaseService(jdbcTemplate, objectManager);

        IllegalArgumentException missing = assertThrows(IllegalArgumentException.class, () ->
                service.acquire("root.platform.devices.missing", "admin", Duration.ofMinutes(5)));

        assertEquals("Unknown object: root.platform.devices.missing", missing.getMessage());
        verifyNoInteractions(jdbcTemplate);
    }
}
