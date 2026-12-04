package com.ispf.server.platform.time;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.PlatformObject;
import com.ispf.core.object.Variable;
import com.ispf.server.object.ObjectManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Resolves effective IANA timezone for an object path (device → parent folder → UTC).
 * A stored id that is not IANA is ignored here, with a warning, so internal callers keep
 * running. {@link #resolveRequested(String)} is the strict form for a caller that asked
 * for the zone and should fail instead of substituting UTC.
 */
@Service
public class PlatformTimeZoneResolver {

    private static final Logger log = LoggerFactory.getLogger(PlatformTimeZoneResolver.class);

    private final ObjectManager objectManager;

    public PlatformTimeZoneResolver(ObjectManager objectManager) {
        this.objectManager = objectManager;
    }

    public String resolve(String objectPath) {
        return resolve(objectPath, false);
    }

    /**
     * Same walk as {@link #resolve(String)}, but an invalid stored zone is an error.
     * Used by {@code GET /api/v1/platform/timezone/resolve}.
     */
    public String resolveRequested(String objectPath) {
        return resolve(objectPath, true);
    }

    private String resolve(String objectPath, boolean strict) {
        if (objectPath == null || objectPath.isBlank()) {
            return PlatformTimeZones.DEFAULT;
        }
        String path = objectPath.trim();
        while (!path.isEmpty()) {
            Optional<StoredZone> zone = readTimeZoneVariable(path);
            if (zone.isPresent()) {
                StoredZone stored = zone.get();
                if (stored.invalid()) {
                    if (strict) {
                        throw new IllegalArgumentException("Invalid IANA timeZone: " + stored.raw());
                    }
                    log.warn(
                            "Ignoring invalid stored timeZone '{}' on {}; resolution continues toward UTC",
                            stored.raw(),
                            path
                    );
                } else {
                    return stored.id();
                }
            }
            int lastDot = path.lastIndexOf('.');
            if (lastDot <= 0) {
                break;
            }
            path = path.substring(0, lastDot);
        }
        return PlatformTimeZones.DEFAULT;
    }

    private Optional<StoredZone> readTimeZoneVariable(String path) {
        if (objectManager.tree().findByPath(path).isEmpty()) {
            return Optional.empty();
        }
        PlatformObject node = objectManager.require(path);
        Optional<Variable> variable = node.getVariable("timeZone");
        if (variable.isEmpty() || variable.get().value().isEmpty()) {
            return Optional.empty();
        }
        DataRecord record = variable.get().value().get();
        if (record.rowCount() == 0) {
            return Optional.empty();
        }
        Object raw = record.firstRow().get("value");
        if (raw == null) {
            return Optional.empty();
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new StoredZone(PlatformTimeZones.normalize(text), text, false));
        } catch (IllegalArgumentException ex) {
            return Optional.of(new StoredZone(null, text, true));
        }
    }

    private record StoredZone(String id, String raw, boolean invalid) {
    }
}
