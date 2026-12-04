package com.ispf.server.object;

/**
 * Widths of the columns that otherwise reject a write with a database error.
 * Path and display name are {@code object_nodes}. Variable name is {@code object_variables.name}.
 * A function name is stored in {@code object_config_audit.field}.
 */
final class StoredTextLimits {

    static final int OBJECT_PATH = 512;
    static final int DISPLAY_NAME = 256;
    static final int VARIABLE_NAME = 128;
    static final int FUNCTION_NAME = 256;

    private StoredTextLimits() {
    }

    static void requireAtMost(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException(field + " must be at most " + max + " characters");
        }
    }
}
