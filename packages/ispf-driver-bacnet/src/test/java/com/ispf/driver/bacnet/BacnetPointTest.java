package com.ispf.driver.bacnet;

import com.ispf.driver.DriverException;
import com.ispf.driver.bacnet.codec.BacnetPropertyIdentifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BacnetPointTest {

    @Test
    void parsesAnalogValuePresentValueMapping() throws DriverException {
        BacnetPoint point = BacnetPoint.parse("analog-value:1:present-value");
        assertEquals(1, point.instance());
        assertEquals(BacnetPropertyIdentifier.PRESENT_VALUE, point.property());
    }

    @Test
    void parsesDesigoPointMappings() throws DriverException {
        BacnetPoint output = BacnetPoint.parse("binary-output:4:present-value");
        assertEquals(4, output.instance());
        BacnetPoint state = BacnetPoint.parse("msv:7:present-value");
        assertEquals(7, state.instance());
        BacnetPoint reliability = BacnetPoint.parse("analog-input:62:reliability");
        assertEquals(BacnetPropertyIdentifier.RELIABILITY, reliability.property());
    }

    @Test
    void rejectsShortMapping() {
        assertThrows(DriverException.class, () -> BacnetPoint.parse("analog-value:1"));
    }
}
