package com.ispf.driver.modbus;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        // Modbus Pool: FC16 float big-endian 1.0 → registers 0x3F80, 0x0000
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
    void encodeDecodeFloat32RoundTripAbcdAndBadc() {
        for (ModbusPoint.ByteOrder order : new ModbusPoint.ByteOrder[] {
                ModbusPoint.ByteOrder.ABCD,
                ModbusPoint.ByteOrder.BADC,
                ModbusPoint.ByteOrder.CDAB,
                ModbusPoint.ByteOrder.DCBA
        }) {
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
}
