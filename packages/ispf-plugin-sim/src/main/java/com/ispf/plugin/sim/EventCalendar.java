package com.ispf.plugin.sim;

/**
 * Binary-heap event calendar keyed by (tick, priority, seq). Cancellation is lazy:
 * cancelled handles are skipped when polled. Handles are unique and monotonic, so a
 * dense {@code cancelledByHandle} bit array avoids boxing {@link Long} into HashSets
 * on the hot path (schedule/poll).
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

    /** Dense flags by handle id (1..nextHandle-1) — no Long boxing on the hot path. */
    private boolean[] liveByHandle = new boolean[64];
    private boolean[] cancelledByHandle = new boolean[64];
    private int pendingCancels;

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    /** For tests: outstanding cancel marks not yet polled out. */
    int cancelledHandleCount() {
        return pendingCancels;
    }

    public long schedule(long tick, int priority, int kind, int arg0, int arg1, long arg2) {
        ensureCapacity(size + 1);
        long handle = nextHandle++;
        ensureHandleCapacity(handle);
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
        liveByHandle[(int) handle] = true;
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
        // Only live (still-in-heap) handles can be cancelled — matches prior liveHandles set semantics.
        if (handle <= 0 || handle >= nextHandle) {
            return;
        }
        int idx = (int) handle;
        if (liveByHandle[idx] && !cancelledByHandle[idx]) {
            cancelledByHandle[idx] = true;
            pendingCancels++;
        }
    }

    public boolean isCancelled(long handle) {
        return handle > 0 && handle < cancelledByHandle.length && cancelledByHandle[(int) handle];
    }

    /**
     * Poll next non-cancelled event into {@code out}. Returns false if calendar empty.
     */
    public boolean poll(Event out) {
        while (size > 0) {
            long handle = handles[0];
            int h = (int) handle;
            boolean wasCancelled = cancelled[0] || (h < cancelledByHandle.length && cancelledByHandle[h]);
            if (wasCancelled) {
                clearHandleFlags(h);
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
            clearHandleFlags(h);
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
            int h = (int) handle;
            boolean wasCancelled = cancelled[0] || (h < cancelledByHandle.length && cancelledByHandle[h]);
            if (wasCancelled) {
                clearHandleFlags(h);
                removeAt(0);
            } else {
                break;
            }
        }
    }

    private void clearHandleFlags(int h) {
        if (h < liveByHandle.length) {
            liveByHandle[h] = false;
        }
        if (h < cancelledByHandle.length && cancelledByHandle[h]) {
            cancelledByHandle[h] = false;
            pendingCancels = Math.max(0, pendingCancels - 1);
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

    private void ensureHandleCapacity(long handle) {
        int need = (int) handle + 1;
        if (need <= cancelledByHandle.length && need <= liveByHandle.length) {
            return;
        }
        int n = Math.max(cancelledByHandle.length, liveByHandle.length) << 1;
        while (n < need) {
            n <<= 1;
        }
        cancelledByHandle = java.util.Arrays.copyOf(cancelledByHandle, n);
        liveByHandle = java.util.Arrays.copyOf(liveByHandle, n);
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
