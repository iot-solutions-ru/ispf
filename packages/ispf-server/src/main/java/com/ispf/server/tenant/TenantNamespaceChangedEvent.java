package com.ispf.server.tenant;

/** A {@code root.tenant.*} node changed on this node or was replicated from another cluster node. */
public record TenantNamespaceChangedEvent(String path) {
}
