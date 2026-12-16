package com.ispf.plugin.sim;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EventCalendarTest {

    @Test
    void ordersByTickThenPriorityThenSeq() {
        EventCalendar cal = new EventCalendar();
        long h1 = cal.schedule(10, 5, 1, 0, 0, 0);
        long h2 = cal.schedule(5, 1, 2, 0, 0, 0);
        long h3 = cal.schedule(5, 1, 3, 0, 0, 0);
        assertThat(h1).isPositive();
        EventCalendar.Event ev = new EventCalendar.Event();
        assertThat(cal.poll(ev)).isTrue();
        assertThat(ev.tick).isEqualTo(5);
        assertThat(ev.kind).isEqualTo(2);
        assertThat(cal.poll(ev)).isTrue();
        assertThat(ev.kind).isEqualTo(3);
        assertThat(cal.poll(ev)).isTrue();
        assertThat(ev.tick).isEqualTo(10);
    }

    @Test
    void lazyCancelSkipsEvent() {
        EventCalendar cal = new EventCalendar();
        long h = cal.schedule(1, EventKinds.ARRIVAL, 0);
        cal.schedule(2, EventKinds.ARRIVAL, 1);
        cal.cancel(h);
        EventCalendar.Event ev = new EventCalendar.Event();
        assertThat(cal.poll(ev)).isTrue();
        assertThat(ev.arg0).isEqualTo(1);
        assertThat(cal.poll(ev)).isFalse();
    }

    @Test
    void cancelAfterPollDoesNotRetainHandle() {
        EventCalendar cal = new EventCalendar();
        long h = cal.schedule(1, EventKinds.ARRIVAL, 0);
        EventCalendar.Event ev = new EventCalendar.Event();
        assertThat(cal.poll(ev)).isTrue();
        cal.cancel(h);
        assertThat(cal.cancelledHandleCount()).isZero();
        cal.cancel(999_999L); // never scheduled
        assertThat(cal.cancelledHandleCount()).isZero();
    }
}
