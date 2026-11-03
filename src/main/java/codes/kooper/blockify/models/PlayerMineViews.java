package codes.kooper.blockify.models;

import codes.kooper.blockify.types.BlockifyChunk;
import codes.kooper.blockify.types.BlockifyPosition;
import lombok.Getter;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Convenience wrapper for a shared-stage private mine: one unbreakable bedrock border view
 * (walls + floor + top from walls out to stage bounds) and one breakable mine fill with a
 * 1-block side air gap, both subscribed only to the owning player.
 */
@Getter
public final class PlayerMineViews {
    private final Stage stage;
    private final Player player;
    private final View border;
    private final View mine;
    private BlockifyPosition min;
    private BlockifyPosition max;
    private int mineBlockCount;
    private int airBlockCount;

    private PlayerMineViews(Stage stage, Player player, View border, View mine) {
        this.stage = stage;
        this.player = player;
        this.border = border;
        this.mine = mine;
        this.mineBlockCount = 0;
        this.airBlockCount = 0;
    }

    public static PlayerMineViews create(Stage stage, Player player, Pattern borderPattern, Pattern minePattern) {
        String borderName = player.getUniqueId() + "-border";
        String mineName = player.getUniqueId() + "-mine";

        View existingBorder = stage.getView(borderName);
        View existingMine = stage.getView(mineName);
        if (existingBorder != null || existingMine != null) {
            throw new IllegalStateException("Player mine views already exist for " + player.getName());
        }

        View border = new View(borderName, stage, borderPattern, false);
        border.setZIndex(1);
        border.setPlaceable(false);

        View mine = new View(mineName, stage, minePattern, true);
        mine.setZIndex(0);
        mine.setPlaceable(false);

        stage.addView(border);
        stage.addView(mine);

        stage.getBlockify().getStageManager().addPlayerToStage(stage, player);

        return new PlayerMineViews(stage, player, border, mine);
    }

    /**
     * Fill a centered cuboid mine within the stage.
     * Layout: bedrock walls + floor, 1-block side air gap (open to the top), then ores (open to the top).
     * Stage top Y is bedrock from the mine walls outward to the stage borders (wall ring included).
     *
     * @param size outer X/Z width (inclusive span); odd sizes recommended. Minimum useful size is 5.
     */
    public void fillInitialMine(int size) {
        int half = Math.max(1, size / 2);
        BlockifyPosition stageMin = stage.getMinPosition();
        BlockifyPosition stageMax = stage.getMaxPosition();

        int centerX = (stageMin.getX() + stageMax.getX()) / 2;
        int centerZ = (stageMin.getZ() + stageMax.getZ()) / 2;
        int minY = stageMin.getY();
        int maxY = stageMax.getY();

        min = clamp(new BlockifyPosition(centerX - half, minY, centerZ - half));
        max = clamp(new BlockifyPosition(centerX + half, maxY, centerZ + half));
        rebuild();
    }

    public void resetAirBlocks() {
        airBlockCount = 0;
    }

    public void addAirBlock(int amount) {
        airBlockCount += amount;
    }

    public void setMineBlockCount(int count) {
        mineBlockCount = count;
    }

    /**
     * Set exact mine bounds (inclusive) within the stage and rebuild border + fill.
     */
    public void setBounds(BlockifyPosition pos1, BlockifyPosition pos2) {
        min = clamp(new BlockifyPosition(
                Math.min(pos1.getX(), pos2.getX()),
                Math.min(pos1.getY(), pos2.getY()),
                Math.min(pos1.getZ(), pos2.getZ())
        ));
        max = clamp(new BlockifyPosition(
                Math.max(pos1.getX(), pos2.getX()),
                Math.max(pos1.getY(), pos2.getY()),
                Math.max(pos1.getZ(), pos2.getZ())
        ));
        rebuild();
    }

    /**
     * Expand the mine by {@code delta} blocks on each horizontal side (clamped to stage).
     */
    public void expand(int delta) {
        if (min == null || max == null) {
            fillInitialMine(Math.max(5, delta * 2 + 1));
            return;
        }
        min = clamp(new BlockifyPosition(min.getX() - delta, min.getY(), min.getZ() - delta));
        max = clamp(new BlockifyPosition(max.getX() + delta, max.getY(), max.getZ() + delta));
        rebuild();
    }

    public void resetMine(Pattern pattern) {
        mine.changePattern(pattern);
        if (min == null || max == null) {
            return;
        }
        mine.removeAllBlocksSilent();
        fillMineInterior();
        ensureOwnerSubscribed();
        rewriteStageChunks();
    }

    private void ensureOwnerSubscribed() {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (!border.isSubscribed(player)) {
            border.subscribeSilent(player);
        }
        if (!mine.isSubscribed(player)) {
            mine.subscribeSilent(player);
        }
    }

    public void rebuild() {
        Set<BlockifyPosition> previous = collectOverlayPositions();
        border.removeAllBlocksSilent();
        mine.removeAllBlocksSilent();
        fillBorderShell();
        fillMineInterior();
        // Subscribe without a current-only rewrite so old wall positions (now the air gap)
        // go out as air in the same multi-block change as the new overlay.
        if (player != null && player.isOnline()) {
            if (!border.isSubscribed(player)) {
                border.subscribeSilent(player);
            }
            if (!mine.isSubscribed(player)) {
                mine.subscribeSilent(player);
            }
        }
        rewriteStageChunks(previous);
    }

    private Set<BlockifyPosition> collectOverlayPositions() {
        Set<BlockifyPosition> positions = new HashSet<>();
        border.forEachBlock((position, ignored) -> positions.add(position));
        mine.forEachBlock((position, ignored) -> positions.add(position));
        return positions;
    }

    private void rewriteStageChunks() {
        rewriteStageChunks(null);
    }

    private void rewriteStageChunks(Set<BlockifyPosition> extraPositions) {
        Set<Player> viewers = new HashSet<>();
        viewers.addAll(border.getOnlineSubscribers());
        viewers.addAll(mine.getOnlineSubscribers());
        if (player != null && player.isOnline()) {
            viewers.add(player);
        }
        for (Player viewer : viewers) {
            rewriteFor(viewer, extraPositions);
        }
    }

    private void rewriteFor(Player viewer) {
        rewriteFor(viewer, null);
    }

    private void rewriteFor(Player viewer, Set<BlockifyPosition> extraPositions) {
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        Set<BlockifyChunk> chunks = new HashSet<>();
        chunks.addAll(border.getOccupiedChunks());
        chunks.addAll(mine.getOccupiedChunks());
        if (extraPositions != null) {
            for (BlockifyPosition position : extraPositions) {
                chunks.add(position.toBlockifyChunk());
            }
        }
        if (chunks.isEmpty()) {
            return;
        }
        UUID owner = player.getUniqueId();
        stage.getBlockify().getBlockChangeManager().sendOverlayStaggered(
            owner,
            viewer,
            chunks,
            extraPositions,
            stage.getBlockify().getBatchScheduler()
        );
    }

    public void show() {
        showTo(player);
    }

    public void hide() {
        hideFrom(player);
    }

    /**
     * Subscribe {@code viewer} to this mine's border + fill and send the overlay.
     * Used by the owner on load and by staff spectating this mine.
     */
    public void showTo(Player viewer) {
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        if (!border.isSubscribed(viewer)) {
            border.subscribeSilent(viewer);
        }
        if (!mine.isSubscribed(viewer)) {
            mine.subscribeSilent(viewer);
        }
        rewriteFor(viewer);
    }

    /**
     * Unsubscribe {@code viewer} and restore the chunks they no longer should see from this mine.
     */
    public void hideFrom(Player viewer) {
        if (viewer == null) {
            return;
        }
        if (border.isSubscribed(viewer)) {
            border.unsubscribe(viewer);
        }
        if (mine.isSubscribed(viewer)) {
            mine.unsubscribe(viewer);
        }
    }

    public void destroy() {
        hide();
        border.destroy();
        mine.destroy();
        stage.getBlockify().getStageManager().removePlayerFromStage(stage, player);
    }

    /**
     * Bedrock floor + side walls. Top Y: bedrock across the stage except the open shaft
     * (side air gap + ores). The wall ring itself is included in the top fill so the bound
     * edge cannot be left as air.
     */
    private void fillBorderShell() {
        int minX = min.getX();
        int maxX = max.getX();
        int minY = min.getY();
        int maxY = max.getY();
        int minZ = min.getZ();
        int maxZ = max.getZ();

        BlockifyPosition stageMin = stage.getMinPosition();
        BlockifyPosition stageMax = stage.getMaxPosition();
        int topY = stageMax.getY();

        // Floor across the mine footprint
        border.fillCuboid(minX, minY, minZ, maxX, minY, maxZ);

        // Side walls below the top layer
        int wallTop = Math.min(maxY, topY) - 1;
        if (wallTop >= minY + 1) {
            border.fillCuboid(minX, minY + 1, minZ, maxX, wallTop, minZ);
            border.fillCuboid(minX, minY + 1, maxZ, maxX, wallTop, maxZ);
            if (minZ + 1 <= maxZ - 1) {
                border.fillCuboid(minX, minY + 1, minZ + 1, minX, wallTop, maxZ - 1);
                border.fillCuboid(maxX, minY + 1, minZ + 1, maxX, wallTop, maxZ - 1);
            }
        }

        // Top layer: bedrock from walls (inclusive) out to stage borders; open shaft = air gap + ores
        for (int x = stageMin.getX(); x <= stageMax.getX(); x++) {
            for (int z = stageMin.getZ(); z <= stageMax.getZ(); z++) {
                boolean openShaft = x > minX && x < maxX && z > minZ && z < maxZ;
                if (!openShaft) {
                    border.putBlockSilent(new BlockifyPosition(x, topY, z), border.getPattern().getRandomBlockData());
                }
            }
        }
    }

    public void resetMine() {
        fillMineInterior();
        rewriteStageChunks();
    }

    /**
     * Mine fill inset by 2 on X/Z (wall + 1 air gap). Open through top Y.
     */
    private void fillMineInterior() {
        int topY = stage.getMaxPosition().getY();
        BlockifyPosition innerMin = new BlockifyPosition(min.getX() + 2, min.getY() + 1, min.getZ() + 2);
        BlockifyPosition innerMax = new BlockifyPosition(max.getX() - 2, topY, max.getZ() - 2);
        if (innerMin.getX() > innerMax.getX() || innerMin.getY() > innerMax.getY() || innerMin.getZ() > innerMax.getZ()) {
            return;
        }
        setMineBlockCount(0);
        resetAirBlocks();
        int placed = mine.fillCuboid(
            innerMin.getX(), innerMin.getY(), innerMin.getZ(),
            innerMax.getX(), innerMax.getY(), innerMax.getZ()
        );
        setMineBlockCount(placed);
    }

    private BlockifyPosition clamp(BlockifyPosition position) {
        BlockifyPosition stageMin = stage.getMinPosition();
        BlockifyPosition stageMax = stage.getMaxPosition();
        return new BlockifyPosition(
                Math.max(stageMin.getX(), Math.min(stageMax.getX(), position.getX())),
                Math.max(stageMin.getY(), Math.min(stageMax.getY(), position.getY())),
                Math.max(stageMin.getZ(), Math.min(stageMax.getZ(), position.getZ()))
        );
    }
}
