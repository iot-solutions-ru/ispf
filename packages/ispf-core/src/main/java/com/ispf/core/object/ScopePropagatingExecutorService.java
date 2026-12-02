package com.ispf.core.object;

import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Executor decorator that runs every submitted task under the {@link ObjectTreeTenantContext.Scope} of the
 * submitting thread, and restores the worker thread's previous scope afterwards.
 */
public final class ScopePropagatingExecutorService extends AbstractExecutorService {

    private final ExecutorService delegate;

    public ScopePropagatingExecutorService(ExecutorService delegate) {
        this.delegate = java.util.Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public void execute(Runnable command) {
        delegate.execute(ObjectTreeTenantContext.wrap(command));
    }

    @Override
    public void shutdown() {
        delegate.shutdown();
    }

    @Override
    public List<Runnable> shutdownNow() {
        return delegate.shutdownNow();
    }

    @Override
    public boolean isShutdown() {
        return delegate.isShutdown();
    }

    @Override
    public boolean isTerminated() {
        return delegate.isTerminated();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return delegate.awaitTermination(timeout, unit);
    }
}
