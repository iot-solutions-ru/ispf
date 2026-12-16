package com.ispf.driver.bacnet.codec;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * UDP client for the limited BACnet/IP service subset implemented by {@link BacnetPacketCodec}.
 */
public final class BacnetIpClient implements AutoCloseable {

    private final DatagramSocket socket;
    private final InetSocketAddress configuredRemote;
    private final int timeoutMs;
    private final AtomicInteger invokeIds = new AtomicInteger(1);
    private InetSocketAddress remote;
    private Integer remoteDeviceId;
    private InetSocketAddress lastSender;

    public BacnetIpClient(String bindAddress, int bindPort, String host, int port, int timeoutMs)
            throws IOException {
        InetAddress localAddress = InetAddress.getByName(bindAddress);
        this.socket = new DatagramSocket(new InetSocketAddress(localAddress, Math.max(bindPort, 0)));
        this.socket.setSoTimeout(timeoutMs);
        this.configuredRemote = new InetSocketAddress(InetAddress.getByName(host), port);
        this.timeoutMs = timeoutMs;
    }

    public void connectStatic(int remoteDeviceId) {
        this.remoteDeviceId = remoteDeviceId;
        this.remote = configuredRemote;
    }

    public int discoverRemoteDevice(int remoteDeviceId) throws BacnetException {
        this.remoteDeviceId = remoteDeviceId;
        send(BacnetPacketCodec.encodeWhoIs(), configuredRemote);
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            BacnetPacketCodec.Message message = receiveDiscovery(deadline);
            if (message instanceof BacnetPacketCodec.IAmMessage iAm && iAm.deviceId() == remoteDeviceId) {
                return iAm.deviceId();
            }
        }
        throw new BacnetException("Who-Is did not discover BACnet device " + remoteDeviceId);
    }

    /**
     * Who-Is to the configured host and port. One I-Am supplies the device instance.
     * Several distinct instances fail the connect and name every instance that answered.
     */
    public int discoverAnyRemoteDevice() throws BacnetException {
        send(BacnetPacketCodec.encodeWhoIs(), configuredRemote);
        long deadline = System.currentTimeMillis() + timeoutMs;
        Map<Integer, InetSocketAddress> found = new LinkedHashMap<>();
        while (System.currentTimeMillis() < deadline) {
            long slice = found.isEmpty() ? deadline : Math.min(deadline, System.currentTimeMillis() + 400);
            BacnetPacketCodec.Message message;
            try {
                message = receiveDiscovery(slice);
            } catch (BacnetException e) {
                if (e.getCause() instanceof SocketTimeoutException) {
                    break;
                }
                throw e;
            }
            if (message == null) {
                continue;
            }
            if (message instanceof BacnetPacketCodec.IAmMessage iAm) {
                InetSocketAddress from = lastSender != null ? lastSender : configuredRemote;
                found.putIfAbsent(iAm.deviceId(), from);
            }
        }
        if (found.isEmpty()) {
            throw new BacnetException("Who-Is did not discover a BACnet device at " + configuredRemote);
        }
        if (found.size() > 1) {
            throw new BacnetException("Who-Is discovered multiple BACnet devices " + found.keySet());
        }
        Map.Entry<Integer, InetSocketAddress> only = found.entrySet().iterator().next();
        this.remoteDeviceId = only.getKey();
        this.remote = only.getValue();
        return only.getKey();
    }

    public boolean isConnected() {
        return remote != null;
    }

    public BacnetValue readProperty(BacnetObjectIdentifier objectId, BacnetPropertyIdentifier property)
            throws BacnetException {
        ensureConnected();
        int invokeId = nextInvokeId();
        send(BacnetPacketCodec.encodeReadPropertyRequest(invokeId, objectId, property), remote);
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            BacnetPacketCodec.Message message = receive(deadline);
            if (message instanceof BacnetPacketCodec.ErrorMessage error
                    && error.invokeId() == invokeId
                    && error.serviceChoice() == BacnetPacketCodec.SERVICE_READ_PROPERTY) {
                throw new BacnetException("BACnet ReadProperty rejected for " + objectId + ":" + property);
            }
            if (message instanceof BacnetPacketCodec.ReadPropertyAckMessage ack
                    && ack.invokeId() == invokeId
                    && ack.request().objectId().equals(objectId)
                    && ack.request().property() == property) {
                return ack.value();
            }
        }
        throw new BacnetException("BACnet ReadProperty timed out for " + objectId + ":" + property);
    }

    public void writeProperty(
            BacnetObjectIdentifier objectId,
            BacnetPropertyIdentifier property,
            BacnetValue value
    ) throws BacnetException {
        ensureConnected();
        int invokeId = nextInvokeId();
        send(BacnetPacketCodec.encodeWritePropertyRequest(invokeId, objectId, property, value), remote);
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            BacnetPacketCodec.Message message = receive(deadline);
            if (message instanceof BacnetPacketCodec.ErrorMessage error
                    && error.invokeId() == invokeId
                    && error.serviceChoice() == BacnetPacketCodec.SERVICE_WRITE_PROPERTY) {
                throw new BacnetException("BACnet WriteProperty rejected for " + objectId + ":" + property);
            }
            if (message instanceof BacnetPacketCodec.SimpleAckMessage ack
                    && ack.invokeId() == invokeId
                    && ack.serviceChoice() == BacnetPacketCodec.SERVICE_WRITE_PROPERTY) {
                return;
            }
        }
        throw new BacnetException("BACnet WriteProperty timed out for " + objectId + ":" + property);
    }

    private BacnetPacketCodec.Message receive(long deadline) throws BacnetException {
        byte[] data = new byte[2048];
        DatagramPacket packet = new DatagramPacket(data, data.length);
        int remainingMs = (int) Math.max(1, deadline - System.currentTimeMillis());
        try {
            socket.setSoTimeout(remainingMs);
            socket.receive(packet);
            BacnetPacketCodec.Message message = BacnetPacketCodec.decode(packet.getData(), packet.getLength());
            if (packet.getSocketAddress() instanceof InetSocketAddress address) {
                lastSender = address;
            }
            if (message instanceof BacnetPacketCodec.IAmMessage iAm
                    && remoteDeviceId != null
                    && remoteDeviceId == iAm.deviceId()
                    && lastSender != null) {
                remote = lastSender;
            }
            return message;
        } catch (SocketTimeoutException e) {
            throw new BacnetException("BACnet UDP receive timed out", e);
        } catch (IOException e) {
            throw new BacnetException("BACnet UDP receive failed", e);
        }
    }

    /**
     * Next datagram during Who-Is. A foreign or malformed packet is skipped, including when decode
     * throws {@link IllegalArgumentException} for an object type or property this codec does not know.
     * Timeout and I/O errors still throw.
     */
    private BacnetPacketCodec.Message receiveDiscovery(long deadline) throws BacnetException {
        try {
            return receive(deadline);
        } catch (BacnetException e) {
            if (e.getCause() instanceof IOException) {
                throw e;
            }
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void send(byte[] data, SocketAddress address) throws BacnetException {
        try {
            socket.send(new DatagramPacket(data, data.length, address));
        } catch (IOException e) {
            throw new BacnetException("BACnet UDP send failed", e);
        }
    }

    private int nextInvokeId() {
        return invokeIds.getAndUpdate(current -> current == 255 ? 1 : current + 1);
    }

    private void ensureConnected() throws BacnetException {
        if (remote == null) {
            throw new BacnetException("BACnet remote device is not connected");
        }
    }

    @Override
    public void close() {
        socket.close();
    }
}
