package com.ispf.driver.modbus;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ModbusValueCodecTest {

    @Test
    void decodesFloat32Badc() {
        // IEEE 12.34 = 0x414570A4 → BADC wire words 0x4541, 0xA470
        ModbusPoint point = new ModbusPoint(
                1,
                ModbusPoint.RegisterType.HOLDING,
                0,
                2,
                ModbusPoint.DataType.FLOAT32,
                ModbusPoint.ByteOrder.BADC
        );
        double value = ModbusValueCodec.decodeValue(new int[] { 0x4541, 0xA470 }, point);
        assertEquals(12.34, value, 1e-5);
    }

    @Test
    void decodesFloat32Abcd() {
        ModbusPoint point = new ModbusPoint(
                1,
                ModbusPoint.RegisterType.HOLDING,
                0,
                2,
                ModbusPoint.DataType.FLOAT32,
                ModbusPoint.ByteOrder.ABCD
        );
        double value = ModbusValueCodec.decodeValue(new int[] { 0x4145, 0x70A4 }, point);
        assertEquals(12.34, value, 1e-5);
    }

    @Test
    void decodesInt16Signed() {
        ModbusPoint point = new ModbusPoint(
                1,
                ModbusPoint.RegisterType.HOLDING,
                0,
                1,
                ModbusPoint.DataType.INT16,
                ModbusPoint.ByteOrder.ABCD
        );
        assertEquals(-2.0, ModbusValueCodec.decodeValue(new int[] { 0xFFFE }, point), 0.0);
    }

    @Test
    void encodesFloat32OnePointZeroAsAbcdWords() {
        // Modbus Poll: FC16 float big-endian 1.0 → registers 0x3F80, 0x0000
        ModbusPoint point = new ModbusPoint(
                1,
                ModbusPoint.RegisterType.HOLDING,
                4000,
                2,
                ModbusPoint.DataType.FLOAT32,
                ModbusPoint.ByteOrder.ABCD
        );
        int[] words = ModbusValueCodec.encodeValue(1.0, point);
        assertEquals(0x3F80, words[0]);
        assertEquals(0x0000, words[1]);
    }

    @Test
    void encodeDecodeFloat32RoundTripAllByteOrders() {
        for (ModbusPoint.ByteOrder order : ModbusPoint.ByteOrder.values()) {
            ModbusPoint point = new ModbusPoint(
                    1,
                    ModbusPoint.RegisterType.HOLDING,
                    0,
                    2,
                    ModbusPoint.DataType.FLOAT32,
                    order
            );
            int[] words = ModbusValueCodec.encodeValue(12.34, point);
            assertEquals(2, words.length);
            assertEquals(12.34, ModbusValueCodec.decodeValue(words, point), 1e-5, "order=" + order);
        }
    }

    @Test
    void encodeDecodeDoubleRoundTripAllByteOrders() {
        for (ModbusPoint.ByteOrder order : ModbusPoint.ByteOrder.values()) {
            ModbusPoint point = new ModbusPoint(
                    1,
                    ModbusPoint.RegisterType.HOLDING,
                    0,
                    4,
                    ModbusPoint.DataType.DOUBLE,
                    order
            );
            int[] words = ModbusValueCodec.encodeValue(Math.PI, point);
            assertEquals(4, words.length);
            assertEquals(Math.PI, ModbusValueCodec.decodeValue(words, point), 0.0, "order=" + order);
        }
    }

    @Test
    void encodeDecodeInt32AndUint32RoundTripAllByteOrders() {
        for (ModbusPoint.ByteOrder order : ModbusPoint.ByteOrder.values()) {
            ModbusPoint signed = new ModbusPoint(
                    1,
                    ModbusPoint.RegisterType.HOLDING,
                    0,
                    2,
                    ModbusPoint.DataType.INT32,
                    order
            );
            int[] signedWords = ModbusValueCodec.encodeValue(-123456789.0, signed);
            assertEquals(2, signedWords.length);
            assertEquals(-123456789.0, ModbusValueCodec.decodeValue(signedWords, signed), 0.0, "INT32 " + order);

            ModbusPoint unsigned = new ModbusPoint(
                    1,
                    ModbusPoint.RegisterType.HOLDING,
                    0,
                    2,
                    ModbusPoint.DataType.UINT32,
                    order
            );
            int[] unsignedWords = ModbusValueCodec.encodeValue(3_000_000_001.0, unsigned);
            assertEquals(2, unsignedWords.length);
            assertEquals(3_000_000_001.0, ModbusValueCodec.decodeValue(unsignedWords, unsigned), 0.0, "UINT32 " + order);
        }
    }

    @Test
    void rejectsRawWriteWithCountGreaterThanOne() {
        ModbusPoint point = new ModbusPoint(
                1,
                ModbusPoint.RegisterType.HOLDING,
                0,
                2,
                ModbusPoint.DataType.RAW,
                ModbusPoint.ByteOrder.ABCD
        );
        assertThrows(IllegalArgumentException.class, () -> ModbusValueCodec.encodeValue(1.0, point));
    }
}
