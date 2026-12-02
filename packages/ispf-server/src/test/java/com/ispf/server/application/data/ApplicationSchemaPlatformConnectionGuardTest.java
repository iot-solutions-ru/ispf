package com.ispf.server.application.data;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Application logins own their schemas, so objects there (views, policies, functions) may be application code.
 * Platform code must reach those schemas through {@link ApplicationSqlSandbox}, never by switching a platform
 * connection into them.
 */
class ApplicationSchemaPlatformConnectionGuardTest {

    private static final Pattern SCHEMA_SWITCH =
            Pattern.compile("\\.(runInSchema|callInSchema|runInSchemaTransaction)\\s*\\(");

    /** Platform-connection callers that never get an application schema, or that only fall back without one. */
    private static final Set<String> ALLOWED = Set.of(
            "com/ispf/server/application/data/ApplicationSchemaSession.java",
            "com/ispf/server/application/data/ApplicationSqlSandbox.java",
            "com/ispf/server/datasource/DataSourceSqlSession.java",
            "com/ispf/server/tenant/TenantSchemaService.java"
    );

    @Test
    void onlyTheSandboxSwitchesPlatformConnectionsIntoApplicationSchemas() throws IOException {
        Path root = Path.of("src/main/java");
        assertThat(root).isDirectory();
        List<String> offenders;
        try (Stream<Path> files = Files.walk(root)) {
            offenders = files
                    .filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> !ALLOWED.contains(root.relativize(file).toString().replace('\\', '/')))
                    .filter(file -> {
                        try {
                            String source = Files.readString(file);
                            return source.contains("ApplicationSchemaSession") && SCHEMA_SWITCH.matcher(source).find();
                        } catch (IOException ex) {
                            throw new IllegalStateException(ex);
                        }
                    })
                    .map(file -> root.relativize(file).toString())
                    .toList();
        }
        assertThat(offenders).isEmpty();
    }
}
