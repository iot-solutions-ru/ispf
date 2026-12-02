package com.ispf.server.application.script;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Per-invoke JDBC for script SQL steps. {@link com.ispf.server.function.ScriptFunctionHandler}
 * sets the data-source template while {@link FunctionScriptEngine} runs select/exec steps.
 */
public final class FunctionScriptJdbcScope {

    private static final ThreadLocal<Scope> ACTIVE = new ThreadLocal<>();

    private FunctionScriptJdbcScope() {
    }

    public static JdbcTemplate activeOr(JdbcTemplate platformDefault) {
        Scope scoped = ACTIVE.get();
        return scoped != null ? scoped.jdbc() : platformDefault;
    }

    /** True while the active template is a connection to the platform database (an application schema). */
    public static boolean isPlatformDatabase() {
        Scope scoped = ACTIVE.get();
        return scoped != null && scoped.platformDatabase();
    }

    public static void run(JdbcTemplate jdbc, Runnable action) {
        run(new Scope(jdbc, false), action);
    }

    public static void runOnPlatformDatabase(JdbcTemplate jdbc, Runnable action) {
        run(new Scope(jdbc, true), action);
    }

    private static void run(Scope scope, Runnable action) {
        Scope previous = ACTIVE.get();
        ACTIVE.set(scope);
        try {
            action.run();
        } finally {
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
    }

    private record Scope(JdbcTemplate jdbc, boolean platformDatabase) {
    }
}
