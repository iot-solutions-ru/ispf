package com.ispf.driver.bacnet.codec;

/**
 * Application values exchanged by the supported BACnet services.
 */
public sealed interface BacnetValue permits BacnetValue.RealValue, BacnetValue.BinaryValue,
        BacnetValue.UnsignedValue, BacnetValue.EnumeratedValue, BacnetValue.CharacterStringValue {

    record RealValue(float value) implements BacnetValue {
    }

    record BinaryValue(boolean active) implements BacnetValue {
    }

    record UnsignedValue(int value) implements BacnetValue {
        public UnsignedValue {
            if (value < 0) {
                throw new IllegalArgumentException("BACnet unsigned value must be non-negative");
            }
        }
    }

    record EnumeratedValue(int value) implements BacnetValue {
        public EnumeratedValue {
            if (value < 0) {
                throw new IllegalArgumentException("BACnet enumerated value must be non-negative");
            }
        }
    }

    /**
     * BACnet CharacterString: encoding octet plus the remaining octets.
     * Encoding 5 is ISO 8859-1 on the wire; a driver may reinterpret those octets.
     */
    record CharacterStringValue(int encoding, byte[] octets) implements BacnetValue {
        public CharacterStringValue {
            if (encoding < 0 || encoding > 255) {
                throw new IllegalArgumentException("BACnet character set out of range: " + encoding);
            }
            octets = octets.clone();
        }
    }
}
