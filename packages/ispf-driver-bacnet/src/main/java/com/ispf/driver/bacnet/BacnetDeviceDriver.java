package com.ispf.driver.bacnet;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.driver.DeviceDriver;
import com.ispf.driver.DriverConfigurationException;
import com.ispf.driver.DriverException;
import com.ispf.driver.DriverMetadata;
import com.ispf.driver.DriverPermanentException;
import com.ispf.driver.DriverPollTimestamps;
import com.ispf.driver.DriverTransientException;
import com.ispf.driver.DriverUnsupportedOperationException;
import com.ispf.driver.bacnet.codec.BacnetException;
import com.ispf.driver.bacnet.codec.BacnetIpClient;
import com.ispf.driver.bacnet.codec.BacnetObjectIdentifier;
import com.ispf.driver.bacnet.codec.BacnetObjectType;
import com.ispf.driver.bacnet.codec.BacnetPropertyIdentifier;
import com.ispf.driver.bacnet.codec.BacnetValue;

import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * BACnet/IP driver backed by the ISPF clean-room UDP codec.
 * <p>
 * Point mapping: {@code objectType:instance:property} e.g. {@code analog-input:1:present-value}.
 * A configured {@code remoteDeviceId} is checked. When it is omitted or blank, Who-Is on host:port learns the one answering device instance.
 * That learned instance is kept apart from the configured id and dropped on disconnect, including when object-name fails.
 * Static connect reads {@code device:<id>:object-name} and stays disconnected when the device does not answer.
 * A present-value poll also reads {@code reliability}. A timeout is remembered for the connection. An error is remembered only for that object.
 * {@code characterSet5} is {@code iso-8859-1} or {@code windows-1251}. Encoding 5 on the wire is ISO 8859-1; Desigo often puts Windows-1251 octets there.
 */
public class BacnetDeviceDriver implements DeviceDriver {

    private static final DriverMetadata METADATA = new DriverMetadata(
            "bacnet",
            "BACnet/IP Driver",
            "0.1.0",
            "Polls BACnet/IP devices and maps object properties to ISPF variables",
            "ISPF",
            Map.of(
                    "host", "127.0.0.1",
                    "port", "47808",
                    "localDeviceId", "1234",
                    "remoteDeviceId", "",
                    "discoveryMode", "static",
                    "timeoutMs", "5000",
                    "pollIntervalMs", "5000",
                    "characterSet5", "iso-8859-1"
            )
    );

    private static final DataSchema VALUE_SCHEMA = DataSchema.builder("bacnetValue")
            .field("value", FieldType.STRING)
            .field("property", FieldType.STRING)
            .field("unit", FieldType.STRING)
            .field("reliability", FieldType.STRING)
            .build();

    private DriverObject driverObject;
    private BacnetIpClient client;
    private String host = "127.0.0.1";
    private String bindAddress = "0.0.0.0";
    private int port = 47808;
    private int localDeviceId = 1234;
    /** Configured instance. Null when the setting is omitted or blank, which means Who-Is. */
    private Integer configuredRemoteDeviceId;
    /** Instance learned by Who-Is for this connection. Cleared on disconnect and when connect fails. */
    private Integer discoveredRemoteDeviceId;
    private String discoveryMode = "static";
    private int timeoutMs = 5000;
    private int bindPort = -1;
    private Charset characterSet5 = StandardCharsets.ISO_8859_1;
    private final Map<String, BacnetPoint> points = new ConcurrentHashMap<>();
    private final Map<String, String> unitCache = new ConcurrentHashMap<>();
    /** Set when a reliability read times out, so later polls do not wait out the timeout again. */
    private volatile boolean reliabilityUnsupported;
    /** Objects whose reliability read returned an error. Other objects on the device are still read. */
    private final Set<String> reliabilityUnsupportedObjects = ConcurrentHashMap.newKeySet();
    private volatile boolean connected;

    @Override
    public DriverMetadata metadata() {
        return METADATA;
    }

    @Override
    public void initialize(DriverObject driverObject) {
        this.driverObject = driverObject;
        readConfig("host", value -> host = value);
        readConfig("bindAddress", value -> bindAddress = value.trim());
        readConfig("port", value -> port = Integer.parseInt(value));
        readConfig("localDeviceId", value -> localDeviceId = Integer.parseInt(value));
        readConfig("remoteDeviceId", value -> configuredRemoteDeviceId = parseRemoteDeviceId(value));
        readConfig("discoveryMode", value -> discoveryMode = value.trim());
        readConfig("timeoutMs", value -> timeoutMs = Integer.parseInt(value));
        readConfig("bindPort", value -> bindPort = Integer.parseInt(value));
        readConfig("characterSet5", value -> characterSet5 = characterSet5(value));
    }

    /**
     * Blank means the id is unset (Who-Is), including when a bound variable holds {@code ""}.
     */
    private static Integer parseRemoteDeviceId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return Integer.parseInt(value.trim());
    }

    private static Charset characterSet5(String name) {
        String normalized = name.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        return switch (normalized) {
            case "iso-8859-1", "latin1", "latin-1" -> StandardCharsets.ISO_8859_1;
            case "windows-1251", "cp1251" -> Charset.forName("windows-1251");
            default -> throw new IllegalArgumentException(
                    "characterSet5 must be iso-8859-1 or windows-1251: " + name
            );
        };
    }

    @Override
    public void connect() throws DriverException {
        disconnect();
        try {
            client = new BacnetIpClient(bindAddress, bindPort, host, port, timeoutMs);
            int deviceId;
            if (configuredRemoteDeviceId == null) {
                deviceId = client.discoverAnyRemoteDevice();
            } else if (isWhoIsDiscovery()) {
                deviceId = client.discoverRemoteDevice(configuredRemoteDeviceId);
            } else {
                client.connectStatic(configuredRemoteDeviceId);
                deviceId = configuredRemoteDeviceId;
            }
            String deviceName = readDeviceName(deviceId);
            if (configuredRemoteDeviceId == null) {
                discoveredRemoteDeviceId = deviceId;
            }
            int reportedId = configuredRemoteDeviceId != null ? configuredRemoteDeviceId : discoveredRemoteDeviceId;
            connected = true;
            String message = "Connected to BACnet device " + reportedId + " at " + host + ":" + port;
            if (!deviceName.isBlank()) {
                message = message + " (" + deviceName + ")";
            }
            driverObject.log(DriverLogLevel.INFO, message);
        } catch (Exception e) {
            disconnect();
            String detail = e.getMessage() == null ? e.toString() : e.getMessage();
            throw new DriverTransientException(
                    "BACnet connect failed for local device " + localDeviceId + ": " + detail,
                    e
            );
        }
    }

    @Override
    public void disconnect() {
        connected = false;
        discoveredRemoteDeviceId = null;
        reliabilityUnsupported = false;
        reliabilityUnsupportedObjects.clear();
        unitCache.clear();
        closeClient();
    }

    @Override
    public boolean isConnected() {
        return connected && client != null && client.isConnected();
    }

    @Override
    public void readPoints(Map<String, String> pointMappings) throws DriverException {
        if (!isConnected()) {
            throw new DriverTransientException("Not connected");
        }
        points.clear();
        Instant observedAt = DriverPollTimestamps.pollTick();
        for (Map.Entry<String, String> entry : pointMappings.entrySet()) {
            BacnetPoint point = BacnetPoint.parse(entry.getValue());
            points.put(entry.getKey(), point);
            driverObject.updateVariable(entry.getKey(), readPoint(point), observedAt);
        }
    }

    @Override
    public void writePoint(String pointId, DataRecord value) throws DriverException {
        if (!isConnected()) {
            throw new DriverTransientException("Not connected");
        }
        BacnetPoint point = points.get(pointId);
        if (point == null) {
            throw new DriverConfigurationException("Unknown point: " + pointId);
        }
        if (!isWritable(point)) {
            throw new DriverUnsupportedOperationException("BACnet object type is read-only: " + point.objectType());
        }
        try {
            BacnetObjectIdentifier objectId = new BacnetObjectIdentifier(point.objectType(), point.instance());
            client.writeProperty(objectId, point.property(), encodeWriteValue(point, value));
            driverObject.updateVariable(pointId, readPoint(point), DriverPollTimestamps.pollTick());
        } catch (BacnetException e) {
            throw new DriverTransientException("BACnet write failed for point " + pointId, e);
        }
    }

    private static boolean isWritable(BacnetPoint point) {
        return point.objectType().isWritable() && point.property() == BacnetPropertyIdentifier.PRESENT_VALUE;
    }

    private static BacnetValue encodeWriteValue(BacnetPoint point, DataRecord value) throws DriverException {
        Object raw = value.firstRow().get("raw");
        if (raw == null) {
            raw = value.firstRow().get("value");
        }
        if (raw == null) {
            throw new DriverPermanentException("BACnet write requires value or raw field");
        }
        if (point.objectType().isAnalog()) {
            return new BacnetValue.RealValue((float) extractDouble(raw));
        }
        if (point.objectType().isBinary()) {
            return new BacnetValue.BinaryValue(extractBoolean(raw));
        }
        throw new DriverUnsupportedOperationException("Unsupported BACnet write type: " + point.objectType());
    }

    private static double extractDouble(Object raw) throws DriverException {
        if (raw instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(raw));
        } catch (NumberFormatException e) {
            throw new DriverPermanentException("BACnet write requires numeric value: " + raw, e);
        }
    }

    private static boolean extractBoolean(Object raw) {
        if (raw instanceof Boolean bool) {
            return bool;
        }
        String text = String.valueOf(raw).trim().toLowerCase(Locale.ROOT);
        return "true".equals(text) || "1".equals(text) || "on".equals(text) || "active".equals(text);
    }

    private DataRecord readPoint(BacnetPoint point) throws DriverException {
        try {
            BacnetObjectIdentifier objectId = new BacnetObjectIdentifier(point.objectType(), point.instance());
            BacnetValue rawValue = client.readProperty(objectId, point.property());
            Map<String, Object> fields = new LinkedHashMap<>();
            fields.put("value", BacnetValueDecoder.formatValue(rawValue, point, characterSet5));
            fields.put("property", point.property().protocolName());
            if (point.property() == BacnetPropertyIdentifier.PRESENT_VALUE
                    && BacnetValueDecoder.supportsUnitMetadata(point.objectType())) {
                String unit = readUnit(objectId);
                if (unit != null && !unit.isBlank()) {
                    fields.put("unit", unit);
                }
            }
            if (point.property() == BacnetPropertyIdentifier.PRESENT_VALUE) {
                String reliability = readReliability(objectId);
                if (!reliability.isBlank()) {
                    fields.put("reliability", reliability);
                }
            }
            return DataRecord.single(VALUE_SCHEMA, fields);
        } catch (BacnetException e) {
            throw new DriverTransientException("BACnet read failed for " + point, e);
        }
    }

    private String readUnit(BacnetObjectIdentifier objectId) {
        String cacheKey = objectId.toString();
        return unitCache.computeIfAbsent(cacheKey, key -> {
            try {
                BacnetValue rawUnits = client.readProperty(objectId, BacnetPropertyIdentifier.UNITS);
                if (rawUnits instanceof BacnetValue.UnsignedValue units) {
                    return BacnetValueDecoder.engineeringUnit(units.value());
                }
                if (rawUnits instanceof BacnetValue.EnumeratedValue units) {
                    return BacnetValueDecoder.engineeringUnit(units.value());
                }
                return "";
            } catch (BacnetException e) {
                return "";
            }
        });
    }

    private String readDeviceName(int deviceId) throws BacnetException {
        BacnetValue raw = client.readProperty(
                new BacnetObjectIdentifier(BacnetObjectType.DEVICE, deviceId),
                BacnetPropertyIdentifier.OBJECT_NAME
        );
        if (raw instanceof BacnetValue.CharacterStringValue text) {
            return BacnetValueDecoder.characterString(text, characterSet5);
        }
        return "";
    }

    private String readReliability(BacnetObjectIdentifier objectId) {
        if (reliabilityUnsupported) {
            return "";
        }
        String cacheKey = objectId.toString();
        if (reliabilityUnsupportedObjects.contains(cacheKey)) {
            return "";
        }
        try {
            BacnetValue raw = client.readProperty(objectId, BacnetPropertyIdentifier.RELIABILITY);
            if (raw instanceof BacnetValue.EnumeratedValue enumerated) {
                return BacnetValueDecoder.reliabilityName(enumerated.value());
            }
            if (raw instanceof BacnetValue.UnsignedValue unsigned) {
                return BacnetValueDecoder.reliabilityName(unsigned.value());
            }
            reliabilityUnsupportedObjects.add(cacheKey);
            return "";
        } catch (BacnetException e) {
            if (isTimeout(e)) {
                reliabilityUnsupported = true;
            } else {
                reliabilityUnsupportedObjects.add(cacheKey);
            }
            return "";
        } catch (RuntimeException e) {
            // decode throws IllegalArgumentException for an object type or property it does not know.
            reliabilityUnsupportedObjects.add(cacheKey);
            return "";
        }
    }

    private static boolean isTimeout(BacnetException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException) {
                return true;
            }
        }
        String message = error.getMessage();
        return message != null && message.contains("timed out");
    }

    private boolean isWhoIsDiscovery() {
        return "whoIs".equalsIgnoreCase(discoveryMode) || "who-is".equalsIgnoreCase(discoveryMode);
    }

    private void closeClient() {
        if (client != null) {
            client.close();
            client = null;
        }
    }

    private void readConfig(String name, java.util.function.Consumer<String> consumer) {
        String fromBinding = driverObject.configuration().get(name);
        if (fromBinding != null && !fromBinding.isBlank()) {
            consumer.accept(fromBinding.trim());
            return;
        }
        driverObject.getVariable(name).ifPresent(record -> {
            Object raw = record.firstRow().get("raw");
            if (raw == null) {
                raw = record.firstRow().get("value");
            }
            if (raw != null) {
                consumer.accept(raw.toString());
            }
        });
    }
}
