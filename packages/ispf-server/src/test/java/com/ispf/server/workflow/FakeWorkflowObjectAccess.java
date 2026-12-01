package com.ispf.server.workflow;

import com.ispf.core.model.DataRecord;
import com.ispf.core.object.ObjectNotFoundException;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.spi.WorkflowObjectAccess;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/** In-memory {@link WorkflowObjectAccess} for workflow tests; writes go straight to the node's variables. */
final class FakeWorkflowObjectAccess implements WorkflowObjectAccess {

    final Map<String, PlatformObject> nodes = new LinkedHashMap<>();
    final AtomicInteger allCalls = new AtomicInteger();
    volatile long allDelayMs;
    volatile boolean scanFails;

    @Override
    public boolean isInitialized() {
        return true;
    }

    @Override
    public List<PlatformObject> all() {
        allCalls.incrementAndGet();
        if (scanFails) {
            throw new IllegalStateException("tree scan failed");
        }
        if (allDelayMs > 0) {
            try {
                Thread.sleep(allDelayMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        synchronized (nodes) {
            return new ArrayList<>(nodes.values());
        }
    }

    @Override
    public Optional<PlatformObject> findByPath(String path) {
        return Optional.ofNullable(nodes.get(path));
    }

    @Override
    public PlatformObject require(String path) {
        PlatformObject node = nodes.get(path);
        if (node == null) {
            throw new ObjectNotFoundException(path);
        }
        return node;
    }

    @Override
    public List<PlatformObject> childrenOf(String path) {
        return List.of();
    }

    @Override
    public void setVariableValue(String path, String name, DataRecord value) {
        require(path).setVariableValue(name, value);
    }

    @Override
    public void persistNodeTree(String path) {
    }

    @Override
    public void ensureWorkflowStructure(String path) {
    }
}
