package codes.kooper.blockify.storage;

import org.bukkit.block.data.BlockData;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Global BlockData ↔ compact id mapping shared across views and packet builds.
 * Id 0 is reserved for "absent" (no virtual block).
 */
public final class BlockStateRegistry {
    private final ConcurrentHashMap<BlockData, Integer> toId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, BlockData> fromId = new ConcurrentHashMap<>();
    private final AtomicInteger nextId = new AtomicInteger(1);

    public int getOrCreateId(BlockData data) {
        if (data == null) {
            return 0;
        }
        return toId.computeIfAbsent(data, key -> {
            int id = nextId.getAndIncrement();
            if (id > Short.MAX_VALUE) {
                throw new IllegalStateException("BlockStateRegistry exceeded short id space");
            }
            fromId.put(id, key);
            return id;
        });
    }

    public short getOrCreateShortId(BlockData data) {
        return (short) getOrCreateId(data);
    }

    public BlockData getBlockData(int id) {
        if (id == 0) {
            return null;
        }
        return fromId.get(id);
    }

    public BlockData getBlockData(short id) {
        return getBlockData(id & 0xFFFF);
    }

    public void clear() {
        toId.clear();
        fromId.clear();
        nextId.set(1);
    }
}
