package com.ispf.driver.bacnet;

import com.ispf.driver.bacnet.codec.BacnetException;
import com.ispf.driver.bacnet.codec.BacnetObjectIdentifier;
import com.ispf.driver.bacnet.codec.BacnetObjectType;
import com.ispf.driver.bacnet.codec.BacnetPacketCodec;
import com.ispf.driver.bacnet.codec.BacnetPropertyIdentifier;
import com.ispf.driver.bacnet.codec.BacnetValue;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Malformed character-string lengths must fail as {@link BacnetException} before an array is allocated.
 */
class BacnetPacketCodecTest {

    @Test
    void decodesExtendedCharacterString() throws Exception {
        byte[] octets = new byte[253];
        octets[0] = 'A';
        octets[252] = 'Z';
        byte[] packet = BacnetPacketCodec.encodeReadPropertyAck(
                1,
                objectNameRequest(),
                new BacnetValue.CharacterStringValue(0, octets)
        );

        BacnetPacketCodec.Message message = BacnetPacketCodec.decode(packet, packet.length);
        BacnetPacketCodec.ReadPropertyAckMessage ack = assertInstanceOf(
                BacnetPacketCodec.ReadPropertyAckMessage.class,
                message
        );
        BacnetValue.CharacterStringValue text = assertInstanceOf(BacnetValue.CharacterStringValue.class, ack.value());
        assertEquals(253, text.octets().length);
        assertEquals('A', text.octets()[0] & 0xFF);
        assertEquals('Z', text.octets()[252] & 0xFF);
    }

    @Test
    void rejectsCharacterStringLongerThanThePacket() {
        byte[] packet = characterStringPacket(254, new byte[] {0x01, 0x00}, 1);
        BacnetException error = assertThrows(BacnetException.class, () -> BacnetPacketCodec.decode(packet, packet.length));
        assertTrue(error.getMessage().contains("outside the packet"), error.getMessage());
    }

    @Test
    void rejectsNegativeCharacterStringLength() {
        byte[] packet = characterStringPacket(255, new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF}, 1);
        BacnetException error = assertThrows(BacnetException.class, () -> BacnetPacketCodec.decode(packet, packet.length));
        assertTrue(error.getMessage().contains("outside the packet"), error.getMessage());
    }

    @Test
    void rejectsTruncatedCharacterStringLength() {
        byte[] packet = characterStringPacket(255, new byte[] {0x00, 0x01}, 0);
        BacnetException error = assertThrows(BacnetException.class, () -> BacnetPacketCodec.decode(packet, packet.length));
        assertTrue(error.getMessage().contains("unsigned length") || error.getMessage().contains("outside the packet"),
                error.getMessage());
    }

    @Test
    void rejectsTruncatedBacnetPacket() throws Exception {
        byte[] packet = BacnetPacketCodec.encodeReadPropertyAck(
                1,
                objectNameRequest(),
                new BacnetValue.CharacterStringValue(0, "ok".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
        );
        packet[2] = 0x01;
        BacnetException error = assertThrows(BacnetException.class, () -> BacnetPacketCodec.decode(packet, packet.length));
        assertTrue(error.getMessage().contains("Incomplete"), error.getMessage());
    }

    private static BacnetPacketCodec.ReadPropertyRequest objectNameRequest() {
        return new BacnetPacketCodec.ReadPropertyRequest(
                new BacnetObjectIdentifier(BacnetObjectType.DEVICE, 8),
                BacnetPropertyIdentifier.OBJECT_NAME
        );
    }

    /**
     * ReadProperty ack whose character string declares {@code lengthBytes} but only {@code payloadBytes} follow.
     * {@code extendedMarker} is 254 (two length bytes) or 255 (four).
     */
    private static byte[] characterStringPacket(int extendedMarker, byte[] lengthBytes, int payloadBytes) {
        ByteArrayOutputStream apdu = new ByteArrayOutputStream();
        apdu.write(0x30);
        apdu.write(0x01);
        apdu.write(0x0C);
        apdu.write(0x0C);
        apdu.write(0x02);
        apdu.write(0x00);
        apdu.write(0x00);
        apdu.write(0x08);
        apdu.write(0x19);
        apdu.write(77);
        apdu.write(0x3E);
        apdu.write(0x75);
        apdu.write(extendedMarker);
        apdu.writeBytes(lengthBytes);
        for (int i = 0; i < payloadBytes; i++) {
            apdu.write(0x00);
        }
        byte[] body = apdu.toByteArray();
        int total = 6 + body.length;
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        packet.write(0x81);
        packet.write(0x0A);
        packet.write((total >>> 8) & 0xFF);
        packet.write(total & 0xFF);
        packet.write(0x01);
        packet.write(0x00);
        packet.writeBytes(body);
        return packet.toByteArray();
    }
}
