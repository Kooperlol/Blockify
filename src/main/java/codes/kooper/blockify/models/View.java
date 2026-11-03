package codes.kooper.blockify.models;

import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.storage.BlockSection;
import codes.kooper.blockify.storage.BlockStateRegistry;
import codes.kooper.blockify.storage.SectionKey;
import codes.kooper.blockify.types.BlockifyChunk;
import codes.kooper.blockify.types.BlockifyPosition;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

@Getter
@Setter
public class View {
    @Getter(AccessLevel.NONE)
    private final ConcurrentHashMap<Long, BlockSection> sections = new ConcurrentHashMap<>();
    @Getter(AccessLevel.NONE)
    private final Set<UUID> subscribers = ConcurrentHashMap.newKeySet();
    private final Stage stage;
    private final String name;
    private int zIndex;
    private boolean breakable;
    private boolean placeable;
    private Pattern pattern;
    private int[] columnTop;
    private int mapMinX;
    private int mapMinZ;
    private int mapSizeX;
    private int mapSizeZ;

    public View(String name, Stage stage, Pattern pattern, boolean breakable) {
        this.name = name;
        this.stage = stage;
        this.breakable = breakable;
        this.pattern = pattern;
        this.zIndex = 0;
    }

    private Blockify blockify() {
        return stage.getBlockify();
    }

    private BlockStateRegistry registry() {
        return blockify().getBlockStateRegistry();
    }

    public boolean isSubscribed(Player player) {
        return subscribers.contains(player.getUniqueId());
    }

    public boolean isSubscribed(UUID playerId) {
        return subscribers.contains(playerId);
    }

    public Set<UUID> getSubscribers() {
        return Collections.unmodifiableSet(subscribers);
    }

    public Set<Player> getOnlineSubscribers() {
        Set<Player> online = new HashSet<>();
        for (UUID id : subscribers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && player.isOnline()) {
                online.add(player);
            }
        }
        return online;
    }

    /**
     * Subscribe a player to this view and send its blocks to them only.
     */
    public void subscribe(Player player) {
        if (!subscribers.add(player.getUniqueId())) {
            return;
        }
        blockify().getBlockChangeManager().onViewSubscribed(player, this);
    }

    /**
     * Subscribe without scheduling a chunk rewrite. Caller must send visuals.
     */
    public void subscribeSilent(Player player) {
        if (!subscribers.add(player.getUniqueId())) {
            return;
        }
        blockify().getBlockChangeManager().onViewSubscribedSilent(player, this);
    }

    /**
     * Unsubscribe a player and refresh the chunks they no longer should see from this view.
     */
    public void unsubscribe(Player player) {
        if (!subscribers.remove(player.getUniqueId())) {
            return;
        }
        blockify().getBlockChangeManager().onViewUnsubscribed(player, this);
    }

    /**
     * Remove subscription without sending packets (used on quit / destroy).
     */
    public void unsubscribeSilent(UUID playerId) {
        subscribers.remove(playerId);
        blockify().getBlockChangeManager().removeViewSubscription(playerId, this);
    }

    public void destroy() {
        // On disable/shutdown, skip packet restores — Bukkit rejects new tasks while the host is disabled.
        boolean silent = !blockify().isEnabled() || !blockify().getHost().isEnabled();
        for (UUID id : new HashSet<>(subscribers)) {
            Player player = Bukkit.getPlayer(id);
            if (!silent && player != null) {
                unsubscribe(player);
            } else {
                unsubscribeSilent(id);
            }
        }
        sections.clear();
        clearColumns();
        stage.mutableViews().remove(this);
    }

    public BlockifyPosition getHighestBlock(int x, int z) {
        ensureHeightmap();
        int top = columnTopAt(x, z);
        if (top == Integer.MIN_VALUE) {
            return null;
        }
        return new BlockifyPosition(x, top, z);
    }

    public BlockifyPosition getHighestBlock(int x, int start, int z) {
        ensureHeightmap();
        int top = columnTopAt(x, z);
        if (top != Integer.MIN_VALUE && top <= start) {
            return new BlockifyPosition(x, top, z);
        }
        int minY = stage.getMinPosition().getY();
        for (int y = start; y >= minY; y--) {
            if (isSolidId(blockIdAt(x, y, z))) {
                return new BlockifyPosition(x, y, z);
            }
        }
        return null;
    }

    public BlockifyPosition getLowestBlock(int x, int z) {
        for (int y = stage.getMinPosition().getY(); y <= stage.getMaxPosition().getY(); y++) {
            BlockifyPosition position = new BlockifyPosition(x, y, z);
            BlockData data = getBlock(position);
            if (data != null && data.getMaterial().isSolid()) {
                return position;
            }
        }
        return null;
    }

    public void removeBlock(BlockifyPosition position) {
        if (!clearBlockInternal(position)) {
            return;
        }
        notifySubscribers(position, null);
    }

    /**
     * Remove virtual blocks and sync viewers via Paper multi-block change.
     */
    public void removeBlocks(Set<BlockifyPosition> positions) {
        Set<BlockifyPosition> changed = new HashSet<>();
        for (BlockifyPosition position : positions) {
            if (clearBlockInternal(position)) {
                changed.add(position);
            }
        }
        if (!changed.isEmpty()) {
            notifySubscribers(changed);
        }
    }

    /**
     * Clear virtual blocks without notifying viewers. Caller must send visuals (e.g. immediate multi-block).
     *
     * @return number of blocks actually removed
     */
    public int removeBlocksSilent(Set<BlockifyPosition> positions) {
        int removed = 0;
        for (BlockifyPosition position : positions) {
            if (clearBlockInternal(position)) {
                removed++;
            }
        }
        return removed;
    }

    /**
     * @deprecated Rewrite flag is ignored; always uses multi-block change.
     */
    @Deprecated
    public void removeBlocks(Set<BlockifyPosition> positions, boolean preferChunkRewrite) {
        removeBlocks(positions);
    }

    public void removeAllBlocks() {
        Set<BlockifyPosition> positions = new HashSet<>();
        forEachBlock((position, ignored) -> positions.add(position));
        sections.clear();
        for (Player viewer : getOnlineSubscribers()) {
            blockify().getBlockChangeManager().sendImmediateMultiBlockChange(viewer, positions);
        }
    }

    /**
     * Clear virtual storage without notifying viewers. Caller must mark chunks dirty.
     */
    public void removeAllBlocksSilent() {
        sections.clear();
        clearColumns();
    }

    /**
     * Clear one cell. Returns the previous block, or null if it was empty.
     */
    public BlockData clearAt(int x, int y, int z) {
        short id = blockIdAt(x, y, z);
        if (id == 0) {
            return null;
        }
        writeId(x, y, z, (short) 0);
        dropColumn(x, y, z);
        return registry().getBlockData(id);
    }

    public BlockData blockAt(int x, int y, int z) {
        short id = blockIdAt(x, y, z);
        return id == 0 ? null : registry().getBlockData(id);
    }

    /**
     * Fill a solid cuboid from the current pattern without allocating a position per block.
     *
     * @return number of cells written
     */
    public int fillCuboid(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            return 0;
        }
        ensureHeightmap();
        boolean allSolid = patternAllSolid();
        BlockStateRegistry states = registry();
        int count = 0;
        for (int y = minY; y <= maxY; y++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int x = minX; x <= maxX; x++) {
                    BlockData data = pattern.getRandomBlockData();
                    writeId(x, y, z, states.getOrCreateShortId(data));
                    if (!allSolid && data.getMaterial().isSolid()) {
                        raiseColumn(x, z, y);
                    }
                    count++;
                }
            }
        }
        if (allSolid) {
            for (int x = minX; x <= maxX; x++) {
                for (int z = minZ; z <= maxZ; z++) {
                    raiseColumn(x, z, maxY);
                }
            }
        }
        return count;
    }

    public void addBlock(BlockifyPosition position) {
        BlockData newData = pattern.getRandomBlockData();
        putBlockInternal(position, newData);
        notifySubscribers(position, newData);
    }

    public void addBlocks(Set<BlockifyPosition> positions) {
        Set<BlockifyPosition> changed = new HashSet<>();
        for (BlockifyPosition position : positions) {
            putBlockInternal(position, pattern.getRandomBlockData());
            changed.add(position);
        }
        if (!changed.isEmpty()) {
            notifySubscribers(changed);
        }
    }

    public boolean hasBlock(BlockifyPosition position) {
        return getBlockId(position) != 0;
    }

    public boolean hasBlocks(Set<BlockifyPosition> positions) {
        for (BlockifyPosition position : positions) {
            if (!hasBlock(position)) {
                return false;
            }
        }
        return true;
    }

    public BlockData getBlock(BlockifyPosition position) {
        return registry().getBlockData(getBlockId(position));
    }

    public short getBlockId(BlockifyPosition position) {
        long key = SectionKey.of(position);
        BlockSection section = sections.get(key);
        if (section == null) {
            return 0;
        }
        int localX = position.getX() & 15;
        int localY = position.getY() & 15;
        int localZ = position.getZ() & 15;
        return section.get(localX, localY, localZ);
    }

    public boolean hasChunk(int x, int z) {
        for (Long key : sections.keySet()) {
            if (SectionKey.chunkX(key) == x && SectionKey.chunkZ(key) == z) {
                return true;
            }
        }
        return false;
    }

    public boolean intersectsChunk(BlockifyChunk chunk) {
        return hasChunk(chunk.x(), chunk.z());
    }

    public Set<BlockifyChunk> getOccupiedChunks() {
        Set<BlockifyChunk> chunks = new HashSet<>();
        for (Long key : sections.keySet()) {
            chunks.add(SectionKey.toChunk(key));
        }
        return chunks;
    }

    public Map<Long, BlockSection> getSections() {
        return Collections.unmodifiableMap(sections);
    }

    /**
     * Iterate all non-empty virtual blocks in this view.
     */
    public void forEachBlock(BiConsumer<BlockifyPosition, BlockData> consumer) {
        BlockStateRegistry registry = registry();
        for (Map.Entry<Long, BlockSection> entry : sections.entrySet()) {
            long key = entry.getKey();
            BlockSection section = entry.getValue();
            if (section.isEmpty()) {
                continue;
            }
            int chunkX = SectionKey.chunkX(key);
            int chunkZ = SectionKey.chunkZ(key);
            int baseY = SectionKey.sectionY(key) << 4;
            short[] data = section.getData();
            if (data == null) {
                continue;
            }
            for (int i = 0; i < data.length; i++) {
                short id = data[i];
                if (id == 0) {
                    continue;
                }
                int localY = (i >> 8) & 15;
                int localZ = (i >> 4) & 15;
                int localX = i & 15;
                BlockifyPosition position = new BlockifyPosition(
                        (chunkX << 4) + localX,
                        baseY + localY,
                        (chunkZ << 4) + localZ
                );
                consumer.accept(position, registry.getBlockData(id));
            }
        }
    }

    public void setBlocks(Set<BlockifyPosition> positions, BlockData blockData) {
        Set<BlockifyPosition> changed = new HashSet<>();
        for (BlockifyPosition position : positions) {
            if (hasBlock(position)) {
                putBlockInternal(position, blockData);
                changed.add(position);
            }
        }
        if (!changed.isEmpty()) {
            notifySubscribers(changed);
        }
    }

    public void setBlock(BlockifyPosition position, BlockData blockData) {
        if (!hasBlock(position)) {
            return;
        }
        putBlockInternal(position, blockData);
        notifySubscribers(position, blockData);
    }

    /**
     * Replace an existing virtual block without notifying viewers. Caller must send visuals.
     */
    public void setBlockSilent(BlockifyPosition position, BlockData blockData) {
        if (!hasBlock(position)) {
            return;
        }
        putBlockInternal(position, blockData);
    }

    /**
     * Place or replace a block even if it did not previously exist.
     */
    public void putBlock(BlockifyPosition position, BlockData blockData) {
        putBlockInternal(position, blockData);
        notifySubscribers(position, blockData);
    }

    /**
     * Place or replace a block without notifying viewers. Caller must flush visuals.
     */
    public void putBlockSilent(BlockifyPosition position, BlockData blockData) {
        putBlockInternal(position, blockData);
    }

    public void putBlocks(Set<BlockifyPosition> positions, BlockData blockData) {
        for (BlockifyPosition position : positions) {
            putBlockInternal(position, blockData);
        }
        notifySubscribers(positions);
    }

    public void resetBlock(BlockifyPosition position) {
        if (!hasBlock(position)) {
            return;
        }
        BlockData newData = pattern.getRandomBlockData();
        putBlockInternal(position, newData);
        notifySubscribers(position, newData);
    }

    public void resetBlocks(Set<BlockifyPosition> positions) {
        Set<BlockifyPosition> changed = new HashSet<>();
        for (BlockifyPosition position : positions) {
            if (hasBlock(position)) {
                putBlockInternal(position, pattern.getRandomBlockData());
                changed.add(position);
            }
        }
        if (!changed.isEmpty()) {
            notifySubscribers(changed);
        }
    }

    public void resetViewBlocks() {
        Set<BlockifyPosition> changed = new HashSet<>();
        forEachBlock((position, ignored) -> {
            putBlockInternal(position, pattern.getRandomBlockData());
            changed.add(position);
        });
        if (!changed.isEmpty()) {
            notifySubscribers(changed);
        }
    }

    public void changePattern(Pattern pattern) {
        this.pattern = pattern;
    }

    private void putBlockInternal(BlockifyPosition position, BlockData blockData) {
        if (blockData.getMaterial().isAir()) {
            for (UUID subscriber : subscribers) {
                blockify().getStageManager().getMineView(subscriber).ifPresent(view -> view.addAirBlock(1));
            }
        }

        short id = registry().getOrCreateShortId(blockData);
        writeId(position.getX(), position.getY(), position.getZ(), id);
        if (blockData.getMaterial().isAir() || !blockData.getMaterial().isSolid()) {
            dropColumn(position.getX(), position.getY(), position.getZ());
        } else {
            raiseColumn(position.getX(), position.getZ(), position.getY());
        }
    }

    private boolean clearBlockInternal(BlockifyPosition position) {
        if (blockIdAt(position.getX(), position.getY(), position.getZ()) == 0) {
            return false;
        }
        writeId(position.getX(), position.getY(), position.getZ(), (short) 0);
        dropColumn(position.getX(), position.getY(), position.getZ());
        return true;
    }

    private void writeId(int x, int y, int z, short id) {
        long key = SectionKey.of(x >> 4, y >> 4, z >> 4);
        BlockSection section = sections.computeIfAbsent(key, k -> new BlockSection());
        section.set(x & 15, y & 15, z & 15, id);
        if (section.isEmpty()) {
            sections.remove(key, section);
        }
    }

    private short blockIdAt(int x, int y, int z) {
        long key = SectionKey.of(x >> 4, y >> 4, z >> 4);
        BlockSection section = sections.get(key);
        if (section == null) {
            return 0;
        }
        return section.get(x & 15, y & 15, z & 15);
    }

    private boolean patternAllSolid() {
        BlockData[] data = pattern.getBlockDataArray();
        if (data == null || data.length == 0) {
            return false;
        }
        for (BlockData blockData : data) {
            if (blockData == null || !blockData.getMaterial().isSolid()) {
                return false;
            }
        }
        return true;
    }

    private boolean isSolidId(short id) {
        if (id == 0) {
            return false;
        }
        BlockData data = registry().getBlockData(id);
        return data != null && data.getMaterial().isSolid();
    }

    private void ensureHeightmap() {
        if (columnTop != null) {
            return;
        }
        BlockifyPosition min = stage.getMinPosition();
        BlockifyPosition max = stage.getMaxPosition();
        mapMinX = min.getX();
        mapMinZ = min.getZ();
        mapSizeX = max.getX() - min.getX() + 1;
        mapSizeZ = max.getZ() - min.getZ() + 1;
        if (mapSizeX <= 0 || mapSizeZ <= 0) {
            columnTop = new int[0];
            return;
        }
        columnTop = new int[mapSizeX * mapSizeZ];
        Arrays.fill(columnTop, Integer.MIN_VALUE);
        if (!sections.isEmpty()) {
            rebuildColumns();
        }
    }

    private void rebuildColumns() {
        BlockStateRegistry states = registry();
        for (Map.Entry<Long, BlockSection> entry : sections.entrySet()) {
            short[] data = entry.getValue().copyData();
            if (data == null) {
                continue;
            }
            long key = entry.getKey();
            int chunkX = SectionKey.chunkX(key);
            int chunkZ = SectionKey.chunkZ(key);
            int baseY = SectionKey.sectionY(key) << 4;
            for (int i = 0; i < data.length; i++) {
                short id = data[i];
                if (id == 0) {
                    continue;
                }
                BlockData blockData = states.getBlockData(id);
                if (blockData == null || !blockData.getMaterial().isSolid()) {
                    continue;
                }
                int x = (chunkX << 4) + (i & 15);
                int y = baseY + ((i >> 8) & 15);
                int z = (chunkZ << 4) + ((i >> 4) & 15);
                raiseColumn(x, z, y);
            }
        }
    }

    private void clearColumns() {
        if (columnTop != null) {
            Arrays.fill(columnTop, Integer.MIN_VALUE);
        }
    }

    private int columnIndex(int x, int z) {
        int dx = x - mapMinX;
        int dz = z - mapMinZ;
        if (dx < 0 || dz < 0 || dx >= mapSizeX || dz >= mapSizeZ) {
            return -1;
        }
        return dx + dz * mapSizeX;
    }

    private int columnTopAt(int x, int z) {
        int index = columnIndex(x, z);
        if (index < 0 || columnTop == null) {
            return Integer.MIN_VALUE;
        }
        return columnTop[index];
    }

    private void raiseColumn(int x, int z, int y) {
        ensureHeightmap();
        int index = columnIndex(x, z);
        if (index < 0) {
            return;
        }
        if (y > columnTop[index]) {
            columnTop[index] = y;
        }
    }

    private void dropColumn(int x, int y, int z) {
        ensureHeightmap();
        int index = columnIndex(x, z);
        if (index < 0 || columnTop[index] != y) {
            return;
        }
        int minY = stage.getMinPosition().getY();
        for (int scan = y - 1; scan >= minY; scan--) {
            if (isSolidId(blockIdAt(x, scan, z))) {
                columnTop[index] = scan;
                return;
            }
        }
        columnTop[index] = Integer.MIN_VALUE;
    }

    private void notifySubscribers(BlockifyPosition position, BlockData data) {
        for (Player viewer : getOnlineSubscribers()) {
            blockify().getBlockChangeManager().markPositionDirty(viewer, position, data == null && !hasBlock(position));
        }
    }

    private void notifySubscribers(Set<BlockifyPosition> positions) {
        for (Player viewer : getOnlineSubscribers()) {
            blockify().getBlockChangeManager().markPositionsDirty(viewer, positions);
        }
    }
}
