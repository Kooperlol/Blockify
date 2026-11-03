package codes.kooper.blockify.models;

import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.types.BlockifyChunk;
import codes.kooper.blockify.types.BlockifyPosition;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Getter
@Setter
public class Stage {
    private final Blockify blockify;
    private final String name;
    private final World world;
    private BlockifyPosition maxPosition;
    private BlockifyPosition minPosition;
    @Getter(AccessLevel.NONE)
    private final Set<View> views;
    private int chunksPerTick;
    private final Audience audience;

    public Stage(Blockify blockify, String name, World world, BlockifyPosition pos1, BlockifyPosition pos2, Audience audience) {
        this.blockify = blockify;
        this.name = name;
        this.world = world;
        this.maxPosition = new BlockifyPosition(
                Math.max(pos1.getX(), pos2.getX()),
                Math.max(pos1.getY(), pos2.getY()),
                Math.max(pos1.getZ(), pos2.getZ())
        );
        this.minPosition = new BlockifyPosition(
                Math.min(pos1.getX(), pos2.getX()),
                Math.min(pos1.getY(), pos2.getY()),
                Math.min(pos1.getZ(), pos2.getZ())
        );
        this.views = ConcurrentHashMap.newKeySet();
        this.audience = audience;
        this.chunksPerTick = 4;
    }

    public boolean isLocationWithin(Location location) {
        return location.getWorld().equals(world)
                && location.getBlockX() >= minPosition.getX() && location.getBlockX() <= maxPosition.getX()
                && location.getBlockY() >= minPosition.getY() && location.getBlockY() <= maxPosition.getY()
                && location.getBlockZ() >= minPosition.getZ() && location.getBlockZ() <= maxPosition.getZ();
    }

    public void sendBlocksToAudience() {
        blockify.getBlockChangeManager().sendBlockChanges(this, audience, getChunks(), false);
    }

    public void refreshBlocksToAudience(Set<BlockifyPosition> blocks) {
        for (Player player : audience.getOnlinePlayers()) {
            blockify.getBlockChangeManager().sendMultiBlockChange(player, blocks);
        }
    }

    public void sendBlocksToPlayer(Player player) {
        blockify.getBlockChangeManager().sendChunksToPlayer(player, getChunks(), false);
    }

    public void addView(View view) {
        if (views.stream().anyMatch(v -> v.getName().equalsIgnoreCase(view.getName()))) {
            blockify.getLogger().warning("View with name " + view.getName() + " already exists in stage " + name + "!");
            return;
        }
        views.add(view);
    }

    public void removeView(View view) {
        views.remove(view);
    }

    public View getView(String viewName) {
        for (View view : views) {
            if (view.getName().equalsIgnoreCase(viewName)) {
                return view;
            }
        }
        return null;
    }

    public Set<View> getViews() {
        return Collections.unmodifiableSet(views);
    }

    /**
     * Package-private mutable views set for View.destroy().
     */
    Set<View> mutableViews() {
        return views;
    }

    public Set<BlockifyChunk> getChunks() {
        Set<BlockifyChunk> chunks = ConcurrentHashMap.newKeySet();
        for (int x = minPosition.getX() >> 4; x <= maxPosition.getX() >> 4; x++) {
            for (int z = minPosition.getZ() >> 4; z <= maxPosition.getZ() >> 4; z++) {
                chunks.add(new BlockifyChunk(x, z));
            }
        }
        return chunks;
    }

    /**
     * Subscribe a player to a view and send only that player's chunks.
     */
    public void addViewForPlayer(Player player, View view) {
        view.subscribe(player);
    }

    public void addViewForPlayer(Player player, String viewName) {
        View view = getView(viewName);
        if (view == null) {
            player.sendMessage("View not found: " + viewName);
            return;
        }
        addViewForPlayer(player, view);
    }

    public void removeViewForPlayer(Player player, View view) {
        view.unsubscribe(player);
    }

    public void removeViewForPlayer(Player player, String viewName) {
        View view = getView(viewName);
        if (view == null) {
            player.sendMessage("View not found: " + viewName);
            return;
        }
        removeViewForPlayer(player, view);
    }

    /**
     * Creates per-player border + mine views for a shared-stage private mine.
     */
    public PlayerMineViews createPlayerMine(Player player, Pattern borderPattern, Pattern minePattern) {
        return PlayerMineViews.create(this, player, borderPattern, minePattern);
    }
}
