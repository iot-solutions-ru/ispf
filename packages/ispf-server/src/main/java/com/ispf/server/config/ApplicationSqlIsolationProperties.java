package com.ispf.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Database confinement of application SQL ({@code ispf.applications.sql-isolation}).
 * <p>Migrations, seeds, SQL bindings, script functions and reports that run in an application schema use a
 * dedicated database login that owns only that schema. PostgreSQL and H2 support it; on PostgreSQL the platform
 * database user needs {@code CREATEROLE}.
 */
@ConfigurationProperties(prefix = "ispf.applications.sql-isolation")
public class ApplicationSqlIsolationProperties {

    public enum Mode {
        /**
         * Confine when the database supports it. When it cannot, application SQL is refused once a tenant exists;
         * a platform without tenants falls back to the platform connection and logs a warning.
         */
        AUTO,
        /** Always confine; refuse application SQL when the login cannot be prepared. */
        REQUIRED,
        /** Run application SQL on the platform connection. Single-tenant installations only. */
        OFF
    }

    private Mode mode = Mode.AUTO;

    /** Connections per application login and node. */
    private int maxPoolSize = 4;

    public Mode getMode() {
        return mode;
    }

    public void setMode(Mode mode) {
        this.mode = mode == null ? Mode.AUTO : mode;
    }

    public int getMaxPoolSize() {
        return maxPoolSize;
    }

    public void setMaxPoolSize(int maxPoolSize) {
        this.maxPoolSize = Math.max(1, maxPoolSize);
    }
}
