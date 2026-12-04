package com.ispf.server.application.script;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.server.function.FunctionInvocationScope;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.SourceTaggedAuthenticationToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ScriptCallerTest {

    private static final DataSchema OUT = DataSchema.builder("out")
            .field("username", FieldType.STRING)
            .field("authenticated", FieldType.BOOLEAN)
            .field("actor", FieldType.STRING)
            .field("inputCaller", FieldType.STRING)
            .build();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void signedInCallerIgnoresInputAndRunAsUsesTheOrigin() {
        UsernamePasswordAuthenticationToken analyst = new SourceTaggedAuthenticationToken(
                SourceTaggedAuthenticationToken.Source.SESSION_TOKEN,
                "analyst",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_operator"))
        );
        UsernamePasswordAuthenticationToken elevated = new UsernamePasswordAuthenticationToken(
                "admin",
                AuthorPrincipalResolver.RUN_AS_CREDENTIAL,
                List.of(new SimpleGrantedAuthority("ROLE_admin"))
        );
        SecurityContextHolder.getContext().setAuthentication(elevated);

        Map<String, Object> seen = FunctionInvocationScope.callRunAs(
                elevated,
                analyst,
                "admin",
                "root.device",
                "who",
                () -> ScriptCaller.current()
        );

        assertThat(seen).containsEntry("username", "analyst");
        assertThat(seen).containsEntry("authenticated", true);
        assertThat(seen.get("roles")).isEqualTo(List.of("operator"));
    }

    @Test
    void authorScopeAndSystemPrincipalsAreNotSignedIn() {
        UsernamePasswordAuthenticationToken author = new UsernamePasswordAuthenticationToken(
                "admin",
                AuthorPrincipalResolver.AUTHOR_SCOPE_CREDENTIAL,
                List.of(new SimpleGrantedAuthority("ROLE_admin"))
        );
        assertThat(ScriptCaller.describe(author))
                .containsEntry("username", "")
                .containsEntry("authenticated", false);
        assertThat(ScriptCaller.describe(null)).containsEntry("authenticated", false);
    }

    @Test
    void engineDoesNotLetInputReplaceCaller() {
        UsernamePasswordAuthenticationToken analyst = new SourceTaggedAuthenticationToken(
                SourceTaggedAuthenticationToken.Source.SESSION_TOKEN,
                "analyst",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_operator"))
        );
        SecurityContextHolder.getContext().setAuthentication(analyst);
        FunctionScriptEngine engine = new FunctionScriptEngine(null, new ObjectMapper(), null, null);
        String body = """
                {"steps":[{"type":"return","fields":{
                  "username":"${caller.username}",
                  "authenticated":"${caller.authenticated}",
                  "actor":"${input.actor}",
                  "inputCaller":"${input.caller}"
                }}]}
                """;
        DataSchema inputSchema = DataSchema.builder("in")
                .field("actor", FieldType.STRING)
                .field("caller", FieldType.STRING)
                .build();
        DataRecord input = DataRecord.single(inputSchema, Map.of("actor", "admin", "caller", "admin"));

        DataRecord output = engine.execute(body, input, OUT, null);

        assertThat(output.firstRow())
                .containsEntry("username", "analyst")
                .containsEntry("authenticated", true)
                .containsEntry("actor", "admin")
                .containsEntry("inputCaller", "admin");
    }

    @Test
    void validatorAcceptsCallerAsABuiltinVariable() {
        assertThat(FunctionScriptValidator.isBuiltinScriptVariable("caller")).isTrue();
        assertThat(FunctionScriptValidator.isBuiltinScriptVariable("input")).isTrue();
        assertThat(FunctionScriptValidator.isBuiltinScriptVariable("actor")).isFalse();
        new FunctionScriptValidator(new ObjectMapper()).validate("""
                {"steps":[
                  {"type":"setVar","var":"who","value":"${caller.username}"},
                  {"type":"return","fields":{"username":"${who}","ok":true}}
                ]}
                """);
    }
}
