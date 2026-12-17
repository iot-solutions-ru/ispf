package com.ispf.plugin.sim;

/**
 * Binary-heap event calendar keyed by (tick, priority, seq). Cancellation is lazy:
 * cancelled handles are skipped when polled. Handle flags are indexed by a recycled
 * slot (generation in the high 32 bits) so the arrays track peak concurrency, not the
 * number of events ever scheduled.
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

    /** Recycled slot ids. Generation lives in {@link #genBySlot}; 0 means the slot is free. */
    private int[] freeSlots = new int[64];
    private int freeTop;
    private int nextSlot = 1;
    private int[] genBySlot = new int[64];
    private int[] lastGen = new int[64];
    private boolean[] cancelledBySlot = new boolean[64];
    private int pendingCancels;

    /** Visible to tests: flag storage tracks peak slots, not total scheduled events. */
    int slotCapacity() {
        return genBySlot.length;
    }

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
        int slot = freeTop > 0 ? freeSlots[--freeTop] : nextSlot++;
        ensureSlot(slot);
        int gen = lastGen[slot] + 1;
        if (gen <= 0) {
            gen = 1;
        }
        genBySlot[slot] = gen;
        cancelledBySlot[slot] = false;
        long handle = ((long) gen << 32) | (slot & 0xffffffffL);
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
        int slot = slotOf(handle);
        int gen = genOf(handle);
        if (slot <= 0 || slot >= genBySlot.length || genBySlot[slot] != gen) {
            return;
        }
        if (!cancelledBySlot[slot]) {
            cancelledBySlot[slot] = true;
            pendingCancels++;
        }
    }

    public boolean isCancelled(long handle) {
        int slot = slotOf(handle);
        int gen = genOf(handle);
        return slot > 0 && slot < genBySlot.length && genBySlot[slot] == gen && cancelledBySlot[slot];
    }

    /**
     * Poll next non-cancelled event into {@code out}. Returns false if calendar empty.
     */
    public boolean poll(Event out) {
        while (size > 0) {
            long handle = handles[0];
            boolean wasCancelled = cancelled[0] || isCancelled(handle);
            if (wasCancelled) {
                retire(handle);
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
            retire(handle);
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
            boolean wasCancelled = cancelled[0] || isCancelled(handle);
            if (wasCancelled) {
                retire(handle);
                removeAt(0);
            } else {
                break;
            }
        }
    }

    private static int slotOf(long handle) {
        return (int) handle;
    }

    private static int genOf(long handle) {
        return (int) (handle >>> 32);
    }

    private void retire(long handle) {
        int slot = slotOf(handle);
        int gen = genOf(handle);
        if (slot <= 0 || slot >= genBySlot.length || genBySlot[slot] != gen) {
            return;
        }
        if (cancelledBySlot[slot]) {
            cancelledBySlot[slot] = false;
            pendingCancels = Math.max(0, pendingCancels - 1);
        }
        lastGen[slot] = gen;
        genBySlot[slot] = 0;
        if (freeTop >= freeSlots.length) {
            freeSlots = java.util.Arrays.copyOf(freeSlots, freeSlots.length << 1);
        }
        freeSlots[freeTop++] = slot;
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

    private void ensureSlot(int slot) {
        int need = slot + 1;
        if (need <= genBySlot.length) {
            return;
        }
        int n = genBySlot.length << 1;
        while (n < need) {
            n <<= 1;
        }
        genBySlot = java.util.Arrays.copyOf(genBySlot, n);
        lastGen = java.util.Arrays.copyOf(lastGen, n);
        cancelledBySlot = java.util.Arrays.copyOf(cancelledBySlot, n);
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
