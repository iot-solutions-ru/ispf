package com.ispf.server.event;

import com.ispf.server.config.EventJournalProperties;
import com.ispf.server.platform.AutomationMetricsRecorder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Opt-in single-consumer JDBC spool. Each replica needs its own persistent directory. */
final class DurableEventQueue implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(DurableEventQueue.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path directory;
    private final int capacity;
    private final EventJournalBatchPersister persister;
    private final AutomationMetricsRecorder metrics;
    private final LinkedBlockingQueue<Path> pending = new LinkedBlockingQueue<>();
    private final Thread worker = Thread.ofPlatform().daemon().name("event-journal-durable").unstarted(this::run);
    private FileLock lock;
    private long sequence;
    private volatile boolean running;

    DurableEventQueue(EventJournalProperties properties, EventJournalBatchPersister persister,
                      AutomationMetricsRecorder metrics) {
        this.directory = Path.of(properties.getDurableDirectory());
        this.capacity = properties.getQueueCapacity();
        this.persister = persister;
        this.metrics = metrics;
    }

    synchronized void start() {
        try {
            Files.createDirectories(directory);
            FileChannel channel = FileChannel.open(directory.resolve(".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            try {
                lock = channel.tryLock();
                if (lock == null) throw new IllegalStateException("Event spool already in use");
                try (var files = Files.list(directory)) {
                    files.filter(path -> path.getFileName().toString().endsWith(".event"))
                            .sorted().forEach(pending::add);
                }
                for (Path path : pending) {
                    String name = path.getFileName().toString();
                    if (name.matches("[0-9]{13,18}-.*")) {
                        sequence = Math.max(sequence, Long.parseLong(name.substring(0, name.indexOf('-'))));
                    }
                }
                metrics.bindEventJournalQueue(pending);
                running = true;
                worker.start();
            } catch (IOException | RuntimeException e) {
                channel.close();
                throw e;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    synchronized void accept(EventJournalRecord record) {
        try {
            if (!running || pending.size() >= capacity) {
                throw new IllegalStateException("Event spool stopped or full");
            }
            sequence = Math.max(sequence + 1, System.currentTimeMillis());
            Path target = directory.resolve(sequence + "-" + UUID.randomUUID() + ".event");
            // Single producer under this monitor. A crash before rename leaves only an unacknowledged temp file.
            Path temp = directory.resolve(".writing");
            ByteBuffer data = ByteBuffer.wrap(mapper.writeValueAsBytes(record));
            try (FileChannel out = FileChannel.open(temp, StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                while (data.hasRemaining()) out.write(data);
                out.force(true);
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
            pending.add(target);
        } catch (IOException e) {
            metrics.recordEventJournalFailure();
            throw new UncheckedIOException(e);
        } catch (RuntimeException e) {
            metrics.recordEventJournalFailure();
            throw e;
        }
    }

    boolean isEmpty() {
        return pending.isEmpty();
    }

    private void quarantine(Path file, RuntimeException failure) throws IOException {
        Path rejected = directory.resolve("rejected");
        Files.createDirectories(rejected);
        Path destination = rejected.resolve(file.getFileName());
        if (Files.exists(destination)) destination = rejected.resolve(UUID.randomUUID() + ".event");
        Files.move(file, destination, StandardCopyOption.ATOMIC_MOVE);
        pending.remove();
        metrics.recordEventJournalFailure();
        log.error("Moved invalid event {} to {} for manual recovery", file.getFileName(), destination, failure);
    }

    private void run() {
        try {
            while (running) {
                Path file = pending.peek();
                if (file == null) {
                    Thread.sleep(100);
                    continue;
                }
                try {
                    byte[] data = Files.readAllBytes(file);
                    EventJournalRecord record;
                    try {
                        record = mapper.readValue(data, EventJournalRecord.class);
                        if (record == null || record.occurredAt() == null || record.id() == null
                                || record.objectPath() == null || record.eventName() == null
                                || record.level() == null) {
                            throw new IllegalArgumentException("Incomplete event");
                        }
                    } catch (RuntimeException malformed) {
                        quarantine(file, malformed);
                        continue;
                    }
                    try {
                        persister.replay(record);
                    } catch (org.springframework.dao.DataIntegrityViolationException | IllegalArgumentException invalid) {
                        quarantine(file, invalid);
                        continue;
                    }
                    Files.delete(file);
                    pending.remove();
                    metrics.recordEventJournalFlushed(1);
                } catch (IOException | RuntimeException failure) {
                    metrics.recordEventJournalRetry();
                    log.warn("Retaining event file {} for retry", file.getFileName(), failure);
                    // Keep the head in place on transient database or filesystem failures.
                    Thread.sleep(1000);
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } finally {
            try {
                lock.channel().close();
            } catch (IOException e) {
                log.warn("Could not close event spool lock", e);
            }
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            running = false;
        }
        worker.interrupt();
        try {
            worker.join(TimeUnit.SECONDS.toMillis(15));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
