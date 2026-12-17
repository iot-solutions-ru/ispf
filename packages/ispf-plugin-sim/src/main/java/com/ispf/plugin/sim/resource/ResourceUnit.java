package com.ispf.plugin.sim.resource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One named member of a resource pool: identity, placement, shift, bound crew, and attachments
 * (for example trailers on a tractor). Absent from a pool, the pool stays an anonymous capacity.
 */
public final class ResourceUnit {

    private final String id;
    private final String model;
    private final String type;
    private final double x;
    private final double y;
    private final String node;
    private final String shift;
    private final String crew;
    private final int attachmentCapacity;
    private final List<String> attachments;

    public ResourceUnit(
            String id,
            String model,
            String type,
            double x,
            double y,
            String node,
            String shift,
            String crew,
            int attachmentCapacity,
            List<String> attachments
    ) {
        this.id = id;
        this.model = model == null ? "" : model;
        this.type = type == null ? "" : type;
        this.x = x;
        this.y = y;
        this.node = node == null ? "" : node;
        this.shift = shift == null ? "" : shift;
        this.crew = crew == null ? "" : crew;
        this.attachmentCapacity = Math.max(0, attachmentCapacity);
        this.attachments = attachments == null ? List.of() : List.copyOf(attachments);
    }

    public static ResourceUnit fromMap(Map<String, Object> raw) {
        String id = String.valueOf(raw.get("id"));
        List<String> attachments = new ArrayList<>();
        Object att = raw.get("attachments");
        if (att instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !String.valueOf(item).isBlank()) {
                    attachments.add(String.valueOf(item));
                }
            }
        }
        int cap = raw.get("attachmentCapacity") instanceof Number n ? n.intValue() : attachments.size();
        return new ResourceUnit(
                id,
                text(raw.get("model")),
                text(raw.get("type")),
                raw.get("x") instanceof Number x ? x.doubleValue() : 0,
                raw.get("y") instanceof Number y ? y.doubleValue() : 0,
                text(raw.get("node")),
                text(raw.get("shift")),
                text(raw.get("crew")),
                cap,
                attachments
        );
    }

    private static String text(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    public String id() {
        return id;
    }

    public String model() {
        return model;
    }

    public String type() {
        return type;
    }

    public double x() {
        return x;
    }

    public double y() {
        return y;
    }

    public String node() {
        return node;
    }

    public String shift() {
        return shift;
    }

    public String crew() {
        return crew;
    }

    public int attachmentCapacity() {
        return attachmentCapacity;
    }

    public List<String> attachments() {
        return attachments;
    }
}
