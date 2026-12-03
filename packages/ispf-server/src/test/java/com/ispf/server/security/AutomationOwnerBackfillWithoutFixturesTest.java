package com.ispf.server.security;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.config.BootstrapProperties;
import com.ispf.server.object.AutomationOwnerBackfill;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.ClusterPlatformBootstrapService;
import com.ispf.server.spi.AuthorInvocationScope;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The V104 owner backfill is an upgrade task, not demo data: it must run on a normal install where
 * {@code ispf.bootstrap.fixtures-enabled} is false (the production default).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.bootstrap.fixtures-enabled=false",
        "ispf.test.isolation-key=automation-owner-backfill-no-fixtures"
})
class AutomationOwnerBackfillWithoutFixturesTest {

    private static final String TASK_ID = "v104-automation-owner-backfill";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private AutomationOwnerBackfill ownerBackfill;

    @Autowired
    private BootstrapProperties bootstrapProperties;

    @Autowired
    private ClusterPlatformBootstrapService cluster;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void backfillRunsAndClearsItsMarkerWhenFixturesAreDisabled() throws Exception {
        assertThat(bootstrapProperties.isFixturesEnabled()).isFalse();
        assertThat(cluster.shouldRunFixtureBootstrap()).isFalse();

        String admin = login();
        String scheduleId = "nofixtures_" + UUID.randomUUID().toString().substring(0, 8);
        mockMvc.perform(post("/api/v1/platform-schedules")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scheduleId": "%s",
                                  "displayName": "Legacy",
                                  "enabled": false,
                                  "intervalMs": 60000,
                                  "objectPath": "root.platform",
                                  "functionName": "run"
                                }
                                """.formatted(scheduleId)))
                .andExpect(status().isOk());
        String path = "root.platform.schedules." + scheduleId;
        Variable owner = objectManager.require(path).getVariable("owner").orElseThrow();
        objectManager.setSystemVariableValue(path, "owner", DataRecord.single(owner.schema(), Map.of("value", "")));
        assertThat(readOwner(path)).isEmpty();

        jdbcTemplate.update("DELETE FROM platform_upgrade_tasks WHERE task_id = ?", TASK_ID);
        jdbcTemplate.update("INSERT INTO platform_upgrade_tasks (task_id) VALUES (?)", TASK_ID);

        ownerBackfill.backfillOnce();

        assertThat(readOwner(path)).isEqualTo(AuthorInvocationScope.SYSTEM_OWNER);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM platform_upgrade_tasks WHERE task_id = ?", Integer.class, TASK_ID)).isZero();
    }

    private String readOwner(String path) {
        PlatformObject obj = objectManager.require(path);
        return obj.getVariable("owner")
                .flatMap(Variable::value)
                .map(r -> r.firstRow().get("value"))
                .map(Object::toString)
                .orElse(null);
    }

    private String login() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"username\": \"admin\", \"password\": \"admin\" }"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString()
                .replaceAll("(?s).*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }
}
