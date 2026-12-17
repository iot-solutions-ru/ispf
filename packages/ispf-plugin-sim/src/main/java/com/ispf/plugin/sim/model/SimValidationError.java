package com.ispf.plugin.sim.model;

import java.util.LinkedHashMap;
import java.util.Map;

public record SimValidationError(String code, String path, String hint, String docRef) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("path", path);
        m.put("hint", hint);
        m.put("docRef", docRef);
        return m;
    }
}
