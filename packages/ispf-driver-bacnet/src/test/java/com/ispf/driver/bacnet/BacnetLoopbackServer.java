package com.ispf.driver.bacnet;

import com.ispf.driver.bacnet.codec.BacnetEngineeringUnit;
import com.ispf.driver.bacnet.codec.BacnetException;
import com.ispf.driver.bacnet.codec.BacnetObjectIdentifier;
import com.ispf.driver.bacnet.codec.BacnetObjectType;
import com.ispf.driver.bacnet.codec.BacnetPacketCodec;
import com.ispf.driver.bacnet.codec.BacnetPropertyIdentifier;
import com.ispf.driver.bacnet.codec.BacnetValue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ISPF-owned BACnet/IP loopback device for UDP driver tests.
 */
final class BacnetLoopbackServer implements AutoCloseable {

    static final String LOOPBACK_HOST = "127.0.0.1";

    private final int deviceId;
    private final DatagramSocket socket;
    private final Map<BacnetObjectIdentifier, LoopbackObject> objects = new ConcurrentHashMap<>();
    private int deviceNameEncoding = 0;
    private byte[] deviceNameOctets = "loopback".getBytes(StandardCharsets.US_ASCII);
    private volatile boolean ignoreReliability;
    private volatile boolean strayBeforeReliability;
    private final AtomicInteger reliabilityRequests = new AtomicInteger();
    private final Thread worker;
    private volatile boolean running = true;

    BacnetLoopbackServer(int deviceId, int port, float initialValue) throws Exception {
        this(deviceId, LOOPBACK_HOST, port, initialValue);
    }

    BacnetLoopbackServer(int deviceId, String bindHost, int port, float initialValue) throws Exception {
        this.deviceId = deviceId;
        this.socket = new DatagramSocket(new InetSocketAddress(InetAddress.getByName(bindHost), port));
        addAnalogValue(1, initialValue, BacnetEngineeringUnit.NO_UNITS, true);
        worker = new Thread(this::serve, "bacnet-loopback-" + port);
        worker.setDaemon(true);
        worker.start();
    }

    int deviceId() {
        return deviceId;
    }

    int objectCount() {
        return objects.size();
    }

    void addAnalogValue(int instance, float value, BacnetEngineeringUnit unit, boolean writable) {
        objects.put(
                new BacnetObjectIdentifier(BacnetObjectType.ANALOG_VALUE, instance),
                new LoopbackObject(new BacnetValue.RealValue(value), unit, writable)
        );
    }

    void addAnalogInput(int instance, float value, BacnetEngineeringUnit unit) {
        objects.put(
                new BacnetObjectIdentifier(BacnetObjectType.ANALOG_INPUT, instance),
                new LoopbackObject(new BacnetValue.RealValue(value), unit, false)
        );
    }

    void addBinaryValue(int instance, boolean active, boolean writable) {
        objects.put(
                new BacnetObjectIdentifier(BacnetObjectType.BINARY_VALUE, instance),
                new LoopbackObject(new BacnetValue.BinaryValue(active), BacnetEngineeringUnit.NO_UNITS, writable)
        );
    }

    void addBinaryInput(int instance, boolean active) {
        objects.put(
                new BacnetObjectIdentifier(BacnetObjectType.BINARY_INPUT, instance),
                new LoopbackObject(new BacnetValue.BinaryValue(active), BacnetEngineeringUnit.NO_UNITS, false)
        );
    }

    void addBinaryOutput(int instance, boolean active) {
        objects.put(
                new BacnetObjectIdentifier(BacnetObjectType.BINARY_OUTPUT, instance),
                new LoopbackObject(new BacnetValue.BinaryValue(active), BacnetEngineeringUnit.NO_UNITS, false)
        );
    }

    void addMultiStateValue(int instance, int state) {
        objects.put(
                new BacnetObjectIdentifier(BacnetObjectType.MULTI_STATE_VALUE, instance),
                new LoopbackObject(new BacnetValue.EnumeratedValue(state), BacnetEngineeringUnit.NO_UNITS, false)
        );
    }

    void setDeviceName(int encoding, byte[] octets) {
        this.deviceNameEncoding = encoding;
        this.deviceNameOctets = octets.clone();
    }

    void ignoreReliability(boolean ignore) {
        this.ignoreReliability = ignore;
    }

    /** Send one I-Am this codec cannot decode before each reliability ack. */
    void strayBeforeReliability(boolean stray) {
        this.strayBeforeReliability = stray;
    }

    void rejectReliability(BacnetObjectType type, int instance) {
        LoopbackObject object = objects.get(new BacnetObjectIdentifier(type, instance));
        if (object == null) {
            throw new IllegalArgumentException("No loopback object " + type + ":" + instance);
        }
        object.rejectReliability(true);
    }

    void truncatedReliability(BacnetObjectType type, int instance) {
        LoopbackObject object = objects.get(new BacnetObjectIdentifier(type, instance));
        if (object == null) {
            throw new IllegalArgumentException("No loopback object " + type + ":" + instance);
        }
        object.truncatedReliability(true);
    }

    void reliabilityWithUnknownProperty(BacnetObjectType type, int instance) {
        LoopbackObject object = objects.get(new BacnetObjectIdentifier(type, instance));
        if (object == null) {
            throw new IllegalArgumentException("No loopback object " + type + ":" + instance);
        }
        object.unknownPropertyReliability(true);
    }

    /**
     * ReadProperty ack for reliability whose property id is not in this codec, so decode throws
     * {@link IllegalArgumentException}.
     */
    static byte[] reliabilityAckWithUnknownProperty(int invokeId, BacnetObjectIdentifier objectId) {
        byte[] packet = BacnetPacketCodec.encodeReadPropertyAck(
                invokeId,
                new BacnetPacketCodec.ReadPropertyRequest(objectId, BacnetPropertyIdentifier.RELIABILITY),
                new BacnetValue.EnumeratedValue(0)
        );
        int propertyId = BacnetPropertyIdentifier.RELIABILITY.id();
        for (int i = 0; i < packet.length - 1; i++) {
            if ((packet[i] & 0xFF) == 0x19 && (packet[i + 1] & 0xFF) == propertyId) {
                packet[i + 1] = (byte) 200;
                return packet;
            }
        }
        throw new IllegalStateException("reliability property tag missing");
    }

    /**
     * ReadProperty ack for reliability with the tail cut off, so decode throws {@link com.ispf.driver.bacnet.codec.BacnetException}
     * while the invoke id is still readable.
     */
    static byte[] truncatedReliabilityAck(int invokeId, BacnetObjectIdentifier objectId) {
        byte[] full = BacnetPacketCodec.encodeReadPropertyAck(
                invokeId,
                new BacnetPacketCodec.ReadPropertyRequest(objectId, BacnetPropertyIdentifier.RELIABILITY),
                new BacnetValue.EnumeratedValue(0)
        );
        if (full.length < 13) {
            throw new IllegalStateException("ack too short to truncate");
        }
        return java.util.Arrays.copyOf(full, full.length - 4);
    }

    static byte[] iAmWithUnknownObjectType() {
        byte[] packet = BacnetPacketCodec.encodeIAm(0);
        for (int i = 0; i < packet.length - 4; i++) {
            if ((packet[i] & 0xFF) == 0xC4) {
                packet[i + 1] = 0x00;
                packet[i + 2] = 0x40;
                packet[i + 3] = 0x00;
                packet[i + 4] = 0x00;
                return packet;
            }
        }
        throw new IllegalStateException("I-Am object id tag missing");
    }

    int reliabilityRequests() {
        return reliabilityRequests.get();
    }

    void setReliability(BacnetObjectType type, int instance, int reliability) {
        LoopbackObject object = objects.get(new BacnetObjectIdentifier(type, instance));
        if (object == null) {
            throw new IllegalArgumentException("No loopback object " + type + ":" + instance);
        }
        object.reliability(reliability);
    }

    BacnetValue read(BacnetObjectIdentifier objectId) {
        LoopbackObject object = objects.get(objectId);
        return object == null ? null : object.value();
    }

    private void serve() {
        byte[] buffer = new byte[2048];
        while (running) {
            DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
            try {
                socket.receive(packet);
                handle(packet.getData(), packet.getLength(), packet.getSocketAddress());
            } catch (SocketException e) {
                if (running) {
                    throw new IllegalStateException("BACnet loopback socket failed", e);
                }
            } catch (Exception ignored) {
                // Ignore malformed or unsupported requests so tests exercise client timeouts.
            }
        }
    }

    private void handle(byte[] data, int length, SocketAddress sender) throws IOException, BacnetException {
        BacnetPacketCodec.Message message = BacnetPacketCodec.decode(data, length);
        switch (message) {
            case BacnetPacketCodec.WhoIsMessage ignored -> send(BacnetPacketCodec.encodeIAm(deviceId), sender);
            case BacnetPacketCodec.ReadPropertyRequestMessage read -> handleRead(read, sender);
            case BacnetPacketCodec.WritePropertyRequestMessage write -> handleWrite(write, sender);
            default -> {
            }
        }
    }

    private void handleRead(BacnetPacketCodec.ReadPropertyRequestMessage message, SocketAddress sender)
            throws IOException {
        BacnetObjectIdentifier objectId = message.request().objectId();
        if (objectId.type() == BacnetObjectType.DEVICE
                && objectId.instance() == deviceId
                && message.request().property() == BacnetPropertyIdentifier.OBJECT_NAME) {
            send(BacnetPacketCodec.encodeReadPropertyAck(
                    message.invokeId(),
                    message.request(),
                    new BacnetValue.CharacterStringValue(deviceNameEncoding, deviceNameOctets)
            ), sender);
            return;
        }
        LoopbackObject object = objects.get(objectId);
        if (object == null) {
            return;
        }
        BacnetValue value;
        if (message.request().property() == BacnetPropertyIdentifier.PRESENT_VALUE) {
            value = object.value();
        } else if (message.request().property() == BacnetPropertyIdentifier.UNITS) {
            value = new BacnetValue.EnumeratedValue(object.unit().id());
        } else if (message.request().property() == BacnetPropertyIdentifier.RELIABILITY) {
            reliabilityRequests.incrementAndGet();
            if (ignoreReliability) {
                return;
            }
            if (object.rejectsReliability()) {
                send(BacnetPacketCodec.encodeError(message.invokeId(), BacnetPacketCodec.SERVICE_READ_PROPERTY), sender);
                return;
            }
            if (object.unknownPropertyReliability()) {
                send(reliabilityAckWithUnknownProperty(message.invokeId(), objectId), sender);
                return;
            }
            if (object.truncatedReliability()) {
                send(truncatedReliabilityAck(message.invokeId(), objectId), sender);
                return;
            }
            if (strayBeforeReliability) {
                send(iAmWithUnknownObjectType(), sender);
            }
            value = new BacnetValue.EnumeratedValue(object.reliability());
        } else {
            return;
        }
        send(BacnetPacketCodec.encodeReadPropertyAck(message.invokeId(), message.request(), value), sender);
    }

    private void handleWrite(BacnetPacketCodec.WritePropertyRequestMessage message, SocketAddress sender)
            throws IOException {
        LoopbackObject object = objects.get(message.request().objectId());
        if (object == null || !object.writable()
                || message.request().property() != BacnetPropertyIdentifier.PRESENT_VALUE) {
            return;
        }
        object.value(message.request().value());
        send(BacnetPacketCodec.encodeSimpleAck(message.invokeId(), BacnetPacketCodec.SERVICE_WRITE_PROPERTY), sender);
    }

    private void send(byte[] data, SocketAddress address) throws IOException {
        socket.send(new DatagramPacket(data, data.length, address));
    }

    @Override
    public void close() {
        running = false;
        socket.close();
        try {
            worker.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class LoopbackObject {
        private volatile BacnetValue value;
        private final BacnetEngineeringUnit unit;
        private final boolean writable;
        private volatile int reliability;
        private volatile boolean rejectReliability;
        private volatile boolean unknownPropertyReliability;
        private volatile boolean truncatedReliability;

        private LoopbackObject(BacnetValue value, BacnetEngineeringUnit unit, boolean writable) {
            this.value = value;
            this.unit = unit;
            this.writable = writable;
        }

        private BacnetValue value() {
            return value;
        }

        private void value(BacnetValue value) {
            this.value = value;
        }

        private BacnetEngineeringUnit unit() {
            return unit;
        }

        private boolean writable() {
            return writable;
        }

        private int reliability() {
            return reliability;
        }

        private void reliability(int reliability) {
            this.reliability = reliability;
        }

        private boolean rejectsReliability() {
            return rejectReliability;
        }

        private void rejectReliability(boolean rejectReliability) {
            this.rejectReliability = rejectReliability;
        }

        private boolean unknownPropertyReliability() {
            return unknownPropertyReliability;
        }

        private void unknownPropertyReliability(boolean unknownPropertyReliability) {
            this.unknownPropertyReliability = unknownPropertyReliability;
        }

        private boolean truncatedReliability() {
            return truncatedReliability;
        }

        private void truncatedReliability(boolean truncatedReliability) {
            this.truncatedReliability = truncatedReliability;
        }
    }
}
