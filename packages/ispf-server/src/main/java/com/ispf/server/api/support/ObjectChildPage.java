package com.ispf.server.api.support;

import java.util.List;
import java.util.regex.Pattern;

/** Page and name-glob helpers for {@code GET /api/v1/objects}. */
public final class ObjectChildPage {

    public static final int MAX_LIMIT = 500;

    private ObjectChildPage() {
    }

    /**
     * A request that sends {@code namePattern} must send a pattern. Omitted stays unfiltered.
     * Whitespace is not a glob.
     */
    public static void requireNamePattern(String namePattern) {
        if (namePattern != null && namePattern.isBlank()) {
            throw new IllegalArgumentException("namePattern must not be blank");
        }
    }

    /**
     * A negative {@code limit} or {@code offset} is rejected. {@code offset} is checked even when
     * {@code limit} is omitted. A null {@code limit} is the full list; zero is an empty window.
     */
    public static void requireWindow(Integer offset, Integer limit) {
        if (offset != null && offset < 0) {
            throw new IllegalArgumentException("offset must not be negative");
        }
        if (limit != null && limit < 0) {
            throw new IllegalArgumentException("limit must not be negative");
        }
    }

    /**
     * Glob on the leaf of {@code path}. {@code *} and {@code ?} are wildcards; other characters are literal.
     * A blank pattern matches every name. {@code GET /api/v1/objects} rejects a blank
     * {@code namePattern} before filtering, via {@link #requireNamePattern}.
     */
    public static boolean leafMatches(String path, String pattern) {
        if (pattern == null || pattern.isBlank()) {
            return true;
        }
        return leafMatches(path, compileNameGlob(pattern));
    }

    /** Compile a name glob once per request before filtering many children. */
    public static Pattern compileNameGlob(String pattern) {
        StringBuilder regex = new StringBuilder("^");
        String trimmed = pattern.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '*') {
                regex.append(".*");
            } else if (c == '?') {
                regex.append('.');
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        regex.append('$');
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static boolean leafMatches(String path, Pattern compiled) {
        if (compiled == null) {
            return true;
        }
        String leaf = path == null ? "" : path;
        int dot = leaf.lastIndexOf('.');
        if (dot >= 0 && dot < leaf.length() - 1) {
            leaf = leaf.substring(dot + 1);
        }
        return compiled.matcher(leaf).matches();
    }

    /**
     * When {@code limit} is null the full list is returned.
     * A zero limit returns an empty list. A negative limit or offset is rejected,
     * including a negative offset when {@code limit} is omitted.
     */
    public static <T> List<T> slice(List<T> items, Integer offset, Integer limit) {
        requireWindow(offset, limit);
        if (limit == null) {
            return items;
        }
        if (limit == 0) {
            return List.of();
        }
        int safeLimit = Math.min(MAX_LIMIT, limit);
        int safeOffset = offset == null ? 0 : offset;
        if (safeOffset >= items.size()) {
            return List.of();
        }
        int to = Math.min(items.size(), safeOffset + safeLimit);
        return List.copyOf(items.subList(safeOffset, to));
    }
}
