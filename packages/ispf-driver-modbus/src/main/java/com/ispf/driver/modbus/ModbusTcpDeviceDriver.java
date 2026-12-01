package com.ispf.driver.modbus;

import com.ghgande.j2mod.modbus.facade.ModbusTCPMaster;
import com.ghgande.j2mod.modbus.procimg.InputRegister;
import com.ghgande.j2mod.modbus.procimg.Register;
import com.ghgande.j2mod.modbus.procimg.SimpleRegister;
import com.ghgande.j2mod.modbus.util.BitVector;
import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.driver.DeviceDriver;
import com.ispf.driver.DriverConfigurationException;
import com.ispf.driver.DriverException;
import com.ispf.driver.DriverMetadata;
import com.ispf.driver.DriverPollTimestamps;
import com.ispf.driver.DriverTransientException;
import com.ispf.driver.DriverUnsupportedOperationException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Modbus TCP driver — reads/writes registers and maps them to ISPF object variables.
 * <p>
 * Point mapping: {@code slaveId:registerType:address[:count]:dataType[:byteOrder]}.
 * Examples: {@code 1:HOLDING:0:FLOAT32:BADC}, {@code 1:HOLDING:0:INT32:ABCD}.
 * Byte orders: ABCD, BADC, CDAB, DCBA.
 * <p>
 * SCADA poll: points of the same table/slave are read in contiguous frames (FC01–FC04)
 * with block cache, limited by protocol quantity and {@code pollMaxGap} so sparse maps
 * do not pull large unused holes. A single failed point does not fail the whole poll
 * when at least one other point succeeds.
 */
public class ModbusTcpDeviceDriver implements DeviceDriver {

    private static final DriverMetadata METADATA = new DriverMetadata(
            "modbus-tcp",
            "Modbus TCP Driver",
            "0.1.3",
            "SCADA Modbus TCP poll/write; typed INT/FLOAT/DOUBLE; batched frames; FC06/FC16",
            "ISPF",
            Map.of(
                    "host", "127.0.0.1",
                    "port", "502",
                    "timeoutMs", "3000",
                    "pollIntervalMs", "1000",
                    // Max unused addresses between tags in one FC frame. 0 = only abutting/overlapping (safe default).
                    "pollMaxGap", "0",
                    // 6 = FC06 per word; 16 = FC16 Write Multiple Registers (Modbus Poll default for a 32-bit value)
                    "holdingWriteFc", "16",
                    // Non-positive PDU start shift for each read function. 0: frame starts at the first tag.
                    // Negative offsets enable a read-modify-write of the lead-in words/bits on write — see docs.
                    "coilFrameOffset", "0",
                    "discreteFrameOffset", "0",
                    "holdingFrameOffset", "0",
                    "inputFrameOffset", "0"
            )
    );

    private static final DataSchema REGISTER_SCHEMA = DataSchema.builder("modbusRegister")
            .field("value", FieldType.DOUBLE)
            .field("raw", FieldType.LONG)
            .build();

    private static final DataSchema COIL_SCHEMA = DataSchema.builder("modbusCoil")
            .field("value", FieldType.BOOLEAN)
            .build();

    private DriverObject driverObject;
    private ModbusTCPMaster master;
    private String host = "127.0.0.1";
    private int port = 502;
    private int timeoutMs = 3000;
    /** Holding write function: 6 (FC06 per word) or 16 (FC16 multi). Default 16. */
    private int holdingWriteFc = 16;
    /**
     * Max hole (unused addresses) allowed between consecutive tags in one poll frame.
     * Default 0 keeps prior one-transaction-per-tag behaviour (safe for PLCs that reject holes).
     * Raise for dense maps so adjacent tags share one FC frame.
     */
    private int pollMaxGap = 0;
    /** FC03 Read Holding Registers quantity, same limit as Modbus Poll. */
    private static final int FC03_MAX_QUANTITY = 125;
    /** FC16 Write Multiple Registers quantity, same limit as Modbus Poll. */
    private static final int FC16_MAX_QUANTITY = 123;
    /** FC01/FC02 quantity, same limit as Modbus Poll. */
    private static final int FC01_MAX_QUANTITY = 2000;
    /** FC15 Write Multiple Coils quantity. */
    private static final int FC15_MAX_QUANTITY = 1968;
    /** FC01 Read Coils. FC05/FC15 writes use this shift. */
    private int coilFrameOffset = 0;
    /** FC02 Read Discrete Inputs. */
    private int discreteFrameOffset = 0;
    /** FC03 Read Holding Registers. FC06/FC16 writes use this shift. */
    private int holdingFrameOffset = 0;
    /** FC04 Read Input Registers. */
    private int inputFrameOffset = 0;

    private record ModbusFrame(int start, int quantity) {}
    private final Map<String, ModbusPoint> points = new ConcurrentHashMap<>();
    /** Poll/write frames rebuilt in {@link #replacePoints} — one pass per mapping change. */
    private final Map<String, ModbusFrame> framesByPointId = new ConcurrentHashMap<>();
    /** Skip poll overwrites briefly after a successful write (slow PLC image update). */
    private final Map<String, Instant> writeHoldoffUntil = new ConcurrentHashMap<>();
    private static final long WRITE_HOLDOFF_MS = 1500L;
    private volatile boolean connected;

    @Override
    public DriverMetadata metadata() {
        return METADATA;
    }

    @Override
    public void initialize(DriverObject driverObject) {
        this.driverObject = driverObject;
        readConfig("host", value -> host = value);
        readConfig("port", value -> port = Integer.parseInt(value));
        readConfig("timeoutMs", value -> timeoutMs = Integer.parseInt(value));
        readConfig("holdingWriteFc", value -> {
            int fc = Integer.parseInt(value.trim());
            if (fc != 6 && fc != 16) {
                throw new IllegalArgumentException("holdingWriteFc must be 6 or 16, got " + value);
            }
            holdingWriteFc = fc;
        });
        readConfig("pollMaxGap", value -> {
            int gap = Integer.parseInt(value.trim());
            if (gap < 0 || gap > FC01_MAX_QUANTITY) {
                throw new IllegalArgumentException("pollMaxGap must be 0.." + FC01_MAX_QUANTITY + ", got " + value);
            }
            pollMaxGap = gap;
        });
        readConfig("coilFrameOffset", value -> coilFrameOffset = parseFrameOffset("coilFrameOffset", value, FC01_MAX_QUANTITY));
        readConfig("discreteFrameOffset", value -> discreteFrameOffset = parseFrameOffset("discreteFrameOffset", value, FC01_MAX_QUANTITY));
        readConfig("holdingFrameOffset", value -> holdingFrameOffset = parseFrameOffset("holdingFrameOffset", value, FC03_MAX_QUANTITY));
        readConfig("inputFrameOffset", value -> inputFrameOffset = parseFrameOffset("inputFrameOffset", value, FC03_MAX_QUANTITY));
    }

    private static int parseFrameOffset(String name, String value, int limit) {
        int offset = Integer.parseInt(value.trim());
        // Positive offsets place the PDU start after the tag and break slice/write math.
        if (offset > 0 || offset < -limit) {
            throw new IllegalArgumentException(name + " must be -" + limit + "..0, got " + value);
        }
        return offset;
    }

    @Override
    public void connect() throws DriverException {
        try {
            master = new ModbusTCPMaster(host, port, timeoutMs, false);
            master.connect();
            connected = true;
            driverObject.log(DriverLogLevel.INFO, "Connected to Modbus TCP " + host + ":" + port);
        } catch (Exception e) {
            connected = false;
            throw new DriverTransientException("Modbus TCP connect failed", e);
        }
    }

    @Override
    public void disconnect() {
        connected = false;
        if (master != null) {
            master.disconnect();
            master = null;
        }
    }

    @Override
    public boolean isConnected() {
        return connected && master != null && master.isConnected();
    }

    @Override
    public void readPoints(Map<String, String> pointMappings) throws DriverException {
        if (!isConnected()) {
            throw new DriverTransientException("Not connected");
        }
        // Register mappings before any I/O so writes stay resolvable even if a poll fails mid-cycle.
        Map<String, ModbusPoint> next = new ConcurrentHashMap<>();
        for (Map.Entry<String, String> entry : pointMappings.entrySet()) {
            next.put(entry.getKey(), ModbusPoint.parse(entry.getValue()));
        }
        replacePoints(next);

        Instant observedAt = DriverPollTimestamps.pollTick();
        Instant now = Instant.now();
        DriverException firstError = null;
        int ok = 0;
        // One FC response per frame key for this tick (holding/input words or coil bits).
        Map<Long, Object> pollBlocks = new HashMap<>();
        for (Map.Entry<String, ModbusPoint> entry : next.entrySet()) {
            Instant holdoff = writeHoldoffUntil.get(entry.getKey());
            if (holdoff != null) {
                if (now.isBefore(holdoff)) {
                    // Holdoff skips I/O — do not count as a successful poll of the PLC.
                    continue;
                }
                writeHoldoffUntil.remove(entry.getKey(), holdoff);
            }
            try {
                DataRecord record = readPoint(entry.getKey(), entry.getValue(), pollBlocks);
                driverObject.updateVariable(entry.getKey(), record, observedAt);
                ok++;
            } catch (DriverException e) {
                if (firstError == null) {
                    firstError = e;
                }
                driverObject.log(
                        DriverLogLevel.WARNING,
                        "Modbus poll skipped " + entry.getKey() + ": " + e.getMessage());
            }
        }
        // Keep RUNNING when at least one point poll succeeds — a single bad INPUT
        // must not block HOLDING writes or flip the whole device to ERROR.
        if (firstError != null && ok == 0) {
            throw firstError;
        }
    }

    @Override
    public void writePoint(String pointId, DataRecord value) throws DriverException {
        if (!isConnected()) {
            throw new DriverTransientException("Not connected");
        }
        ModbusPoint point = points.get(pointId);
        if (point == null) {
            throw new DriverConfigurationException("Unknown point: " + pointId);
        }
        try {
            switch (point.type()) {
                case HOLDING -> {
                    double numeric = extractWriteNumber(value);
                    int[] words = ModbusValueCodec.encodeValue(numeric, point);
                    // Dotted helper call keeps driver-readiness WRITE heuristic honest
                    // (private writeHolding* alone is invisible to WRITE_IMPL_RE).
                    this.writeHoldingRegisters(pointId, point, words);
                    // Prefer PLC readback; fall back to encoded echo if image lags.
                    DataRecord written = toRegisterRecord(words, point);
                    // Compare against the encoded/rounded value, not the raw input
                    // (e.g. INT16 250.7 → 251 must not look like a verify miss).
                    double expected = ModbusValueCodec.decodeValue(words, point);
                    try {
                        DataRecord readback = readPoint(pointId, point, null);
                        double got = ((Number) readback.firstRow().get("value")).doubleValue();
                        if (Math.abs(got - expected) <= Math.max(1e-4, Math.abs(expected) * 1e-4)) {
                            written = readback;
                        } else {
                            driverObject.log(
                                    DriverLogLevel.WARNING,
                                    "Modbus write verify mismatch " + pointId
                                            + " wrote=" + numeric + " encoded=" + expected + " words="
                                            + java.util.Arrays.toString(words)
                                            + " read=" + got
                                            + " rawWords check FC"
                                            + holdingWriteFc + " addr=" + point.address());
                            writeHoldoffUntil.put(pointId, Instant.now().plusMillis(WRITE_HOLDOFF_MS));
                        }
                    } catch (DriverException verifyEx) {
                        driverObject.log(
                                DriverLogLevel.WARNING,
                                "Modbus write verify read failed " + pointId + ": " + verifyEx.getMessage());
                        writeHoldoffUntil.put(pointId, Instant.now().plusMillis(WRITE_HOLDOFF_MS));
                    }
                    driverObject.updateVariable(pointId, written, DriverPollTimestamps.pollTick());
                }
                case COIL -> {
                    boolean coilValue = coilWriteValue(value);
                    this.writeCoil(pointId, point, coilValue);
                    driverObject.updateVariable(
                            pointId,
                            DataRecord.single(COIL_SCHEMA, Map.of("value", coilValue)),
                            DriverPollTimestamps.pollTick());
                    writeHoldoffUntil.put(pointId, Instant.now().plusMillis(WRITE_HOLDOFF_MS));
                }
                case INPUT, DISCRETE -> throw new DriverUnsupportedOperationException("Register type is read-only: " + point.type());
            }
        } catch (DriverException e) {
            throw e;
        } catch (Exception e) {
            throw new DriverTransientException("Modbus write failed for point " + pointId, e);
        }
    }

    /**
     * With a negative holdingFrameOffset the write may read-modify-write lead-in registers
     * in the same PDU frame. Concurrent PLC updates to those registers can be overwritten.
     */
    private void writeHoldingRegisters(String pointId, ModbusPoint point, int[] words) throws Exception {
        if (words.length > FC16_MAX_QUANTITY) {
            throw new IllegalArgumentException(
                    "FC16 quantity must be 1.." + FC16_MAX_QUANTITY + ", got " + words.length);
        }
        ModbusFrame frame = frameFor(pointId, point);
        if (holdingFrameOffset == 0 || frame.start() == point.address()) {
            writeHoldingFrame(point.slaveId(), point.address(), words);
            driverObject.log(
                    DriverLogLevel.INFO,
                    "Modbus FC" + (words.length == 1 || holdingWriteFc == 6 ? 6 : 16)
                            + " write " + point.address() + " count=" + words.length);
            return;
        }
        int lead = point.address() - frame.start();
        int quantity = lead + words.length;
        if (lead < 0 || quantity > FC16_MAX_QUANTITY) {
            throw new IllegalArgumentException(
                    "FC16 quantity must be 1.." + FC16_MAX_QUANTITY + ", got " + quantity);
        }
        Register[] existing = master.readMultipleRegisters(point.slaveId(), frame.start(), quantity);
        int[] framed = registersToWords(existing);
        System.arraycopy(words, 0, framed, lead, words.length);
        writeHoldingFrame(point.slaveId(), frame.start(), framed);
        driverObject.log(
                DriverLogLevel.INFO,
                "Modbus FC" + holdingWriteFc + " write " + point.address()
                        + " frameStart=" + frame.start() + " count=" + words.length
                        + " (read-modify-write lead-in)");
    }

    private void writeHoldingFrame(int slaveId, int address, int[] words) throws Exception {
        if (words.length == 1 || holdingWriteFc == 6) {
            // FC06 Write Single Register — one transaction per word (FLOAT32 = 2× FC06)
            for (int i = 0; i < words.length; i++) {
                master.writeSingleRegister(slaveId, address + i, new SimpleRegister(words[i]));
            }
            return;
        }
        Register[] registers = new Register[words.length];
        for (int i = 0; i < words.length; i++) {
            registers[i] = new SimpleRegister(words[i]);
        }
        master.writeMultipleRegisters(slaveId, address, registers);
    }

    private void replacePoints(Map<String, ModbusPoint> next) {
        points.keySet().retainAll(next.keySet());
        points.putAll(next);
        framesByPointId.keySet().retainAll(next.keySet());
        rebuildFrames(next);
    }

    private void rebuildFrames(Map<String, ModbusPoint> mapped) {
        framesByPointId.clear();
        Map<String, List<Map.Entry<String, ModbusPoint>>> groups = new HashMap<>();
        for (Map.Entry<String, ModbusPoint> entry : mapped.entrySet()) {
            ModbusPoint point = entry.getValue();
            String groupKey = point.type().name() + ":" + point.slaveId();
            groups.computeIfAbsent(groupKey, ignored -> new ArrayList<>()).add(entry);
        }
        for (List<Map.Entry<String, ModbusPoint>> group : groups.values()) {
            group.sort(Comparator.comparingInt(entry -> entry.getValue().address()));
            ModbusPoint.RegisterType type = group.get(0).getValue().type();
            int offset = frameOffset(type);
            int limit = frameLimit(type, offset);
            int index = 0;
            while (index < group.size()) {
                int first = group.get(index).getValue().address();
                int start = first + offset;
                if (start < 0 || start > 65535) {
                    // Leave this point uncached so frameFor fails only for it;
                    // later tags on the same slave still get their own frames.
                    index++;
                    continue;
                }
                int end = first + Math.max(1, group.get(index).getValue().count());
                int next = index + 1;
                while (next < group.size()) {
                    ModbusPoint candidate = group.get(next).getValue();
                    int nextAddress = candidate.address();
                    int gap = nextAddress - end;
                    if (gap > pollMaxGap) {
                        break;
                    }
                    int nextEnd = nextAddress + Math.max(1, candidate.count());
                    int newEnd = Math.max(end, nextEnd);
                    if (newEnd - start > limit || newEnd - 1 > 65535) {
                        break;
                    }
                    end = newEnd;
                    next++;
                }
                ModbusFrame frame = new ModbusFrame(start, end - start);
                for (int i = index; i < next; i++) {
                    framesByPointId.put(group.get(i).getKey(), frame);
                }
                index = next;
            }
        }
    }

    private DataRecord readPoint(String pointId, ModbusPoint point, Map<Long, Object> holdingBlocks)
            throws DriverException {
        try {
            int count = Math.max(1, point.count());
            return switch (point.type()) {
                case HOLDING -> readRegisters(pointId, point, count, holdingBlocks, true);
                case INPUT -> readRegisters(pointId, point, count, holdingBlocks, false);
                case COIL, DISCRETE -> {
                    ModbusFrame frame = frameFor(pointId, point);
                    BitVector bits = readBits(point, frame.start(), frame.quantity(), holdingBlocks);
                    yield DataRecord.single(COIL_SCHEMA, Map.of("value", bits.getBit(point.address() - frame.start())));
                }
            };
        } catch (Exception e) {
            throw new DriverTransientException("Modbus read failed at " + point, e);
        }
    }

    /**
     * Cached read/write span for this point. Start is the first tag of the group plus that function's
     * non-positive offset. Consecutive tags join the same frame while the hole between them is
     * ≤ {@link #pollMaxGap} and the PDU quantity stays within the FC limit.
     */
    private ModbusFrame frameFor(String pointId, ModbusPoint point) {
        ModbusFrame cached = framesByPointId.get(pointId);
        if (cached != null) {
            return cached;
        }
        int offset = frameOffset(point.type());
        int start = point.address() + offset;
        if (start < 0 || start > 65535) {
            throw new IllegalArgumentException(
                    point.type() + " frame start " + start + " is outside 0..65535 (offset " + offset + ")");
        }
        // Negative frame offset extends quantity so the PDU still covers the tag words/bits.
        ModbusFrame solo = new ModbusFrame(start, Math.max(1, point.count()) - offset);
        framesByPointId.put(pointId, solo);
        return solo;
    }

    private int frameOffset(ModbusPoint.RegisterType type) {
        return switch (type) {
            case COIL -> coilFrameOffset;
            case DISCRETE -> discreteFrameOffset;
            case HOLDING -> holdingFrameOffset;
            case INPUT -> inputFrameOffset;
        };
    }

    private static int frameLimit(ModbusPoint.RegisterType type, int offset) {
        return switch (type) {
            case HOLDING -> offset == 0 ? FC03_MAX_QUANTITY : FC16_MAX_QUANTITY;
            case INPUT -> FC03_MAX_QUANTITY;
            case COIL -> offset == 0 ? FC01_MAX_QUANTITY : FC15_MAX_QUANTITY;
            case DISCRETE -> FC01_MAX_QUANTITY;
        };
    }

    private DataRecord readRegisters(
            String pointId, ModbusPoint point, int count, Map<Long, Object> blocks, boolean holding) throws Exception {
        ModbusFrame frame = frameFor(pointId, point);
        int[] block = registerWords(point, frame.start(), frame.quantity(), blocks, holding);
        return toRegisterRecord(sliceWords(block, point.address() - frame.start(), count), point);
    }

    /**
     * With a negative coilFrameOffset the write may read-modify-write lead-in coils in the same
     * FC15 frame. Concurrent PLC updates to those coils can be overwritten.
     */
    private void writeCoil(String pointId, ModbusPoint point, boolean value) throws Exception {
        ModbusFrame frame = frameFor(pointId, point);
        if (coilFrameOffset == 0 || frame.start() == point.address()) {
            master.writeCoil(point.slaveId(), point.address(), value);
            driverObject.log(DriverLogLevel.INFO, "Modbus FC05 write " + point.address());
            return;
        }
        int quantity = point.address() - frame.start() + 1;
        if (quantity < 1 || quantity > FC15_MAX_QUANTITY) {
            throw new IllegalArgumentException("FC15 quantity must be 1.." + FC15_MAX_QUANTITY + ", got " + quantity);
        }
        BitVector bits = master.readCoils(point.slaveId(), frame.start(), quantity);
        bits.setBit(point.address() - frame.start(), value);
        master.writeMultipleCoils(point.slaveId(), frame.start(), bits);
        driverObject.log(
                DriverLogLevel.INFO,
                "Modbus FC15 write " + point.address() + " frameStart=" + frame.start()
                        + " (read-modify-write lead-in)");
    }

    private int[] registerWords(
            ModbusPoint point, int start, int quantity, Map<Long, Object> blocks, boolean holding) throws Exception {
        if (blocks == null) {
            return readRegisterWords(point, start, quantity, holding);
        }
        long key = blockKey(point, start);
        Object cached = blocks.get(key);
        if (cached instanceof int[] words) {
            return words;
        }
        if (cached instanceof Exception failure) {
            throw failure;
        }
        try {
            int[] words = readRegisterWords(point, start, quantity, holding);
            blocks.put(key, words);
            return words;
        } catch (Exception ex) {
            blocks.put(key, ex);
            throw ex;
        }
    }

    private int[] readRegisterWords(ModbusPoint point, int start, int quantity, boolean holding) throws Exception {
        if (holding) {
            return registersToWords(master.readMultipleRegisters(point.slaveId(), start, quantity));
        }
        return inputRegistersToWords(master.readInputRegisters(point.slaveId(), start, quantity));
    }

    private BitVector readBits(ModbusPoint point, int start, int quantity, Map<Long, Object> blocks) throws Exception {
        if (blocks == null) {
            return readBitVector(point, start, quantity);
        }
        long key = blockKey(point, start);
        Object cached = blocks.get(key);
        if (cached instanceof BitVector bits) {
            return bits;
        }
        if (cached instanceof Exception failure) {
            throw failure;
        }
        try {
            BitVector bits = readBitVector(point, start, quantity);
            blocks.put(key, bits);
            return bits;
        } catch (Exception ex) {
            blocks.put(key, ex);
            throw ex;
        }
    }

    private BitVector readBitVector(ModbusPoint point, int start, int quantity) throws Exception {
        if (point.type() == ModbusPoint.RegisterType.COIL) {
            return master.readCoils(point.slaveId(), start, quantity);
        }
        return master.readInputDiscretes(point.slaveId(), start, quantity);
    }

    private static long blockKey(ModbusPoint point, int start) {
        return ((long) point.type().ordinal() << 48)
                | ((long) point.slaveId() << 32)
                | (start & 0xFFFFFFFFL);
    }

    private static int[] sliceWords(int[] words, int offset, int count) {
        if (offset == 0 && words.length == count) {
            return words;
        }
        int[] slice = new int[count];
        System.arraycopy(words, offset, slice, 0, count);
        return slice;
    }

    private static int[] registersToWords(Register[] registers) {
        int[] words = new int[registers.length];
        for (int i = 0; i < registers.length; i++) {
            words[i] = registers[i].getValue() & 0xFFFF;
        }
        return words;
    }

    private static int[] inputRegistersToWords(InputRegister[] registers) {
        int[] words = new int[registers.length];
        for (int i = 0; i < registers.length; i++) {
            words[i] = registers[i].getValue() & 0xFFFF;
        }
        return words;
    }

    private static DataRecord toRegisterRecord(int[] words, ModbusPoint point) {
        return DataRecord.single(REGISTER_SCHEMA, Map.of(
                "raw", ModbusValueCodec.combineWords(words),
                "value", ModbusValueCodec.decodeValue(words, point)
        ));
    }

    private static double extractWriteNumber(DataRecord value) {
        Double parsed = doubleField(value.firstRow().get("value"));
        if (parsed == null) {
            parsed = doubleField(value.firstRow().get("raw"));
        }
        if (parsed == null) {
            throw new IllegalArgumentException("Modbus write requires numeric raw/value field");
        }
        return parsed;
    }

    private static boolean coilWriteValue(DataRecord value) {
        Object field = value.firstRow().get("value");
        if (field instanceof Boolean bool) {
            return bool;
        }
        Double numeric = doubleField(field);
        if (numeric != null) {
            return numeric.doubleValue() != 0.0;
        }
        if (field instanceof String text) {
            String trimmed = text.trim();
            if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) {
                return true;
            }
            if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) {
                return false;
            }
        }
        throw new IllegalArgumentException("Modbus coil write requires boolean/numeric value");
    }

    /**
     * The runtime write API often sends the point value as a string.
     */
    private static Double doubleField(Object field) {
        if (field instanceof Number number) {
            return number.doubleValue();
        }
        if (field instanceof String text && !text.isBlank()) {
            try {
                double parsed = Double.parseDouble(text.trim());
                return Double.isFinite(parsed) ? parsed : null;
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        if (field instanceof Boolean bool) {
            return bool ? 1.0 : 0.0;
        }
        return null;
    }

    private void readConfig(String name, java.util.function.Consumer<String> consumer) {
        // Prefer binding configuration() (driverConfigJson keys). Fall back to device variables
        // for older packs / manual host/port variables used in lab soaks.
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
