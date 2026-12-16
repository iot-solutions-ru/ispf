package com.ispf.driver.bacnet;

import com.ispf.driver.bacnet.codec.BacnetEngineeringUnit;
import com.ispf.driver.bacnet.codec.BacnetObjectType;
import com.ispf.driver.bacnet.codec.BacnetPropertyIdentifier;
import com.ispf.driver.bacnet.codec.BacnetValue;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Formats BACnet property values for ISPF variable payloads (BL-81).
 */
final class BacnetValueDecoder {

    private BacnetValueDecoder() {
    }

    static String formatValue(BacnetValue rawValue, BacnetPoint point, Charset characterSet5) {
        if (rawValue == null) {
            return "";
        }
        if (rawValue instanceof BacnetValue.RealValue real) {
            return trimFloat(real.value());
        }
        if (rawValue instanceof BacnetValue.BinaryValue binary) {
            return binary.active() ? "active" : "inactive";
        }
        if (rawValue instanceof BacnetValue.CharacterStringValue text) {
            return characterString(text, characterSet5);
        }
        if (rawValue instanceof BacnetValue.EnumeratedValue enumerated) {
            return formatEnumerated(enumerated.value(), point);
        }
        if (rawValue instanceof BacnetValue.UnsignedValue state) {
            if (point.property() == BacnetPropertyIdentifier.RELIABILITY) {
                return reliabilityName(state.value());
            }
            return Integer.toString(state.value());
        }
        return rawValue.toString();
    }

    static String characterString(BacnetValue.CharacterStringValue text, Charset characterSet5) {
        Charset charset = switch (text.encoding()) {
            case 0 -> StandardCharsets.US_ASCII;
            case 4 -> StandardCharsets.UTF_16BE;
            case 5 -> characterSet5 == null ? StandardCharsets.ISO_8859_1 : characterSet5;
            default -> StandardCharsets.ISO_8859_1;
        };
        return new String(text.octets(), charset);
    }

    static String engineeringUnit(int id) {
        BacnetEngineeringUnit unit = BacnetEngineeringUnit.fromId(id);
        if (unit == null) {
            return Integer.toString(id);
        }
        return BacnetEngineeringUnits.toHaystackUnit(unit);
    }

    static String reliabilityName(int id) {
        return switch (id) {
            case 0 -> "no-fault-detected";
            case 1 -> "no-sensor";
            case 2 -> "over-range";
            case 3 -> "under-range";
            case 4 -> "open-loop";
            case 5 -> "shorted-loop";
            case 6 -> "no-output";
            case 7 -> "unreliable-other";
            case 8 -> "process-error";
            case 9 -> "multi-state-fault";
            case 10 -> "configuration-error";
            case 11 -> "communication-failure";
            default -> Integer.toString(id);
        };
    }

    private static String formatEnumerated(int value, BacnetPoint point) {
        if (point.property() == BacnetPropertyIdentifier.RELIABILITY) {
            return reliabilityName(value);
        }
        if (point.property() == BacnetPropertyIdentifier.PRESENT_VALUE && point.objectType().isBinary()) {
            // BACnet BinaryPV is inactive (0) or active (1). Any other enumeration is reported as inactive.
            return value == 1 ? "active" : "inactive";
        }
        if (point.property() == BacnetPropertyIdentifier.UNITS) {
            return engineeringUnit(value);
        }
        return Integer.toString(value);
    }

    static boolean supportsUnitMetadata(BacnetObjectType objectType) {
        return objectType.isAnalog();
    }

    private static String trimFloat(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            return Float.toString(value);
        }
        if (value == Math.rint(value)) {
            return Integer.toString(Math.round(value));
        }
        return Float.toString(value);
    }
}
