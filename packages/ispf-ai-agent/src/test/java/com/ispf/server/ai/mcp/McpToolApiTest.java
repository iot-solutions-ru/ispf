package com.ispf.server.ai.mcp;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "mcp"})
class McpToolApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void initializedNotificationHasNoRpcResponseAndSessionRemainsUsable() throws Exception {
        String session = initializeSession();
        String notification = """
                {"jsonrpc":"2.0","method":"notifications/initialized","params":{}}
                """;
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .header(McpController.SESSION_HEADER, session)
                        .contentType(MediaType.APPLICATION_JSON).content(notification))
                .andExpect(status().isAccepted())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content().string(""));
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .header(McpController.SESSION_HEADER, session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[" + notification + ",{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].result.tools").isArray());
    }

    @Test
    void initializeReturnsServerInfoAndSessionId() throws Exception {
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.serverInfo.name").value("ispf-platform"))
                .andExpect(jsonPath("$.result.sessionId").isNotEmpty())
                .andExpect(header().exists(McpController.SESSION_HEADER));
    }

    @Test
    void toolsCallWithoutSessionReturnsJsonRpcError() throws Exception {
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": 3,
                                  "method": "tools/call",
                                  "params": {
                                    "name": "list_objects",
                                    "arguments": {"parent": "root.platform.devices", "lite": true}
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32001))
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("Mcp-Session-Id")));
    }

    @Test
    void toolsListIncludesPlatformTools() throws Exception {
        String sessionId = initializeSession();
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .header(McpController.SESSION_HEADER, sessionId)
                        .header("X-ISPF-Role", "admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.tools[?(@.name == 'mcp_create_agent_session')]").exists())
                .andExpect(jsonPath("$.result.tools[?(@.name == 'mcp_approve_mutate_plan')]").exists())
                .andExpect(jsonPath("$.result.tools[?(@.name == 'list_objects')]").exists())
                .andExpect(jsonPath("$.result.tools[?(@.name == 'search_context')]").exists())
                .andExpect(jsonPath("$.result.tools[?(@.name == 'list_objects')].inputSchema.properties.parent").exists())
                .andExpect(jsonPath("$.result.tools[?(@.name == 'create_object')].inputSchema.required").isArray())
                .andExpect(jsonPath("$.result.tools[?(@.name == 'create_object')].inputSchema.properties.type.enum").isArray());
    }

    @Test
    void toolsCallListObjects() throws Exception {
        String sessionId = initializeSession();
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .header(McpController.SESSION_HEADER, sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": 3,
                                  "method": "tools/call",
                                  "params": {
                                    "name": "list_objects",
                                    "arguments": {"parent": "root.platform.devices", "lite": true}
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].type").value("text"));
    }

    @Test
    void resourcesListIncludesContextPackSlices() throws Exception {
        String sessionId = initializeSession();
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .header(McpController.SESSION_HEADER, sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":4,"method":"resources/list","params":{}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resources[?(@.uri == 'contextpack://info')]").exists())
                .andExpect(jsonPath("$.result.resources[?(@.uri == 'contextpack://script-steps')]").exists());
    }

    @Test
    void resourcesReadInfoSlice() throws Exception {
        String sessionId = initializeSession();
        mockMvc.perform(post("/api/v1/ai/mcp")
                        .header(McpController.SESSION_HEADER, sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": 5,
                                  "method": "resources/read",
                                  "params": {"uri": "contextpack://info"}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.contents[0].mimeType").value("application/json"))
                .andExpect(jsonPath("$.result.contents[0].text").isNotEmpty());
    }

    private String initializeSession() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/ai/mcp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":0,"method":"initialize","params":{}}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        int start = body.indexOf("\"sessionId\":\"") + "\"sessionId\":\"".length();
        int end = body.indexOf('"', start);
        return body.substring(start, end);
    }
}
