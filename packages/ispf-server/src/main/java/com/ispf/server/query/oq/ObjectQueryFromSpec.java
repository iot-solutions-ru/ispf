package com.ispf.server.query.oq;

import java.util.Set;

public record ObjectQueryFromSpec(
        String alias,
        String sourcePathPattern,
        Set<String> objectTypes,
        String filter,
        ObjectQueryExpandSpec expand,
        /** Optional INSTANCE/blueprint template id; null/blank = any template. */
        String templateId
) {
    public ObjectQueryFromSpec(
            String alias,
            String sourcePathPattern,
            Set<String> objectTypes,
            String filter,
            ObjectQueryExpandSpec expand
    ) {
        this(alias, sourcePathPattern, objectTypes, filter, expand, null);
    }

    public String aliasOrDefault() {
        return alias != null && !alias.isBlank() ? alias : "row";
    }
}
