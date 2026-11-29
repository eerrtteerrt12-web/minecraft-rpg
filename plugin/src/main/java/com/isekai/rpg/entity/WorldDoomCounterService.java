package com.isekai.rpg.entity;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.lang.ref.Cleaner;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Thread-safe global sentient-death doom counter and YAML persistence service
 * implementing EntityIntelligenceService per docs/RPG-세부-설계.md §5.
 *
 * Canonical persistence: <dataDir>/doom-state.yml
 * Legacy/doc alias sync: <dataDir>/world-doom.yml
 */
public class WorldDoomCounterService implements EntityIntelligenceService {

    public static final long DEFAULT_THRESHOLD = 10000L;
    public static final String PRIMARY_STATE_FILE = "doom-state.yml";
    public static final String LEGACY_STATE_FILE = "world-doom.yml";
    private static final int DEATH_FIELD_WIDTH = 16;
    private static final long IDLE_CLOSE_NANOS = 150_000_000L;

    private static final Cleaner CHANNEL_CLEANER = Cleaner.create();
    private static final ScheduledExecutorService IDLE_REAPER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "isekai-doom-io-reaper");
        t.setDaemon(true);
        return t;
    });

    private static final class ChannelHolder implements Runnable {
        private FileChannel channel;

        @Override
        public synchronized void run() {
            closeQuietly();
        }

        synchronized void set(FileChannel ch) {
            closeQuietly();
            this.channel = ch;
        }

        synchronized FileChannel get() {
            return channel;
        }

        synchronized void closeQuietly() {
            if (channel != null) {
                try {
                    channel.close();
                } catch (IOException ignored) {
                } finally {
                    channel = null;
                }
            }
        }
    }

    private final Path dataDir;
    private final EntityIntelligenceRegistry registry;
    private final Yaml yaml;
    private final ChannelHolder channelHolder = new ChannelHolder();
    private final Cleaner.Cleanable cleanable;

    private long threshold;
    private boolean thresholdPersisted;
    private long sentientDeaths;
    private boolean apocalypseTriggered;
    private boolean loopStopped;
    private long unsavedIncrements;
    private Map<String, Object> loadedEndgameData;
    private EndgameService endgameService;

    private byte[] cachedTailBytes;
    private ByteBuffer writeBuffer;
    private long lastWrittenLen = -1L;
    private long lastWriteNanos;
    private boolean idleCloseScheduled;
    private volatile boolean readOnlyNoop;

    public WorldDoomCounterService(Path dataDir, EntityIntelligenceRegistry registry) {
        this(dataDir, registry, false);
    }

    public WorldDoomCounterService(Path dataDir, EntityIntelligenceRegistry registry, boolean readOnlyNoop) {
        this.dataDir = Objects.requireNonNull(dataDir, "dataDir must not be null");
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.readOnlyNoop = readOnlyNoop;
        this.cleanable = CHANNEL_CLEANER.register(this, channelHolder);

        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setAllowUnicode(true);
        this.yaml = new Yaml(options);

        this.threshold = readThresholdFromDataDirConfig(dataDir);
        this.thresholdPersisted = false;
        this.sentientDeaths = 0L;
        this.apocalypseTriggered = false;
        this.loopStopped = false;
        this.unsavedIncrements = 0L;
        this.loadedEndgameData = new LinkedHashMap<>();

        loadState();
    }

    public synchronized void linkEndgameService(EndgameService service) {
        this.endgameService = service;
        this.cachedTailBytes = null;
        closeChannelLocked();
        if (service != null) {
            service.applyPersistedStateLocked(loadedEndgameData);
            if (apocalypseTriggered && service.getCorrosionStage() == 0 && !loopStopped && !service.isScientistDefeated()) {
                service.onApocalypseTriggeredLocked();
            }
        }
    }

    @Override
    public boolean isSentient(String entityKey) {
        return registry.isSentient(entityKey);
    }

    public synchronized void setReadOnlyNoop(boolean readOnlyNoop) {
        this.readOnlyNoop = readOnlyNoop;
        if (readOnlyNoop) {
            closeChannelLocked();
            this.unsavedIncrements = 0L;
        }
    }

    public boolean isReadOnlyNoop() {
        return readOnlyNoop;
    }

    @Override
    public synchronized long recordEntityDeath(String entityKey) {
        if (readOnlyNoop || apocalypseTriggered || loopStopped || !registry.isSentient(entityKey)) {
            return sentientDeaths;
        }
        sentientDeaths++;
        unsavedIncrements++;

        boolean justTriggered = false;
        if (sentientDeaths >= threshold) {
            apocalypseTriggered = true;
            justTriggered = true;
            if (endgameService != null) {
                endgameService.onApocalypseTriggeredLocked();
            }
        }

        if (justTriggered) {
            saveBothLocked();
            unsavedIncrements = 0L;
        } else {
            writeIncrementFastLocked();
            unsavedIncrements = 0L;
        }

        return sentientDeaths;
    }

    @Override
    public synchronized DoomCounterSnapshot getCounterSnapshot() {
        return new DoomCounterSnapshot(sentientDeaths, threshold, apocalypseTriggered, loopStopped);
    }

    public synchronized void syncConfiguredThreshold(long configuredThreshold) {
        if (readOnlyNoop || configuredThreshold <= 0L || thresholdPersisted) {
            return;
        }
        this.threshold = configuredThreshold;
        this.cachedTailBytes = null;
        closeChannelLocked();
        if (!apocalypseTriggered && !loopStopped && sentientDeaths >= this.threshold) {
            this.apocalypseTriggered = true;
            if (endgameService != null) {
                endgameService.onApocalypseTriggeredLocked();
            }
            saveBothLocked();
        }
    }

    public synchronized void setThreshold(long newThreshold) {
        if (readOnlyNoop) {
            return;
        }
        if (newThreshold <= 0L) {
            throw new IllegalArgumentException("threshold must be > 0: " + newThreshold);
        }
        this.threshold = newThreshold;
        this.thresholdPersisted = true;
        this.cachedTailBytes = null;
        closeChannelLocked();
        if (!apocalypseTriggered && !loopStopped && sentientDeaths >= this.threshold) {
            this.apocalypseTriggered = true;
            if (endgameService != null) {
                endgameService.onApocalypseTriggeredLocked();
            }
        }
        saveBothLocked();
    }

    public synchronized void stopLoop() {
        if (readOnlyNoop) {
            return;
        }
        if (!this.loopStopped) {
            this.loopStopped = true;
        }
        saveBothLocked();
        this.unsavedIncrements = 0L;
    }

    public synchronized void save() {
        if (readOnlyNoop) {
            this.unsavedIncrements = 0L;
            return;
        }
        saveBothLocked();
        this.unsavedIncrements = 0L;
    }

    public synchronized void flushIfDirty() {
        if (readOnlyNoop) {
            this.unsavedIncrements = 0L;
            return;
        }
        if (unsavedIncrements > 0L) {
            saveBothLocked();
            this.unsavedIncrements = 0L;
        }
    }

    public Path primaryStateFile() {
        return dataDir.resolve(PRIMARY_STATE_FILE);
    }

    public Path legacyStateFile() {
        return dataDir.resolve(LEGACY_STATE_FILE);
    }

    private long readThresholdFromDataDirConfig(Path dir) {
        Path cfgFile = dir.resolve("config.yml");
        if (!Files.isRegularFile(cfgFile)) {
            return DEFAULT_THRESHOLD;
        }
        try {
            String raw = Files.readString(cfgFile, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return DEFAULT_THRESHOLD;
            }
            Object parsed = yaml.load(raw);
            if (parsed instanceof Map<?, ?> root) {
                Object doomObj = root.get("doom");
                if (doomObj instanceof Map<?, ?> doomMap) {
                    long val = asLong(doomMap.get("sentient-death-threshold"), DEFAULT_THRESHOLD);
                    if (val > 0L) {
                        return val;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return DEFAULT_THRESHOLD;
    }

    private void loadState() {
        Path target = Files.isRegularFile(primaryStateFile()) ? primaryStateFile() : legacyStateFile();
        if (!Files.isRegularFile(target)) {
            return;
        }
        try {
            String raw = Files.readString(target, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return;
            }
            Object parsed = yaml.load(raw);
            if (!(parsed instanceof Map<?, ?> root)) {
                return;
            }
            this.sentientDeaths = Math.max(0L, asLong(root.get("sentientDeaths"), 0L));
            Object threshObj = root.get("threshold");
            if (threshObj instanceof Number n && n.longValue() > 0L) {
                this.threshold = n.longValue();
                this.thresholdPersisted = true;
            }
            this.apocalypseTriggered = asBool(root.get("apocalypseTriggered"), false);
            this.loopStopped = asBool(root.get("loopStopped"), false);

            Object endgameObj = root.get("endgame");
            if (endgameObj instanceof Map<?, ?> endgameMap) {
                Map<String, Object> copy = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : endgameMap.entrySet()) {
                    if (entry.getKey() != null) {
                        copy.put(String.valueOf(entry.getKey()), entry.getValue());
                    }
                }
                this.loadedEndgameData = copy;
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load doom state from " + target, ex);
        }
    }

    private Map<String, Object> buildStateMapLocked() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("sentientDeaths", sentientDeaths);
        root.put("threshold", threshold);
        root.put("apocalypseTriggered", apocalypseTriggered);
        root.put("loopStopped", loopStopped);
        if (endgameService != null) {
            root.put("endgame", endgameService.serializeStateLocked());
        } else if (loadedEndgameData != null && !loadedEndgameData.isEmpty()) {
            root.put("endgame", new LinkedHashMap<>(loadedEndgameData));
        }
        return root;
    }

    private byte[] getOrBuildTailBytesLocked() {
        if (cachedTailBytes == null) {
            Map<String, Object> tail = new LinkedHashMap<>();
            tail.put("threshold", threshold);
            tail.put("apocalypseTriggered", apocalypseTriggered);
            tail.put("loopStopped", loopStopped);
            if (endgameService != null) {
                tail.put("endgame", endgameService.serializeStateLocked());
            } else if (loadedEndgameData != null && !loadedEndgameData.isEmpty()) {
                tail.put("endgame", new LinkedHashMap<>(loadedEndgameData));
            }
            cachedTailBytes = yaml.dump(tail).getBytes(StandardCharsets.UTF_8);
        }
        return cachedTailBytes;
    }

    private void writeIncrementFastLocked() {
        try {
            byte[] tail = getOrBuildTailBytesLocked();
            String numStr = Long.toString(sentientDeaths);
            byte[] prefix = "sentientDeaths: ".getBytes(StandardCharsets.US_ASCII);
            int numFieldLen = Math.max(DEATH_FIELD_WIDTH, numStr.length());
            int totalLen = prefix.length + numFieldLen + 1 + tail.length;

            if (writeBuffer == null || writeBuffer.capacity() < totalLen) {
                writeBuffer = ByteBuffer.allocate(totalLen + 64);
            }
            writeBuffer.clear();
            writeBuffer.put(prefix);
            for (int i = 0; i < numStr.length(); i++) {
                writeBuffer.put((byte) numStr.charAt(i));
            }
            for (int i = numStr.length(); i < numFieldLen; i++) {
                writeBuffer.put((byte) ' ');
            }
            writeBuffer.put((byte) '\n');
            writeBuffer.put(tail);
            writeBuffer.flip();

            FileChannel ch = channelHolder.get();
            boolean newlyOpened = false;
            if (ch == null || !ch.isOpen()) {
                lastWrittenLen = -1L;
                Files.createDirectories(dataDir);
                ch = FileChannel.open(
                        primaryStateFile(),
                        StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE
                );
                channelHolder.set(ch);
                newlyOpened = true;
            }
            ch.position(0L);
            while (writeBuffer.hasRemaining()) {
                ch.write(writeBuffer);
            }
            if ((newlyOpened && ch.size() > totalLen) || (lastWrittenLen > totalLen)) {
                ch.truncate(totalLen);
            }
            lastWrittenLen = totalLen;
            lastWriteNanos = System.nanoTime();
            scheduleIdleCloseLocked();
        } catch (IOException ex) {
            closeChannelLocked();
            throw new IllegalStateException("Failed to write doom state to " + primaryStateFile(), ex);
        }
    }

    private void closeChannelLocked() {
        channelHolder.closeQuietly();
        lastWrittenLen = -1L;
    }

    private void scheduleIdleCloseLocked() {
        if (idleCloseScheduled) {
            return;
        }
        idleCloseScheduled = true;
        IDLE_REAPER.schedule(this::onIdleCheck, IDLE_CLOSE_NANOS, TimeUnit.NANOSECONDS);
    }

    private synchronized void onIdleCheck() {
        idleCloseScheduled = false;
        FileChannel ch = channelHolder.get();
        if (ch == null || !ch.isOpen()) {
            return;
        }
        long elapsed = System.nanoTime() - lastWriteNanos;
        if (elapsed >= IDLE_CLOSE_NANOS) {
            closeChannelLocked();
        } else {
            idleCloseScheduled = true;
            IDLE_REAPER.schedule(this::onIdleCheck, IDLE_CLOSE_NANOS - elapsed, TimeUnit.NANOSECONDS);
        }
    }

    private void saveBothLocked() {
        closeChannelLocked();
        cachedTailBytes = null;
        Map<String, Object> state = buildStateMapLocked();
        writeStateAtomically(primaryStateFile(), state);
        writeStateAtomically(legacyStateFile(), state);
    }

    private void writeStateAtomically(Path target, Map<String, Object> state) {
        try {
            Files.createDirectories(dataDir);
            String serialized = yaml.dump(state);
            Path tmp = dataDir.resolve(target.getFileName().toString() + ".tmp");
            Files.writeString(tmp, serialized, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write doom state to " + target, ex);
        }
    }

    private static long asLong(Object val, long fallback) {
        return val instanceof Number n ? n.longValue() : fallback;
    }

    private static boolean asBool(Object val, boolean fallback) {
        return val instanceof Boolean b ? b : fallback;
    }
}
