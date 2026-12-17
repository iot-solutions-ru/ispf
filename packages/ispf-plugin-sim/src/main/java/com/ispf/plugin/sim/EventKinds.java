package com.ispf.plugin.sim;

/** Event kind codes for the DES calendar. */
public final class EventKinds {
    public static final int ARRIVAL = 1;
    public static final int DEPARTURE = 2;
    public static final int END_DELAY = 3;
    public static final int END_SERVICE = 4;
    public static final int RELEASE_WAIT = 5;
    public static final int TIMEOUT = 6;
    public static final int MOVE_ARRIVE = 7;
    public static final int RESOURCE_TASK_DONE = 8;
    public static final int HOLD_CHECK = 9;
    public static final int SIGNAL = 10;
    /** Wake when a resource-bound shift calendar reopens; distinct from Hold/weather HOLD_CHECK. */
    public static final int RESOURCE_CALENDAR_WAKE = 11;
    /** Partial Batch/Transporter flush when {@code batchTimeoutMinutes} elapses before the batch fills. */
    public static final int BATCH_TIMEOUT = 12;
    /** Next labeled shift window. Wakes pools whose units are filtered by shift. */
    public static final int SHIFT_BOUNDARY = 13;
    /** Advance zone weather and wake Hold/Gate waiters. Scheduled even when the calendar is otherwise idle. */
    public static final int WEATHER_STEP = 14;
    private EventKinds() {}
}
