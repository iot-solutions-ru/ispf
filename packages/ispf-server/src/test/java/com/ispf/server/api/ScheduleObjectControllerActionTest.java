package com.ispf.server.api;

import com.ispf.server.schedule.ScheduleObjectService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ScheduleObjectControllerActionTest {

    @Mock
    private ScheduleObjectService scheduleObjectService;

    private ScheduleObjectController controller;

    @BeforeEach
    void setUp() {
        controller = new ScheduleObjectController(scheduleObjectService);
    }

    @Test
    void replaceActionStoresThePairInOneCall() {
        String path = "root.platform.schedules.job";
        String json = "{\"objectPath\":\"root.platform.devices.demo\",\"pointId\":\"cmd\",\"fields\":{\"command\":\"show\"}}";
        ScheduleObjectService.ScheduleView view = new ScheduleObjectService.ScheduleView(
                path, "job", "job", "", true, 60_000L, "", "UTC",
                "write_point", "", "", json, null, null
        );
        when(scheduleObjectService.getByPath(path)).thenReturn(view);

        controller.replaceAction(
                path,
                new ScheduleObjectController.ReplaceScheduleActionRequest("write_point", json),
                null,
                HttpHeaders.EMPTY
        );

        verify(scheduleObjectService).storeActionPair(path, "write_point", json);
        verify(scheduleObjectService).getByPath(path);
    }
}
