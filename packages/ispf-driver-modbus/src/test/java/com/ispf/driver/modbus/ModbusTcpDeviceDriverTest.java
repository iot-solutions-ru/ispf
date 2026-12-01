package com.ispf.driver.modbus;

import com.ghgande.j2mod.modbus.procimg.SimpleDigitalIn;
import com.ghgande.j2mod.modbus.procimg.SimpleDigitalOut;
import com.ghgande.j2mod.modbus.procimg.SimpleInputRegister;
import com.ghgande.j2mod.modbus.procimg.SimpleProcessImage;
import com.ghgande.j2mod.modbus.procimg.SimpleRegister;
import com.ghgande.j2mod.modbus.slave.ModbusSlave;
import com.ghgande.j2mod.modbus.slave.ModbusSlaveFactory;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.driver.DeviceDriver;
import com.ispf.driver.DriverErrorKind;
import com.ispf.driver.DriverException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModbusTcpDeviceDriverTest {

    private static final DataSchema REGISTER_SCHEMA = DataSchema.builder("modbusRegister")
            .field("value", FieldType.DOUBLE)
            .field("raw", FieldType.LONG)
            .build();

    private static final DataSchema COIL_SCHEMA = DataSchema.builder("modbusCoil")
            .field("value", FieldType.BOOLEAN)
            .build();

    @AfterEach
    void closeSlaves() {
        ModbusSlaveFactory.close();
    }

    @Test
    void readsHoldingRegisterFromTcpSlave() throws Exception {
        int port = freePort();
        startTcpSlave(port, holdingImage(42));

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("setpoint", "1:HOLDING:0"));

        DataRecord record = driverObject.variables.get("setpoint");
        assertEquals(42L, record.firstRow().get("raw"));
        assertEquals(42.0, record.firstRow().get("value"));
        assertNotNull(driverObject.observedAt.get("setpoint"));
        driver.disconnect();
    }

    @Test
    void readPointsUsesSharedObservedAtPerTick() throws Exception {
        int port = freePort();
        startTcpSlave(port, holdingImageWithTwoRegisters(10, 20));

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of(
                "a", "1:HOLDING:0",
                "b", "1:HOLDING:1"
        ));

        Instant a = driverObject.observedAt.get("a");
        Instant b = driverObject.observedAt.get("b");
        assertNotNull(a);
        assertEquals(a, b);
        driver.disconnect();
    }

    @Test
    void writeHoldingRegisterUpdatesSlaveAndVariable() throws Exception {
        int port = freePort();
        SimpleProcessImage image = holdingImage(100);
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("setpoint", "1:HOLDING:0"));

        driver.writePoint("setpoint", DataRecord.single(REGISTER_SCHEMA, Map.of("raw", 250L, "value", 250.0)));

        assertEquals(250, image.getRegister(0).getValue());
        assertEquals(250L, driverObject.variables.get("setpoint").firstRow().get("raw"));
        driver.disconnect();
    }

    @Test
    void writeHoldingRegisterAcceptsTheApiStringValue() throws Exception {
        int port = freePort();
        SimpleProcessImage image = holdingImage(100);
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("setpoint", "1:HOLDING:0"));

        DataSchema apiSchema = DataSchema.builder("driverWrite").field("value", FieldType.STRING).build();
        driver.writePoint("setpoint", DataRecord.single(apiSchema, Map.of("value", "250")));
        assertEquals(250, image.getRegister(0).getValue());

        driver.writePoint("setpoint", DataRecord.single(apiSchema, Map.of("value", "250.7")));
        // INT16 encode uses Math.rint → 251
        assertEquals(251, image.getRegister(0).getValue());

        assertThrows(DriverException.class, () ->
                driver.writePoint("setpoint", DataRecord.single(apiSchema, Map.of("value", "abc"))));
        assertEquals(251, image.getRegister(0).getValue());
        driver.disconnect();
    }

    @Test
    void writeCoilUpdatesSlaveAndVariable() throws Exception {
        int port = freePort();
        SimpleProcessImage image = coilImage(false);
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("relay", "1:COIL:0"));

        driver.writePoint("relay", DataRecord.single(COIL_SCHEMA, Map.of("value", true)));

        assertTrue(image.getDigitalOut(0).isSet());
        assertEquals(true, driverObject.variables.get("relay").firstRow().get("value"));
        driver.disconnect();
    }

    @Test
    void rejectsWriteToReadOnlyRegisterTypes() throws Exception {
        int port = freePort();
        startTcpSlave(port, fullImage());

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of(
                "inputReg", "1:INPUT:0",
                "discrete", "1:DISCRETE:0"
        ));

        DriverException inputError = assertThrows(DriverException.class, () ->
                driver.writePoint("inputReg", DataRecord.single(REGISTER_SCHEMA, Map.of("raw", 1L, "value", 1.0))));
        assertEquals(DriverErrorKind.UNSUPPORTED, inputError.kind());
        DriverException discreteError = assertThrows(DriverException.class, () ->
                driver.writePoint("discrete", DataRecord.single(COIL_SCHEMA, Map.of("value", true))));
        assertEquals(DriverErrorKind.UNSUPPORTED, discreteError.kind());
        driver.disconnect();
    }

    @Test
    void readsFloat32HoldingRegisterWithBadcByteSwap() throws Exception {
        // IEEE float 12.34 = 0x414570A4 (ABCD). BADC wire words: 0x4541, 0xA470.
        int port = freePort();
        startTcpSlave(port, holdingImageWithTwoRegisters(0x4541, 0xA470));

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("pv", "1:HOLDING:0:2:FLOAT32:BADC"));

        DataRecord record = driverObject.variables.get("pv");
        assertEquals(0x4541A470L, record.firstRow().get("raw"));
        assertEquals(12.34, (Double) record.firstRow().get("value"), 1e-5);
        driver.disconnect();
    }

    @Test
    void rejectsUnknownPoint() throws Exception {
        int port = freePort();
        startTcpSlave(port, holdingImage(0));

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();

        DriverException error = assertThrows(DriverException.class, () ->
                driver.writePoint("missing", DataRecord.single(REGISTER_SCHEMA, Map.of("raw", 1L, "value", 1.0))));
        assertTrue(error.getMessage().contains("Unknown point"));
        assertEquals(DriverErrorKind.CONFIGURATION, error.kind());
        driver.disconnect();
    }

    @Test
    void floatWriteFromRequestStartKeepsRegistersBeforeTheTag() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        image.addRegister(new SimpleRegister(0x1111));
        image.addRegister(new SimpleRegister(0));
        image.addRegister(new SimpleRegister(0));
        image.addRegister(new SimpleRegister(0));
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "holdingWriteFc", "16"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("pv", "1:HOLDING:1:2:FLOAT32:ABCD"));
        driver.writePoint("pv", DataRecord.single(REGISTER_SCHEMA, Map.of("value", 1.0)));

        assertEquals(0x1111, image.getRegister(0).getValue());
        assertEquals(0x3F80, image.getRegister(1).getValue());
        assertEquals(0x0000, image.getRegister(2).getValue());
        assertEquals(1.0, ((Number) driverObject.variables.get("pv").firstRow().get("value")).doubleValue(), 1e-6);
        driver.disconnect();
    }

    @Test
    void holdingWindowReadsBothFloatsAndWriteKeepsTheOther() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        image.addRegister(new SimpleRegister(0x1111));
        image.addRegister(new SimpleRegister(0x3F80));
        image.addRegister(new SimpleRegister(0x0000));
        image.addRegister(new SimpleRegister(0x4000));
        image.addRegister(new SimpleRegister(0x0000));
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "holdingFrameOffset", "-1",
                "holdingWriteFc", "16"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of(
                "a", "1:HOLDING:1:2:FLOAT32:ABCD",
                "b", "1:HOLDING:3:2:FLOAT32:ABCD"
        ));
        assertEquals(1.0, ((Number) driverObject.variables.get("a").firstRow().get("value")).doubleValue(), 1e-6);
        assertEquals(2.0, ((Number) driverObject.variables.get("b").firstRow().get("value")).doubleValue(), 1e-6);

        driver.writePoint("a", DataRecord.single(REGISTER_SCHEMA, Map.of("value", 3.0)));
        assertEquals(0x1111, image.getRegister(0).getValue());
        assertEquals(0x4040, image.getRegister(1).getValue());
        assertEquals(0x0000, image.getRegister(2).getValue());
        assertEquals(0x4000, image.getRegister(3).getValue());
        assertEquals(0x0000, image.getRegister(4).getValue());
        driver.disconnect();
    }

    @Test
    void laterHoldingFrameUsesTheSameOffset() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        for (int i = 0; i < 132; i++) {
            image.addRegister(new SimpleRegister(i == 0 ? 0x1111 : i == 129 ? 0x2222 : 0));
        }
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "holdingFrameOffset", "-1",
                "holdingWriteFc", "16"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of(
                "a", "1:HOLDING:1:2:FLOAT32:ABCD",
                "b", "1:HOLDING:130:2:FLOAT32:ABCD"
        ));
        driver.writePoint("b", DataRecord.single(REGISTER_SCHEMA, Map.of("value", 1.0)));

        assertEquals(0x1111, image.getRegister(0).getValue());
        assertEquals(0x2222, image.getRegister(129).getValue());
        assertEquals(0x3F80, image.getRegister(130).getValue());
        assertEquals(0x0000, image.getRegister(131).getValue());
        driver.disconnect();
    }

    @Test
    void discreteFrameUsesItsOwnOffset() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        image.addDigitalIn(new SimpleDigitalIn(true));
        image.addDigitalIn(new SimpleDigitalIn(false));
        image.addDigitalIn(new SimpleDigitalIn(true));
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "discreteFrameOffset", "-1"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("di", "1:DISCRETE:2"));

        assertEquals(true, driverObject.variables.get("di").firstRow().get("value"));
        driver.disconnect();
    }

    @Test
    void rejectsPositiveHoldingFrameOffset() {
        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", "502",
                "timeoutMs", "3000",
                "holdingFrameOffset", "1"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        assertThrows(IllegalArgumentException.class, () -> driver.initialize(driverObject));
    }

    @Test
    void pollBatchesDenseHoldingRegistersInOneFrame() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        for (int i = 0; i < 20; i++) {
            image.addRegister(new SimpleRegister(100 + i));
        }
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "pollMaxGap", "16"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        Map<String, String> mappings = new HashMap<>();
        for (int i = 0; i < 20; i++) {
            mappings.put("r" + i, "1:HOLDING:" + i + ":UINT16");
        }
        driver.readPoints(mappings);

        for (int i = 0; i < 20; i++) {
            assertEquals(
                    (double) (100 + i),
                    ((Number) driverObject.variables.get("r" + i).firstRow().get("value")).doubleValue(),
                    0.0);
        }
        driver.disconnect();
    }

    @Test
    void pollMaxGapSplitsSparseHoldingBlocks() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        for (int i = 0; i < 40; i++) {
            image.addRegister(new SimpleRegister(i == 0 ? 11 : i == 30 ? 22 : 0));
        }
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                // Hole 0→30 is 29 unused addresses; must not merge into one FC03.
                "pollMaxGap", "4"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of(
                "near", "1:HOLDING:0:UINT16",
                "far", "1:HOLDING:30:UINT16"
        ));

        assertEquals(11.0, ((Number) driverObject.variables.get("near").firstRow().get("value")).doubleValue(), 0.0);
        assertEquals(22.0, ((Number) driverObject.variables.get("far").firstRow().get("value")).doubleValue(), 0.0);
        driver.disconnect();
    }

    @Test
    void pollContinuesWhenOnePointFails() throws Exception {
        int port = freePort();
        SimpleProcessImage image = holdingImage(7);
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "pollMaxGap", "0"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        // Address 50 is outside the slave image — that point fails; holding:0 must still update.
        driver.readPoints(Map.of(
                "ok", "1:HOLDING:0:UINT16",
                "bad", "1:HOLDING:50:UINT16"
        ));

        assertNotNull(driverObject.variables.get("ok"));
        assertEquals(7.0, ((Number) driverObject.variables.get("ok").firstRow().get("value")).doubleValue(), 0.0);
        // Failed point must not wipe the successful one or throw out of readPoints.
        assertTrue(!driverObject.variables.containsKey("bad"));
        driver.disconnect();
    }

    @Test
    void pollKeepsOuterTagWhenNestedShorterTagSharesFrame() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        for (int i = 0; i < 4; i++) {
            image.addRegister(new SimpleRegister(10 + i));
        }
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "pollMaxGap", "16"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        // Wide RAW:0..3 plus nested UINT16 at 1 must keep frame end at max, not shrink to 2.
        driver.readPoints(Map.of(
                "wide", "1:HOLDING:0:4:RAW",
                "nested", "1:HOLDING:1:UINT16"
        ));

        assertEquals(0x000A000B000C000DL, driverObject.variables.get("wide").firstRow().get("raw"));
        assertEquals(11.0, ((Number) driverObject.variables.get("nested").firstRow().get("value")).doubleValue(), 0.0);
        driver.disconnect();
    }

    @Test
    void invalidFrameStartOnFirstTagDoesNotAbortLaterTags() throws Exception {
        int port = freePort();
        SimpleProcessImage image = new SimpleProcessImage();
        for (int i = 0; i < 12; i++) {
            image.addRegister(new SimpleRegister(i == 10 ? 77 : 0));
        }
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000",
                "holdingFrameOffset", "-1",
                "pollMaxGap", "0"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        // Address 0 + offset -1 is out of range; address 10 must still poll.
        driver.readPoints(Map.of(
                "bad", "1:HOLDING:0:UINT16",
                "ok", "1:HOLDING:10:UINT16"
        ));

        assertEquals(77.0, ((Number) driverObject.variables.get("ok").firstRow().get("value")).doubleValue(), 0.0);
        assertFalse(driverObject.variables.containsKey("bad"));
        driver.disconnect();
    }

    @Test
    void fractionalInt16WriteDoesNotTripVerifyHoldoff() throws Exception {
        int port = freePort();
        SimpleProcessImage image = holdingImage(100);
        startTcpSlave(port, image);

        StubDriverObject driverObject = new StubDriverObject(Map.of(
                "host", "127.0.0.1",
                "port", String.valueOf(port),
                "timeoutMs", "3000"
        ));
        ModbusTcpDeviceDriver driver = new ModbusTcpDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        driver.readPoints(Map.of("setpoint", "1:HOLDING:0:INT16"));

        DataSchema apiSchema = DataSchema.builder("driverWrite").field("value", FieldType.STRING).build();
        driver.writePoint("setpoint", DataRecord.single(apiSchema, Map.of("value", "250.7")));

        assertEquals(251, image.getRegister(0).getValue());
        assertEquals(251.0, ((Number) driverObject.variables.get("setpoint").firstRow().get("value")).doubleValue(), 0.0);
        assertTrue(
                driverObject.warnings.stream().noneMatch(msg -> msg.contains("write verify mismatch")),
                () -> "unexpected verify warnings: " + driverObject.warnings);
        driver.disconnect();
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static void startTcpSlave(int port, SimpleProcessImage image) throws Exception {
        ModbusSlave slave = ModbusSlaveFactory.createTCPSlave(port, 3);
        slave.addProcessImage(1, image);
        slave.open();
    }

    private static SimpleProcessImage holdingImageWithTwoRegisters(int first, int second) {
        SimpleProcessImage image = new SimpleProcessImage();
        image.addRegister(new SimpleRegister(first));
        image.addRegister(new SimpleRegister(second));
        return image;
    }

    private static SimpleProcessImage holdingImage(int initialValue) {
        SimpleProcessImage image = new SimpleProcessImage();
        image.addRegister(new SimpleRegister(initialValue));
        return image;
    }

    private static SimpleProcessImage coilImage(boolean initialValue) {
        SimpleProcessImage image = new SimpleProcessImage();
        image.addDigitalOut(new SimpleDigitalOut(initialValue));
        return image;
    }

    private static SimpleProcessImage fullImage() {
        SimpleProcessImage image = new SimpleProcessImage();
        image.addRegister(new SimpleRegister(0));
        image.addInputRegister(new SimpleInputRegister(0));
        image.addDigitalOut(new SimpleDigitalOut(false));
        image.addDigitalIn(new SimpleDigitalIn(false));
        return image;
    }

    private static final class StubDriverObject implements DeviceDriver.DriverObject {

        private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
                .field("value", FieldType.STRING)
                .field("raw", FieldType.STRING)
                .build();

        private final Map<String, String> configuration;
        private final Map<String, DataRecord> variables = new HashMap<>();
        private final Map<String, Instant> observedAt = new HashMap<>();
        private final List<String> warnings = new ArrayList<>();

        StubDriverObject(Map<String, String> configuration) {
            this.configuration = configuration;
        }

        @Override
        public PlatformObject deviceObject() {
            return new PlatformObject(
                    "test-device",
                    "root.platform.devices.test",
                    ObjectType.DEVICE,
                    "Test",
                    "",
                    null
            );
        }

        @Override
        public void updateVariable(String name, DataRecord value) {
            variables.put(name, value);
        }

        @Override
        public void updateVariable(String name, DataRecord value, Instant observedAt) {
            variables.put(name, value);
            if (observedAt != null) {
                this.observedAt.put(name, observedAt);
            }
        }

        @Override
        public Optional<DataRecord> getVariable(String name) {
            if (configuration.containsKey(name)) {
                String value = configuration.get(name);
                return Optional.of(DataRecord.single(STRING_VALUE, Map.of("value", value, "raw", value)));
            }
            return Optional.ofNullable(variables.get(name));
        }

        @Override
        public void log(DeviceDriver.DriverLogLevel level, String message) {
            if (level == DeviceDriver.DriverLogLevel.WARNING) {
                warnings.add(message);
            }
        }

        @Override
        public Map<String, String> configuration() {
            return configuration;
        }
    }
}
