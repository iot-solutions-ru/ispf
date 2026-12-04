package com.ispf.server.application.schedule;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "ispf.security.rbac-enabled=true",
        "ispf.security.token-auth-enabled=true",
        "ispf.test.isolation-key=script-caller-api"
})
class ScriptCallerApiTest {

    private static final DataSchema STRING_SCHEMA = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .build();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private PlatformSchedulerService schedulerService;

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void callerIsTheSignedInUserNotTheInputOrTheRunAsOwner() throws Exception {
        String admin = login("admin", "admin");
        createUser(admin, "analyst", "operator");
        String analyst = login("analyst", "Password123!");
        String path = device("caller-dev");
        String plain = "plainWho_" + suffix();
        String elevated = "elevatedWho_" + suffix();

        saveScript(admin, path, plain, false, whoScript());
        saveScript(admin, path, elevated, true, elevatedScript(path, plain));

        mockMvc.perform(post("/api/v1/objects/by-path/functions/invoke")
                        .header("Authorization", "Bearer " + analyst)
                        .param("path", path)
                        .param("name", elevated)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"rows":[{"actor":"spoof","caller":"spoof"}]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].username").value("analyst"))
                .andExpect(jsonPath("$.rows[0].nested").value("analyst"))
                .andExpect(jsonPath("$.rows[0].authenticated").value(true))
                .andExpect(jsonPath("$.rows[0].actor").value("spoof"));
    }

    @Test
    void scheduleTickHasNoSignedInCaller() throws Exception {
        String admin = login("admin", "admin");
        String path = device("sched-dev");
        objectManager.createVariable(path, "callerUser", STRING_SCHEMA, true, true,
                DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", "unset")), false, null);
        objectManager.createVariable(path, "callerAuth", STRING_SCHEMA, true, true,
                DataRecord.single(STRING_SCHEMA, java.util.Map.of("value", "unset")), false, null);
        String function = "noteCaller_" + suffix();
        saveScript(admin, path, function, false, noteScript());

        String scheduleId = "caller_sched_" + suffix();
        mockMvc.perform(post("/api/v1/platform-schedules")
                        .header("Authorization", "Bearer " + admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "scheduleId": "%s",
                                  "displayName": "Caller schedule",
                                  "enabled": true,
                                  "intervalMs": 1000,
                                  "objectPath": "%s",
                                  "functionName": "%s"
                                }
                                """.formatted(scheduleId, path, function)))
                .andExpect(status().isOk());

        SecurityContextHolder.clearContext();
        schedulerService.tickSchedules();

        String schedulePath = "root.platform.schedules." + scheduleId;
        assertThat(read(schedulePath, "lastError")).isIn(null, "");
        assertThat(read(path, "callerUser")).isEmpty();
        assertThat(read(path, "callerAuth")).isEqualTo("false");
    }

    private String device(String prefix) {
        String name = prefix + "-" + suffix();
        objectManager.create("root.platform.devices", name, ObjectType.DEVICE, name, "", null);
        return "root.platform.devices." + name;
    }

    private void saveScript(String token, String path, String name, boolean runAs, String body) throws Exception {
        mockMvc.perform(put("/api/v1/objects/by-path/functions")
                        .header("Authorization", "Bearer " + token)
                        .param("path", path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "name": "%s",
                                  "description": "caller",
                                  "sourceType": "script",
                                  "sourceBody": %s,
                                  "runAs": %s,
                                  "invokeRoles": ["operator", "admin"],
                                  "inputSchema": {
                                    "name": "in",
                                    "fields": [
                                      {"name": "actor", "type": "STRING", "nullable": true},
                                      {"name": "caller", "type": "STRING", "nullable": true}
                                    ]
                                  },
                                  "outputSchema": {
                                    "name": "out",
                                    "fields": [
                                      {"name": "username", "type": "STRING"},
                                      {"name": "nested", "type": "STRING"},
                                      {"name": "authenticated", "type": "BOOLEAN"},
                                      {"name": "actor", "type": "STRING"}
                                    ]
                                  }
                                }
                                """.formatted(name, jsonQuote(body), runAs)))
                .andExpect(status().isOk());
    }

    private static String whoScript() {
        return """
                {"steps":[
                  {"type":"return","fields":{
                    "username":"${caller.username}",
                    "authenticated":"${caller.authenticated}",
                    "actor":"${input.actor}",
                    "nested":""
                  }}
                ]}
                """;
    }

    private static String elevatedScript(String path, String plain) {
        return """
                {"steps":[
                  {"type":"invoke_function","var":"sub","objectPath":"%s","functionName":"%s",
                    "input":{"actor":"${input.actor}","caller":"${input.caller}"}},
                  {"type":"return","fields":{
                    "username":"${caller.username}",
                    "nested":"${sub.username}",
                    "authenticated":"${caller.authenticated}",
                    "actor":"${input.actor}"
                  }}
                ]}
                """.formatted(path, plain);
    }

    private static String noteScript() {
        return """
                {"steps":[
                  {"type":"setVar","var":"who","value":"${caller.username}"},
                  {"type":"setVar","var":"auth","value":"false"},
                  {"type":"when","var":"caller.authenticated","equals":"true","then":[
                    {"type":"setVar","var":"auth","value":"true"}
                  ]},
                  {"type":"writeVariable","objectPath":"self","variable":"callerUser","fields":{"value":"${who}"}},
                  {"type":"writeVariable","objectPath":"self","variable":"callerAuth","fields":{"value":"${auth}"}},
                  {"type":"return","fields":{"username":"${caller.username}","authenticated":"${caller.authenticated}","nested":"","actor":""}}
                ]}
                """;
    }

    private void createUser(String adminToken, String username, String role) throws Exception {
        mockMvc.perform(post("/api/v1/security/users")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "%s",
                                  "password": "Password123!",
                                  "displayName": "Analyst",
                                  "roles": ["%s"],
                                  "enabled": true
                                }
                                """.formatted(username, role)))
                .andExpect(status().isOk());
    }

    private String read(String path, String name) {
        PlatformObject object = objectManager.tree().findByPath(path).orElse(null);
        if (object == null) {
            return null;
        }
        return object.getVariable(name)
                .flatMap(Variable::value)
                .map(record -> record.firstRow().get("value"))
                .map(value -> value == null ? "" : String.valueOf(value))
                .orElse(null);
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"%s"}
                                """.formatted(username, password)))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        return body.replaceAll("(?s).*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
    }

    private static String jsonQuote(String raw) {
        return "\"" + raw
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "") + "\"";
    }

    private static String suffix() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }
}
