package com.ispf.plugin.sim;

import java.util.HashSet;
import java.util.Set;

/**
 * Binary-heap event calendar keyed by (tick, priority, seq). Cancellation is lazy:
 * cancelled handles are skipped when polled. Only handles still in the heap are tracked,
 * so cancel after poll is a no-op and cannot leak into {@code cancelledHandles}.
 */
public final class EventCalendar {

    public static final int DEFAULT_PRIORITY = 100;

    private long[] ticks = new long[64];
    private int[] priorities = new int[64];
    private long[] seqs = new long[64];
    private int[] kinds = new int[64];
    private int[] a0 = new int[64];
    private int[] a1 = new int[64];
    private long[] a2 = new long[64];
    private long[] handles = new long[64];
    private boolean[] cancelled = new boolean[64];

    private int size;
    private long nextSeq = 1L;
    private long nextHandle = 1L;

    /** Handles currently in the heap (scheduled, not yet polled). */
    private final Set<Long> liveHandles = new HashSet<>();
    /** Handles cancelled but not yet polled out of the heap. */
    private final Set<Long> cancelledHandles = new HashSet<>();

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    /** For tests: cancelled-handle set size (should not grow for already-polled handles). */
    int cancelledHandleCount() {
        return cancelledHandles.size();
    }

    public long schedule(long tick, int priority, int kind, int arg0, int arg1, long arg2) {
        ensureCapacity(size + 1);
        long handle = nextHandle++;
        int i = size++;
        ticks[i] = tick;
        priorities[i] = priority;
        seqs[i] = nextSeq++;
        kinds[i] = kind;
        a0[i] = arg0;
        a1[i] = arg1;
        a2[i] = arg2;
        handles[i] = handle;
        cancelled[i] = false;
        liveHandles.add(handle);
        siftUp(i);
        return handle;
    }

    public long schedule(long tick, int kind, int arg0) {
        return schedule(tick, DEFAULT_PRIORITY, kind, arg0, 0, 0L);
    }

    public long schedule(long tick, int kind, int arg0, int arg1, long arg2) {
        return schedule(tick, DEFAULT_PRIORITY, kind, arg0, arg1, arg2);
    }

    public void cancel(long handle) {
        // Only track cancels for events still in the heap — already-polled handles are ignored.
        if (handle > 0 && liveHandles.contains(handle)) {
            cancelledHandles.add(handle);
        }
    }

    public boolean isCancelled(long handle) {
        return handle > 0 && cancelledHandles.contains(handle);
    }

    /**
     * Poll next non-cancelled event into {@code out}. Returns false if calendar empty.
     */
    public boolean poll(Event out) {
        while (size > 0) {
            long handle = handles[0];
            if (cancelledHandles.remove(handle) || cancelled[0]) {
                liveHandles.remove(handle);
                removeAt(0);
                continue;
            }
            out.tick = ticks[0];
            out.priority = priorities[0];
            out.seq = seqs[0];
            out.kind = kinds[0];
            out.arg0 = a0[0];
            out.arg1 = a1[0];
            out.arg2 = a2[0];
            out.handle = handle;
            liveHandles.remove(handle);
            removeAt(0);
            return true;
        }
        return false;
    }

    public long peekTick() {
        compactCancelledHead();
        return size == 0 ? Long.MAX_VALUE : ticks[0];
    }

    private void compactCancelledHead() {
        while (size > 0) {
            long handle = handles[0];
            if (cancelledHandles.remove(handle) || cancelled[0]) {
                liveHandles.remove(handle);
                removeAt(0);
            } else {
                break;
            }
        }
    }

    private void removeAt(int i) {
        int last = --size;
        if (i == last) {
            return;
        }
        swap(i, last);
        siftDown(i);
        siftUp(i);
    }

    private void siftUp(int i) {
        while (i > 0) {
            int p = (i - 1) >>> 1;
            if (compare(i, p) >= 0) {
                break;
            }
            swap(i, p);
            i = p;
        }
    }

    private void siftDown(int i) {
        while (true) {
            int left = (i << 1) + 1;
            if (left >= size) {
                break;
            }
            int right = left + 1;
            int best = left;
            if (right < size && compare(right, left) < 0) {
                best = right;
            }
            if (compare(i, best) <= 0) {
                break;
            }
            swap(i, best);
            i = best;
        }
    }

    private int compare(int i, int j) {
        int c = Long.compare(ticks[i], ticks[j]);
        if (c != 0) {
            return c;
        }
        c = Integer.compare(priorities[i], priorities[j]);
        if (c != 0) {
            return c;
        }
        return Long.compare(seqs[i], seqs[j]);
    }

    private void swap(int i, int j) {
        long t = ticks[i]; ticks[i] = ticks[j]; ticks[j] = t;
        int p = priorities[i]; priorities[i] = priorities[j]; priorities[j] = p;
        long s = seqs[i]; seqs[i] = seqs[j]; seqs[j] = s;
        int k = kinds[i]; kinds[i] = kinds[j]; kinds[j] = k;
        int x = a0[i]; a0[i] = a0[j]; a0[j] = x;
        x = a1[i]; a1[i] = a1[j]; a1[j] = x;
        long y = a2[i]; a2[i] = a2[j]; a2[j] = y;
        long h = handles[i]; handles[i] = handles[j]; handles[j] = h;
        boolean b = cancelled[i]; cancelled[i] = cancelled[j]; cancelled[j] = b;
    }

    private void ensureCapacity(int need) {
        if (need <= ticks.length) {
            return;
        }
        int n = ticks.length << 1;
        while (n < need) {
            n <<= 1;
        }
        ticks = java.util.Arrays.copyOf(ticks, n);
        priorities = java.util.Arrays.copyOf(priorities, n);
        seqs = java.util.Arrays.copyOf(seqs, n);
        kinds = java.util.Arrays.copyOf(kinds, n);
        a0 = java.util.Arrays.copyOf(a0, n);
        a1 = java.util.Arrays.copyOf(a1, n);
        a2 = java.util.Arrays.copyOf(a2, n);
        handles = java.util.Arrays.copyOf(handles, n);
        cancelled = java.util.Arrays.copyOf(cancelled, n);
    }

    /** Mutable event slot reused by the engine. */
    public static final class Event {
        public long tick;
        public int priority;
        public long seq;
        public int kind;
        public int arg0;
        public int arg1;
        public long arg2;
        public long handle;
    }
}
