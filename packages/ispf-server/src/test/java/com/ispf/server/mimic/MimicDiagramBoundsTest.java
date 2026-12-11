package com.ispf.server.mimic;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class MimicDiagramBoundsTest {

    private final com.ispf.server.object.ObjectManager objectManager =
            mock(com.ispf.server.object.ObjectManager.class);
    private final MimicService service = new MimicService(objectManager, null);

    @Test
    void nonPositiveCanvasAndElementSizeAreRejectedBeforeWrite() {
        assertRejected(
                "{\"width\":-5,\"height\":-9,\"elements\":[]}",
                "width must be positive"
        );
        assertRejected(
                "{\"width\":0,\"height\":0,\"elements\":[]}",
                "width must be positive"
        );
        assertRejected(
                "{\"width\":1600,\"height\":0,\"elements\":[]}",
                "height must be positive"
        );
        assertRejected(
                "{\"width\":1600,\"height\":900,\"elements\":[{\"x\":-4,\"y\":0,\"w\":10,\"h\":10}]}",
                "x must not be negative"
        );
        assertRejected(
                "{\"width\":1600,\"height\":900,\"elements\":[{\"x\":0,\"y\":-2,\"w\":10,\"h\":10}]}",
                "y must not be negative"
        );
        assertRejected(
                "{\"width\":1600,\"height\":900,\"elements\":[{\"x\":0,\"y\":0,\"w\":0,\"h\":0}]}",
                "w must be positive"
        );
    }

    @Test
    void nonNumericCanvasAndElementSizeAreRejected() {
        assertRejected(
                "{\"width\":\"wide\",\"height\":\"tall\",\"elements\":[]}",
                "width must be a number"
        );
        assertRejected(
                "{\"width\":1600,\"height\":900,\"elements\":[{\"x\":\"left\",\"y\":\"top\",\"w\":\"wide\",\"h\":\"tall\"}]}",
                "x must be a number"
        );
    }

    @Test
    void unreadableDiagramIsRejected() {
        assertRejected("{", "Invalid diagramJson string");
    }

    @Test
    void emptyCanvasIsAccepted() {
        assertDoesNotThrow(() -> service.requireDiagramJson(MimicLayouts.EMPTY_MIMIC));
    }

    private void assertRejected(String diagramJson, String message) {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.saveDiagram("root.platform.mimics.bounds", diagramJson)
        );
        assertEquals(message, ex.getMessage());
        verify(objectManager, never()).require("root.platform.mimics.bounds");
    }
}
