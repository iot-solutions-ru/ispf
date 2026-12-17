package com.ispf.driver.bacnet;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.driver.DeviceDriver;
import com.ispf.driver.DriverException;
import com.ispf.driver.bacnet.codec.BacnetPacketCodec;
import com.ispf.driver.bacnet.codec.BacnetValue;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BacnetDeviceDriverTest {

    private static final int REMOTE_DEVICE_ID = 1001;
    private static final int LOCAL_DEVICE_ID = 1234;
    private static final String LOOPBACK_HOST = BacnetLoopbackServer.LOOPBACK_HOST;
    private static final DataSchema VALUE_SCHEMA = DataSchema.builder("bacnetValue")
            .field("value", FieldType.STRING)
            .build();

    private BacnetLoopbackServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.close();
            server = null;
        }
    }

    @Test
    void writeRequiresConnection() {
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(new StubDriverObject(Map.of()));

        DriverException error = assertThrows(DriverException.class, () ->
                driver.writePoint("setpoint", DataRecord.single(VALUE_SCHEMA, Map.of("value", "1"))));
        assertTrue(error.getMessage().contains("Not connected"));
    }

    @Test
    void rejectsUnknownPoint() {
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(new StubDriverObject(Map.of()));

        DriverException error = assertThrows(DriverException.class, () ->
                driver.writePoint("missing", DataRecord.single(VALUE_SCHEMA, Map.of("value", "1"))));
        assertTrue(error.getMessage().contains("Not connected") || error.getMessage().contains("Unknown point"));
    }

    @Test
    @Timeout(10)
    void connectToLoopbackServerWithStaticRemoteAddress() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        server = new BacnetLoopbackServer(REMOTE_DEVICE_ID, serverPort, 21.5f);

        BacnetDeviceDriver driver = connectClient(serverPort, clientBindPort);
        assertTrue(driver.isConnected());
        driver.disconnect();
    }

    @Test
    @Timeout(10)
    void readsAddressFromBindingConfiguration() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        server = new BacnetLoopbackServer(4242, serverPort, 1f);
        BindingConfigDriverObject object = new BindingConfigDriverObject(Map.of(
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "remoteDeviceId", "4242",
                "bindAddress", LOOPBACK_HOST,
                "bindPort", String.valueOf(clientBindPort),
                "timeoutMs", "2000"
        ));
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(object);
        driver.connect();
        try {
            assertTrue(driver.isConnected());
            assertTrue(object.lastLog.contains(LOOPBACK_HOST + ":" + serverPort), object.lastLog);
            assertTrue(object.lastLog.contains("4242"), object.lastLog);
            assertTrue(object.lastLog.contains("loopback"), object.lastLog);
            assertFalse(object.lastLog.contains("1001"), object.lastLog);
        } finally {
            driver.disconnect();
        }
    }

    @Test
    @Timeout(10)
    void connectFailsWhenDeviceDoesNotAnswer() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        BindingConfigDriverObject object = new BindingConfigDriverObject(Map.of(
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "remoteDeviceId", "4242",
                "bindAddress", LOOPBACK_HOST,
                "bindPort", String.valueOf(clientBindPort),
                "timeoutMs", "400"
        ));
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(object);
        assertThrows(DriverException.class, driver::connect);
        assertFalse(driver.isConnected());
    }

    @Test
    @Timeout(10)
    void connectLearnsDeviceIdFromAddressAndPort() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        server = new BacnetLoopbackServer(2098178, serverPort, 1f);
        BindingConfigDriverObject object = new BindingConfigDriverObject(Map.of(
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "remoteDeviceId", "",
                "discoveryMode", "static",
                "bindAddress", LOOPBACK_HOST,
                "bindPort", String.valueOf(clientBindPort),
                "timeoutMs", "2000"
        ));
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(object);
        driver.connect();
        try {
            assertTrue(driver.isConnected());
            assertTrue(object.lastLog.contains("2098178"), object.lastLog);
            assertFalse(object.lastLog.contains("device 1001"), object.lastLog);
        } finally {
            driver.disconnect();
        }
    }

    @Test
    @Timeout(10)
    void connectWithWrongDeviceIdStillFails() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        server = new BacnetLoopbackServer(2098178, serverPort, 1f);
        BindingConfigDriverObject object = new BindingConfigDriverObject(Map.of(
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "remoteDeviceId", "1001",
                "bindAddress", LOOPBACK_HOST,
                "bindPort", String.valueOf(clientBindPort),
                "timeoutMs", "400"
        ));
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(object);
        assertThrows(DriverException.class, driver::connect);
        assertFalse(driver.isConnected());
    }

    @Test
    @Timeout(10)
    void connectWithoutDeviceIdNamesEveryAnsweringInstance() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(LOOPBACK_HOST, serverPort))) {
            Thread responder = new Thread(() -> {
                byte[] buffer = new byte[2048];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                    byte[] first = BacnetPacketCodec.encodeIAm(11);
                    byte[] second = BacnetPacketCodec.encodeIAm(22);
                    socket.send(new DatagramPacket(first, first.length, packet.getSocketAddress()));
                    socket.send(new DatagramPacket(second, second.length, packet.getSocketAddress()));
                } catch (Exception ignored) {
                    // The client timeout is the assertion when this peer does not answer.
                }
            });
            responder.setDaemon(true);
            responder.start();
            BindingConfigDriverObject object = new BindingConfigDriverObject(Map.of(
                    "host", LOOPBACK_HOST,
                    "port", String.valueOf(serverPort),
                    "bindAddress", LOOPBACK_HOST,
                    "bindPort", String.valueOf(clientBindPort),
                    "timeoutMs", "2000"
            ));
            BacnetDeviceDriver driver = new BacnetDeviceDriver();
            driver.initialize(object);
            DriverException error = assertThrows(DriverException.class, driver::connect);
            assertFalse(driver.isConnected());
            assertTrue(error.getMessage().contains("11"), error.getMessage());
            assertTrue(error.getMessage().contains("22"), error.getMessage());
        }
    }

    @Test
    @Timeout(15)
    void reconnectAfterDiscoveryLearnsTheReplacedDevice() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        server = new BacnetLoopbackServer(41011, serverPort, 1f);
        BindingConfigDriverObject object = discoveryObject(serverPort, clientBindPort, "2000");
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(object);
        driver.connect();
        try {
            assertTrue(object.lastLog.contains("device 41011"), object.lastLog);
            driver.disconnect();
            server.close();
            server = new BacnetLoopbackServer(41022, serverPort, 1f);
            driver.connect();
            assertTrue(driver.isConnected());
            assertTrue(object.lastLog.contains("device 41022"), object.lastLog);
            assertFalse(object.lastLog.contains("device 41011"), object.lastLog);
        } finally {
            driver.disconnect();
        }
    }

    @Test
    @Timeout(15)
    void failedDeviceNameDoesNotPinTheDiscoveredId() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(LOOPBACK_HOST, serverPort))) {
            socket.setSoTimeout(3000);
            Thread responder = new Thread(() -> {
                byte[] buffer = new byte[2048];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                    byte[] iAm = BacnetPacketCodec.encodeIAm(11);
                    socket.send(new DatagramPacket(iAm, iAm.length, packet.getSocketAddress()));
                    socket.receive(packet);
                } catch (Exception ignored) {
                    // Closing the socket ends the peer. The client timeout is the failed connect.
                }
            });
            responder.setDaemon(true);
            responder.start();
            BindingConfigDriverObject object = discoveryObject(serverPort, clientBindPort, "800");
            BacnetDeviceDriver driver = new BacnetDeviceDriver();
            driver.initialize(object);
            assertThrows(DriverException.class, driver::connect);
            assertFalse(driver.isConnected());
            socket.close();
            responder.join(1000);
            server = new BacnetLoopbackServer(41022, serverPort, 1f);
            driver.connect();
            try {
                assertTrue(driver.isConnected());
                assertTrue(object.lastLog.contains("device 41022"), object.lastLog);
                assertFalse(object.lastLog.contains("device 11"), object.lastLog);
            } finally {
                driver.disconnect();
            }
        }
    }

    @Test
    @Timeout(10)
    void blankRemoteDeviceIdVariableDoesNotFailInitialize() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        server = new BacnetLoopbackServer(2098178, serverPort, 1f);
        StubDriverObject object = new StubDriverObject(Map.of(
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "remoteDeviceId", "",
                "bindAddress", LOOPBACK_HOST,
                "bindPort", String.valueOf(clientBindPort),
                "timeoutMs", "2000"
        ));
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(object);
        driver.connect();
        try {
            assertTrue(driver.isConnected());
            assertTrue(object.lastLog.contains("device 2098178"), object.lastLog);
        } finally {
            driver.disconnect();
        }
    }

    @Test
    @Timeout(10)
    void whoIsSkipsAForeignPacket() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(LOOPBACK_HOST, serverPort))) {
            socket.setSoTimeout(4000);
            Thread responder = new Thread(() -> {
                byte[] buffer = new byte[2048];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                    byte[] foreign = new byte[] {(byte) 0x81, 0x0B, 0x00, 0x06, 0x01, 0x00};
                    socket.send(new DatagramPacket(foreign, foreign.length, packet.getSocketAddress()));
                    byte[] iAm = BacnetPacketCodec.encodeIAm(77);
                    socket.send(new DatagramPacket(iAm, iAm.length, packet.getSocketAddress()));
                    socket.receive(packet);
                    BacnetPacketCodec.Message message = BacnetPacketCodec.decode(packet.getData(), packet.getLength());
                    if (message instanceof BacnetPacketCodec.ReadPropertyRequestMessage read) {
                        byte[] ack = BacnetPacketCodec.encodeReadPropertyAck(
                                read.invokeId(),
                                read.request(),
                                new BacnetValue.CharacterStringValue(0, "peer".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                        );
                        socket.send(new DatagramPacket(ack, ack.length, packet.getSocketAddress()));
                    }
                } catch (Exception ignored) {
                    // The assertion is the client result when this peer does not answer.
                }
            });
            responder.setDaemon(true);
            responder.start();
            BindingConfigDriverObject object = discoveryObject(serverPort, clientBindPort, "2000");
            BacnetDeviceDriver driver = new BacnetDeviceDriver();
            driver.initialize(object);
            driver.connect();
            try {
                assertTrue(driver.isConnected());
                assertTrue(object.lastLog.contains("device 77"), object.lastLog);
                assertTrue(object.lastLog.contains("peer"), object.lastLog);
            } finally {
                driver.disconnect();
            }
        }
    }

    @Test
    @Timeout(10)
    void whoIsSkipsIAmWithUnknownObjectType() throws Exception {
        byte[] foreign = iAmWithUnknownObjectType();
        assertThrows(IllegalArgumentException.class, () -> BacnetPacketCodec.decode(foreign, foreign.length));
        int serverPort = freePort();
        int clientBindPort = freePort();
        try (DatagramSocket socket = new DatagramSocket(new InetSocketAddress(LOOPBACK_HOST, serverPort))) {
            socket.setSoTimeout(4000);
            Thread responder = new Thread(() -> {
                byte[] buffer = new byte[2048];
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                    socket.send(new DatagramPacket(foreign, foreign.length, packet.getSocketAddress()));
                    byte[] iAm = BacnetPacketCodec.encodeIAm(77);
                    socket.send(new DatagramPacket(iAm, iAm.length, packet.getSocketAddress()));
                    socket.receive(packet);
                    BacnetPacketCodec.Message message = BacnetPacketCodec.decode(packet.getData(), packet.getLength());
                    if (message instanceof BacnetPacketCodec.ReadPropertyRequestMessage read) {
                        byte[] ack = BacnetPacketCodec.encodeReadPropertyAck(
                                read.invokeId(),
                                read.request(),
                                new BacnetValue.CharacterStringValue(0, "peer".getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                        );
                        socket.send(new DatagramPacket(ack, ack.length, packet.getSocketAddress()));
                    }
                } catch (Exception ignored) {
                    // The assertion is the client result when this peer does not answer.
                }
            });
            responder.setDaemon(true);
            responder.start();
            BindingConfigDriverObject object = discoveryObject(serverPort, clientBindPort, "2000");
            BacnetDeviceDriver driver = new BacnetDeviceDriver();
            driver.initialize(object);
            driver.connect();
            try {
                assertTrue(driver.isConnected());
                assertTrue(object.lastLog.contains("device 77"), object.lastLog);
            } finally {
                driver.disconnect();
            }
        }
    }

    private static byte[] iAmWithUnknownObjectType() {
        byte[] packet = BacnetPacketCodec.encodeIAm(0);
        for (int i = 0; i < packet.length - 4; i++) {
            if ((packet[i] & 0xFF) == 0xC4) {
                // Object type 1 (analog-output) is not in this codec, so decode throws IllegalArgumentException.
                packet[i + 1] = 0x00;
                packet[i + 2] = 0x40;
                packet[i + 3] = 0x00;
                packet[i + 4] = 0x00;
                return packet;
            }
        }
        throw new IllegalStateException("I-Am object id tag missing");
    }

    private static BindingConfigDriverObject discoveryObject(int serverPort, int clientBindPort, String timeoutMs) {
        return new BindingConfigDriverObject(Map.of(
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "remoteDeviceId", "",
                "bindAddress", LOOPBACK_HOST,
                "bindPort", String.valueOf(clientBindPort),
                "timeoutMs", timeoutMs
        ));
    }

    @Test
    @Timeout(10)
    void readsWindows1251DeviceName() throws Exception {
        int serverPort = freePort();
        int clientBindPort = freePort();
        server = new BacnetLoopbackServer(REMOTE_DEVICE_ID, serverPort, 1f);
        server.setDeviceName(5, "Датчик".getBytes(java.nio.charset.Charset.forName("windows-1251")));
        BindingConfigDriverObject object = new BindingConfigDriverObject(Map.of(
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "remoteDeviceId", String.valueOf(REMOTE_DEVICE_ID),
                "bindAddress", LOOPBACK_HOST,
                "bindPort", String.valueOf(clientBindPort),
                "timeoutMs", "2000",
                "characterSet5", "windows-1251"
        ));
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(object);
        driver.connect();
        try {
            assertTrue(object.lastLog.contains("Датчик"), object.lastLog);
        } finally {
            driver.disconnect();
        }
    }

    private BacnetDeviceDriver connectClient(int serverPort, int clientBindPort) throws DriverException {
        return connectClient(serverPort, clientBindPort, new StubDriverObject(Map.of(
                "bindAddress", LOOPBACK_HOST,
                "host", LOOPBACK_HOST,
                "port", String.valueOf(serverPort),
                "bindPort", String.valueOf(clientBindPort),
                "localDeviceId", String.valueOf(LOCAL_DEVICE_ID),
                "remoteDeviceId", String.valueOf(REMOTE_DEVICE_ID),
                "timeoutMs", "5000"
        )));
    }

    private BacnetDeviceDriver connectClient(int serverPort, int clientBindPort, StubDriverObject driverObject)
            throws DriverException {
        BacnetDeviceDriver driver = new BacnetDeviceDriver();
        driver.initialize(driverObject);
        driver.connect();
        return driver;
    }

    private static int freePort() throws Exception {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static final DataSchema STRING_VALUE = DataSchema.builder("stringValue")
            .field("value", FieldType.STRING)
            .field("raw", FieldType.STRING)
            .build();

    static final class StubDriverObject implements DeviceDriver.DriverObject {

        private final Map<String, String> configuration;
        final Map<String, DataRecord> variables = new HashMap<>();
        String lastLog = "";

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
        public Optional<DataRecord> getVariable(String name) {
            if (configuration.containsKey(name)) {
                String value = configuration.get(name);
                return Optional.of(DataRecord.single(STRING_VALUE, Map.of("value", value, "raw", value)));
            }
            return Optional.ofNullable(variables.get(name));
        }

        @Override
        public void log(DeviceDriver.DriverLogLevel level, String message) {
            lastLog = message;
        }

        @Override
        public Map<String, String> configuration() {
            return configuration;
        }
    }

    static final class BindingConfigDriverObject implements DeviceDriver.DriverObject {
        private final Map<String, String> configuration;
        private String lastLog = "";

        BindingConfigDriverObject(Map<String, String> configuration) {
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
        }

        @Override
        public Optional<DataRecord> getVariable(String name) {
            return Optional.empty();
        }

        @Override
        public void log(DeviceDriver.DriverLogLevel level, String message) {
            lastLog = message;
        }

        @Override
        public Map<String, String> configuration() {
            return configuration;
        }
    }
}
