package codes.kooper.blockify.listeners;

import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.events.PlayerEnterStageEvent;
import codes.kooper.blockify.events.PlayerExitStageEvent;
import codes.kooper.blockify.events.PlayerJoinStageEvent;
import codes.kooper.blockify.events.PlayerLeaveStageEvent;
import codes.kooper.blockify.models.Stage;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.jetbrains.annotations.NotNull;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

public class StageBoundListener implements Listener {
    private final Blockify blockify;
    private final LoadingCache<UUID, List<Stage>> stageCache;

    public StageBoundListener(Blockify blockify) {
        this.blockify = blockify;
        this.stageCache = CacheBuilder.newBuilder()
                .expireAfterWrite(1, TimeUnit.MINUTES)
                .build(new CacheLoader<>() {
                    @Override
                    public @NotNull List<Stage> load(@NotNull UUID playerUUID) {
                        Player player = blockify.getHost().getServer().getPlayer(playerUUID);
                        if (player == null) {
                            return Collections.emptyList();
                        }
                        return blockify.getStageManager().getStages(player);
                    }
                });
    }

    public void invalidate(UUID playerId) {
        stageCache.invalidate(playerId);
    }

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();

        if (event.getFrom().distanceSquared(event.getTo()) < 0.25) {
            return;
        }

        List<Stage> stages;
        try {
            stages = stageCache.get(player.getUniqueId());
        } catch (ExecutionException e) {
            return;
        }

        for (Stage stage : stages) {
            if (stage.isLocationWithin(event.getTo())) {
                PlayerEnterStageEvent enterEvent = new PlayerEnterStageEvent(stage, player);
                enterEvent.callEvent();
                if (enterEvent.isCancelled()) {
                    event.setCancelled(true);
                }
            } else if (stage.isLocationWithin(event.getFrom())) {
                PlayerExitStageEvent exitEvent = new PlayerExitStageEvent(stage, player);
                exitEvent.callEvent();
                if (exitEvent.isCancelled()) {
                    event.setCancelled(true);
                }
            }
        }
    }

    @EventHandler
    public void onPlayerStageJoin(PlayerJoinStageEvent event) {
        invalidate(event.getPlayer().getUniqueId());
        if (event.getStage().isLocationWithin(event.getPlayer().getLocation())) {
            new PlayerEnterStageEvent(event.getStage(), event.getPlayer()).callEvent();
        }
    }

    @EventHandler
    public void onPlayerStageLeave(PlayerLeaveStageEvent event) {
        invalidate(event.getPlayer().getUniqueId());
        if (event.getStage().isLocationWithin(event.getPlayer().getLocation())) {
            new PlayerExitStageEvent(event.getStage(), event.getPlayer()).callEvent();
        }
    }
}
