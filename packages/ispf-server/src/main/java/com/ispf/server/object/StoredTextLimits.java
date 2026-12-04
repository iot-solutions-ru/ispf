package com.ispf.server.object;

/**
 * Widths of the columns that otherwise reject a write with a database error.
 * Path, display name, and template id are {@code object_nodes}. Variable name is
 * {@code object_variables.name}. A function name is stored in {@code object_config_audit.field}
 * (256) and also in {@code function_invoke_audit.function_name} and
 * {@code application_functions.function_name} (128); the tighter width is used.
 * <p>
 * {@link String#length()} counts UTF-16 code units, so a string that contains an emoji
 * can be rejected slightly before the column's character limit. That fails closed.
 */
final class StoredTextLimits {

    static final int OBJECT_PATH = 512;
    static final int DISPLAY_NAME = 256;
    static final int TEMPLATE_ID = 128;
    static final int VARIABLE_NAME = 128;
    static final int FUNCTION_NAME = 128;

    private StoredTextLimits() {
    }

    static void requireAtMost(String value, int max, String field) {
        if (value != null && value.length() > max) {
            throw new IllegalArgumentException(field + " must be at most " + max + " characters");
        }
    }
}
