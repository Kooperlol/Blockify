package codes.kooper.blockify.managers;

import codes.kooper.blockify.BatchScheduler;
import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.models.Audience;
import codes.kooper.blockify.models.Stage;
import codes.kooper.blockify.models.View;
import codes.kooper.blockify.storage.BlockSection;
import codes.kooper.blockify.storage.BlockStateRegistry;
import codes.kooper.blockify.storage.SectionKey;
import codes.kooper.blockify.types.BlockifyChunk;
import codes.kooper.blockify.types.BlockifyPosition;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import io.papermc.paper.math.Position;
import lombok.Getter;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Getter
public class BlockChangeManager {
    private static final BlockData AIR = Material.AIR.createBlockData();
    private static final int MBC_BATCH = 4096;

    private final Blockify blockify;
    private final ConcurrentHashMap<UUID, BukkitTask> flushTasks = new ConcurrentHashMap<>();
    private final Map<UUID, Set<View>> playerViews = new ConcurrentHashMap<>();
    private final Map<UUID, Set<BlockifyPosition>> dirtyPositions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<BlockData, WrappedBlockState> wrappedStateCache = new ConcurrentHashMap<>();

    public BlockChangeManager(Blockify blockify) {
        this.blockify = blockify;
    }

    public void initializePlayer(Player player) {
        playerViews.computeIfAbsent(player.getUniqueId(), k -> ConcurrentHashMap.newKeySet());
        dirtyPositions.computeIfAbsent(player.getUniqueId(), k -> ConcurrentHashMap.newKeySet());
    }

    public void removePlayer(Player player) {
        UUID id = player.getUniqueId();
        cancelFlush(id);
        playerViews.remove(id);
        dirtyPositions.remove(id);
    }

    public Set<View> getSubscribedViews(Player player) {
        Set<View> views = playerViews.get(player.getUniqueId());
        if (views == null || views.isEmpty()) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(views);
    }

    public List<View> getSubscribedViewsSorted(Player player) {
        Set<View> views = playerViews.get(player.getUniqueId());
        if (views == null || views.isEmpty()) {
            return Collections.emptyList();
        }
        List<View> sorted = new ArrayList<>(views);
        sorted.sort(Comparator.comparingInt(View::getZIndex));
        return sorted;
    }

    public void onViewSubscribed(Player player, View view) {
        onViewSubscribedSilent(player, view);
        Set<BlockifyChunk> chunks = view.getOccupiedChunks();
        if (chunks.isEmpty()) {
            chunks = view.getStage().getChunks();
        }
        sendOverlayChunks(player, chunks);
    }

    /**
     * Register the viewer without sending visuals (caller sends them).
     */
    public void onViewSubscribedSilent(Player player, View view) {
        initializePlayer(player);
        playerViews.get(player.getUniqueId()).add(view);
    }

    public void onViewUnsubscribed(Player player, View view) {
        Set<BlockifyPosition> positions = collectViewPositions(view);
        removeViewSubscription(player.getUniqueId(), view);
        World stageWorld = view.getStage().getWorld();
        if (!player.isOnline() || stageWorld == null || !stageWorld.equals(player.getWorld())) {
            return;
        }
        sendMultiBlockChange(player, positions);
    }

    public void removeViewSubscription(UUID playerId, View view) {
        Set<View> views = playerViews.get(playerId);
        if (views != null) {
            views.remove(view);
        }
    }

    public void hideView(Player player, View view) {
        view.unsubscribe(player);
    }

    public void markPositionDirty(Player player, BlockifyPosition position, boolean removed) {
        initializePlayer(player);
        dirtyPositions.get(player.getUniqueId()).add(position);
        scheduleFlush(player);
    }

    public void markPositionsDirty(Player player, Collection<BlockifyPosition> positions) {
        initializePlayer(player);
        dirtyPositions.get(player.getUniqueId()).addAll(positions);
        scheduleFlush(player);
    }

    /**
     * Send the current overlay for these chunks via multi-block change.
     */
    public void markChunksDirty(Player player, Collection<BlockifyChunk> chunks, boolean rewrite) {
        sendOverlayChunks(player, chunks);
    }

    private void scheduleFlush(Player player) {
        if (!canSchedule()) {
            return;
        }
        UUID id = player.getUniqueId();
        if (flushTasks.containsKey(id)) {
            return;
        }
        BukkitTask task = blockify.getHost().getServer().getScheduler().runTask(blockify.getHost(), () -> {
            flushTasks.remove(id);
            flushPlayer(player);
        });
        flushTasks.put(id, task);
    }

    private boolean canSchedule() {
        return blockify.isEnabled() && blockify.getHost().isEnabled();
    }

    private void cancelFlush(UUID playerId) {
        BukkitTask task = flushTasks.remove(playerId);
        if (task != null) {
            task.cancel();
        }
    }

    private void flushPlayer(Player player) {
        if (!player.isOnline()) {
            return;
        }
        Set<BlockifyPosition> positions = dirtyPositions.getOrDefault(player.getUniqueId(), Collections.emptySet());
        if (positions.isEmpty()) {
            return;
        }
        Set<BlockifyPosition> pending = new HashSet<>(positions);
        positions.clear();
        sendMultiBlockChange(player, pending);
    }

    /**
     * Resolve the highest-zIndex virtual block a player should see at a position.
     */
    public BlockData resolveBlock(Player player, BlockifyPosition position) {
        BlockData result = null;
        int bestZ = Integer.MIN_VALUE;
        for (View view : getSubscribedViews(player)) {
            if (!view.hasBlock(position)) {
                continue;
            }
            if (view.getZIndex() >= bestZ) {
                bestZ = view.getZIndex();
                result = view.getBlock(position);
            }
        }
        return result;
    }

    public View resolveView(Player player, BlockifyPosition position) {
        View best = null;
        for (View view : getSubscribedViews(player)) {
            if (!view.hasBlock(position)) {
                continue;
            }
            if (best == null || view.getZIndex() > best.getZIndex()) {
                best = view;
            }
        }
        return best;
    }

    public boolean hasVirtualBlocksInChunk(Player player, BlockifyChunk chunk) {
        for (View view : getSubscribedViews(player)) {
            if (view.intersectsChunk(chunk)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Paint subscribed overlay blocks into an existing vanilla column. Higher z-index wins.
     *
     * @return true if any block was written
     */
    public boolean applyOverlay(Player player, Column column, BlockifyChunk chunk, int minSectionY) {
        List<View> views = getSubscribedViewsSorted(player);
        if (views.isEmpty()) {
            return false;
        }
        BaseChunk[] sections = column.getChunks();
        if (sections == null || sections.length == 0) {
            return false;
        }

        BlockStateRegistry registry = blockify.getBlockStateRegistry();
        boolean changed = false;
        for (View view : views) {
            for (Map.Entry<Long, BlockSection> entry : view.getSections().entrySet()) {
                long key = entry.getKey();
                if (SectionKey.chunkX(key) != chunk.x() || SectionKey.chunkZ(key) != chunk.z()) {
                    continue;
                }
                BlockSection section = entry.getValue();
                short[] data = section.copyData();
                if (data == null || section.isEmpty()) {
                    continue;
                }
                int index = SectionKey.sectionY(key) - minSectionY;
                if (index < 0 || index >= sections.length) {
                    continue;
                }
                BaseChunk base = sections[index];
                if (base == null) {
                    base = new Chunk_v1_18();
                    sections[index] = base;
                }
                for (int i = 0; i < data.length; i++) {
                    short id = data[i];
                    if (id == 0) {
                        continue;
                    }
                    BlockData blockData = registry.getBlockData(id);
                    if (blockData == null) {
                        continue;
                    }
                    WrappedBlockState state = wrappedStateCache.computeIfAbsent(
                            blockData, SpigotConversionUtil::fromBukkitBlockData);
                    base.set(i & 15, (i >> 8) & 15, (i >> 4) & 15, state);
                    changed = true;
                }
            }
        }
        return changed;
    }

    public void sendBlockChanges(Stage stage, Audience audience, Collection<BlockifyChunk> chunks) {
        sendBlockChanges(stage, audience, chunks, false);
    }

    public void sendBlockChanges(Stage stage, Audience audience, Collection<BlockifyChunk> chunks, boolean unload) {
        for (Player player : audience.getOnlinePlayers()) {
            if (!player.isOnline() || player.getWorld() != stage.getWorld()) {
                continue;
            }
            sendOverlayChunks(player, chunks);
        }
    }

    public void sendChunksToPlayer(Player player, Collection<BlockifyChunk> chunks, boolean unload) {
        sendOverlayChunks(player, chunks);
    }

    /**
     * Send current overlay blocks in the listed chunks via Paper multi-block change.
     */
    public void rewriteChunks(Player player, Collection<BlockifyChunk> chunks) {
        sendOverlayChunks(player, chunks, null);
    }

    /**
     * Send current overlay plus leftover positions (sent as air when no longer in a view).
     * Used after a mine rebuild/expand so old wall columns that became the air gap are cleared.
     */
    public void rewriteChunks(Player player, Collection<BlockifyChunk> chunks, Collection<BlockifyPosition> extraPositions) {
        sendOverlayChunks(player, chunks, extraPositions);
    }

    public void sendOverlayChunks(Player player, Collection<BlockifyChunk> chunks) {
        sendOverlayChunks(player, chunks, null);
    }

    public void sendOverlayChunks(Player player, Collection<BlockifyChunk> chunks, Collection<BlockifyPosition> extraPositions) {
        if (chunks == null || chunks.isEmpty() || !player.isOnline() || !isInSubscribedStageWorld(player)) {
            return;
        }
        Set<BlockifyChunk> chunkSet = chunks instanceof Set<BlockifyChunk> set
                ? set
                : new HashSet<>(chunks);
        Set<BlockifyPosition> positions = new HashSet<>();
        for (View view : getSubscribedViewsSorted(player)) {
            view.forEachBlock((position, data) -> {
                if (chunkSet.contains(position.toBlockifyChunk())) {
                    positions.add(position);
                }
            });
        }
        if (extraPositions != null) {
            for (BlockifyPosition position : extraPositions) {
                if (chunkSet.contains(position.toBlockifyChunk())) {
                    positions.add(position);
                }
            }
        }
        sendMultiBlockChange(player, positions);
    }

    public void sendMultiBlockChange(Player player, Set<BlockifyPosition> blocks) {
        if (blocks == null || blocks.isEmpty() || !player.isOnline() || !isInSubscribedStageWorld(player)) {
            return;
        }
        Map<Position, BlockData> batch = new HashMap<>(Math.min(blocks.size(), MBC_BATCH));
        for (BlockifyPosition position : blocks) {
            BlockData virtual = resolveBlock(player, position);
            batch.put(position.toPosition(), virtual != null ? virtual : AIR);
            if (batch.size() >= MBC_BATCH) {
                player.sendMultiBlockChange(batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) {
            player.sendMultiBlockChange(batch);
        }
    }

    /**
     * Immediate single-player multi-block update (e.g. dig feedback) without waiting for flush.
     */
    public void sendImmediateBlockChange(Player player, BlockifyPosition position) {
        sendImmediateMultiBlockChange(player, Set.of(position));
    }

    /**
     * Immediate Paper {@code sendMultiBlockChange} for many positions (e.g. Jackhammer).
     */
    public void sendImmediateMultiBlockChange(Player player, Set<BlockifyPosition> positions) {
        if (positions == null || positions.isEmpty()) {
            return;
        }
        sendMultiBlockChange(player, positions);
        Set<BlockifyPosition> dirty = dirtyPositions.get(player.getUniqueId());
        if (dirty != null) {
            dirty.removeAll(positions);
        }
    }

    /**
     * Send overlay sections a few thousand blocks at a time. The first section is sent now;
     * the rest are handed to {@code scheduler} so a full mine reset does not emit every packet in one turn.
     */
    public void sendOverlayStaggered(
        UUID owner,
        Player player,
        Collection<BlockifyChunk> chunks,
        Collection<BlockifyPosition> extraPositions,
        BatchScheduler scheduler
    ) {
        if (player == null || !player.isOnline() || chunks == null || chunks.isEmpty() || !isInSubscribedStageWorld(player)) {
            return;
        }
        Set<BlockifyChunk> chunkSet = chunks instanceof Set<BlockifyChunk> set ? set : new HashSet<>(chunks);
        List<View> views = getSubscribedViewsSorted(player);
        LinkedHashSet<Long> keys = new LinkedHashSet<>();
        for (View view : views) {
            for (Long key : view.getSections().keySet()) {
                if (chunkSet.contains(SectionKey.toChunk(key))) {
                    keys.add(key);
                }
            }
        }
        List<Long> ordered = new ArrayList<>(keys);
        if (ordered.isEmpty()) {
            sendExtra(owner, player, extraPositions, 0, scheduler);
            return;
        }
        deliverSection(owner, player, views, ordered, 0, extraPositions, scheduler);
    }

    /**
     * Paint one horizontal rectangle, resolved per viewer, in batches of {@link #MBC_BATCH}.
     */
    public void sendResolvedLayer(
        UUID owner,
        Player player,
        int y,
        int minX,
        int maxX,
        int minZ,
        int maxZ,
        BatchScheduler scheduler
    ) {
        if (player == null || !player.isOnline() || minX > maxX || minZ > maxZ) {
            return;
        }
        sendLayerFrom(owner, player, y, minX, maxX, minZ, maxZ, minX, minZ, scheduler);
    }

    private void deliverSection(
        UUID owner,
        Player player,
        List<View> views,
        List<Long> keys,
        int index,
        Collection<BlockifyPosition> extraPositions,
        BatchScheduler scheduler
    ) {
        if (!player.isOnline()) {
            return;
        }
        Map<Position, BlockData> batch = renderSection(player, views, keys.get(index));
        if (!batch.isEmpty()) {
            player.sendMultiBlockChange(batch);
        }
        int next = index + 1;
        if (next < keys.size()) {
            Runnable rest = () -> deliverSection(owner, player, views, keys, next, extraPositions, scheduler);
            if (scheduler != null && owner != null) {
                scheduler.schedule(owner, rest);
            } else {
                rest.run();
            }
            return;
        }
        sendExtra(owner, player, extraPositions, 0, scheduler);
    }

    private Map<Position, BlockData> renderSection(Player player, List<View> views, long key) {
        int chunkX = SectionKey.chunkX(key);
        int chunkZ = SectionKey.chunkZ(key);
        int baseY = SectionKey.sectionY(key) << 4;
        Map<Position, BlockData> batch = new HashMap<>();
        BlockStateRegistry registry = blockify.getBlockStateRegistry();
        for (View view : views) {
            BlockSection section = view.getSections().get(key);
            if (section == null) {
                continue;
            }
            short[] data = section.copyData();
            if (data == null) {
                continue;
            }
            for (int i = 0; i < data.length; i++) {
                short id = data[i];
                if (id == 0) {
                    continue;
                }
                BlockData blockData = registry.getBlockData(id);
                if (blockData == null) {
                    continue;
                }
                BlockifyPosition position = new BlockifyPosition(
                    (chunkX << 4) + (i & 15),
                    baseY + ((i >> 8) & 15),
                    (chunkZ << 4) + ((i >> 4) & 15)
                );
                batch.put(position.toPosition(), blockData);
            }
        }
        return batch;
    }

    private void sendExtra(
        UUID owner,
        Player player,
        Collection<BlockifyPosition> extraPositions,
        int from,
        BatchScheduler scheduler
    ) {
        if (extraPositions == null || extraPositions.isEmpty() || !player.isOnline()) {
            return;
        }
        List<BlockifyPosition> list = extraPositions instanceof List<BlockifyPosition> existing
            ? existing
            : new ArrayList<>(extraPositions);
        if (from >= list.size()) {
            return;
        }
        Map<Position, BlockData> batch = new HashMap<>(Math.min(MBC_BATCH, list.size() - from));
        int index = from;
        for (; index < list.size() && batch.size() < MBC_BATCH; index++) {
            BlockifyPosition position = list.get(index);
            BlockData data = resolveBlock(player, position);
            batch.put(position.toPosition(), data != null ? data : AIR);
        }
        if (!batch.isEmpty()) {
            player.sendMultiBlockChange(batch);
        }
        if (index < list.size()) {
            int next = index;
            Runnable rest = () -> sendExtra(owner, player, list, next, scheduler);
            if (scheduler != null && owner != null) {
                scheduler.schedule(owner, rest);
            } else {
                rest.run();
            }
        }
    }

    private void sendLayerFrom(
        UUID owner,
        Player player,
        int y,
        int minX,
        int maxX,
        int minZ,
        int maxZ,
        int cursorX,
        int cursorZ,
        BatchScheduler scheduler
    ) {
        if (!player.isOnline() || cursorZ > maxZ) {
            return;
        }
        Map<Position, BlockData> batch = new HashMap<>(Math.min(MBC_BATCH, 64));
        int x = cursorX;
        int z = cursorZ;
        while (z <= maxZ && batch.size() < MBC_BATCH) {
            while (x <= maxX && batch.size() < MBC_BATCH) {
                BlockifyPosition position = new BlockifyPosition(x, y, z);
                BlockData data = resolveBlock(player, position);
                batch.put(position.toPosition(), data != null ? data : AIR);
                x++;
            }
            if (x > maxX) {
                x = minX;
                z++;
            }
        }
        if (!batch.isEmpty()) {
            player.sendMultiBlockChange(batch);
        }
        if (z <= maxZ) {
            int nextX = x;
            int nextZ = z;
            Runnable rest = () -> sendLayerFrom(owner, player, y, minX, maxX, minZ, maxZ, nextX, nextZ, scheduler);
            if (scheduler != null && owner != null) {
                scheduler.schedule(owner, rest);
            } else {
                rest.run();
            }
        }
    }

    public void shutdown() {
        for (UUID id : new ArrayList<>(flushTasks.keySet())) {
            cancelFlush(id);
        }
        playerViews.clear();
        dirtyPositions.clear();
        wrappedStateCache.clear();
    }

    /**
     * Multi-block change packets apply to the player's current world. Skip if any
     * subscribed view belongs to a different stage world. Empty subscriptions are
     * allowed so unsubscribe restore can still run after {@link #onViewUnsubscribed}
     * has already checked the leaving view's world.
     */
    private boolean isInSubscribedStageWorld(Player player) {
        for (View view : getSubscribedViews(player)) {
            World stageWorld = view.getStage().getWorld();
            if (stageWorld != null && !stageWorld.equals(player.getWorld())) {
                return false;
            }
        }
        return true;
    }

    private static Set<BlockifyPosition> collectViewPositions(View view) {
        Set<BlockifyPosition> positions = new HashSet<>();
        view.forEachBlock((position, data) -> positions.add(position));
        return positions;
    }
}
