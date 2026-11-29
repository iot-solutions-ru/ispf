package com.ispf.server.correlator;

import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectType;
import com.ispf.server.object.ObjectManager;

/**
 * Ensures the correlator target object and its source events exist so create/update validation can pass.
 */
final class CorrelatorTestEvents {

    private CorrelatorTestEvents() {
    }

    static void ensure(ObjectManager objectManager, String objectPath, String... eventNames) {
        if (objectPath == null || objectPath.isBlank() || eventNames == null) {
            return;
        }
        String path = objectPath.trim();
        ensureObject(objectManager, path);
        objectManager.tree().findByPath(path).ifPresent(node -> {
            for (String name : eventNames) {
                if (name == null || name.isBlank()) {
                    continue;
                }
                for (String part : name.split(",")) {
                    String event = part.trim();
                    if (!event.isEmpty() && !node.events().containsKey(event)) {
                        node.addEvent(new EventDescriptor(event, "", null, EventLevel.INFO));
                    }
                }
            }
        });
    }

    private static void ensureObject(ObjectManager objectManager, String path) {
        if (objectManager.tree().findByPath(path).isPresent()) {
            return;
        }
        int lastDot = path.lastIndexOf('.');
        if (lastDot <= 0) {
            return;
        }
        String parent = path.substring(0, lastDot);
        String name = path.substring(lastDot + 1);
        ensureObject(objectManager, parent);
        if (objectManager.tree().findByPath(path).isPresent()) {
            return;
        }
        ObjectType type = ObjectType.DEVICE;
        if ("devices".equals(name)) {
            type = ObjectType.DEVICES;
        } else if (parent.endsWith(".devices") || parent.contains(".devices.")) {
            type = ObjectType.DEVICE;
        } else if (parent.endsWith("singleton-blueprints") || name.endsWith("-hub-v1")) {
            type = ObjectType.BLUEPRINT;
        } else if ("root".equals(path) || "root.platform".equals(path) || "root.test".equals(path)) {
            type = ObjectType.PLATFORM;
        }
        objectManager.create(parent, name, type, name, "", null);
    }
}
