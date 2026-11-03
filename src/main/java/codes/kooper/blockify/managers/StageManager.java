package codes.kooper.blockify.managers;

import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.events.CreateStageEvent;
import codes.kooper.blockify.events.DeleteStageEvent;
import codes.kooper.blockify.events.PlayerJoinStageEvent;
import codes.kooper.blockify.events.PlayerLeaveStageEvent;
import codes.kooper.blockify.models.Audience;
import codes.kooper.blockify.models.PlayerMineViews;
import codes.kooper.blockify.models.Stage;
import codes.kooper.blockify.models.View;
import codes.kooper.blockify.types.BlockifyPosition;
import lombok.Getter;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Getter
public class StageManager {
    private final Blockify blockify;
    private final Map<String, Stage> stages = new ConcurrentHashMap<>();
    private final Map<UUID, List<Stage>> playerStages = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerMineViews> playerMineViews = new ConcurrentHashMap<>();

    public StageManager(Blockify blockify) {
        this.blockify = blockify;
    }

    public Stage create(String name, World world, BlockifyPosition pos1, BlockifyPosition pos2) {
        return create(name, world, pos1, pos2, Audience.empty());
    }

    public Stage create(String name, World world, BlockifyPosition pos1, BlockifyPosition pos2, Audience audience) {
        Stage stage = new Stage(blockify, name, world, pos1, pos2, audience);
        createStage(stage);
        return stage;
    }

    public Optional<PlayerMineViews> getMineView(UUID player) {
        return Optional.ofNullable(playerMineViews.get(player));
    }

    public void cacheMineView(PlayerMineViews playerMineView) {
        playerMineViews.put(playerMineView.getPlayer().getUniqueId(), playerMineView);
    }

    public void invalidateMineView(UUID player) {
        playerMineViews.remove(player);
    }

    public void createStage(Stage stage) {
        if (stages.containsKey(stage.getName())) {
            blockify.getLogger().warning("Stage with name " + stage.getName() + " already exists!");
            return;
        }
        stages.put(stage.getName(), stage);
        for (UUID playerId : stage.getAudience().getPlayers()) {
            indexPlayer(playerId, stage);
        }
        runSync(() -> new CreateStageEvent(stage).callEvent());
    }

    public Stage getStage(String name) {
        return stages.get(name);
    }

    public void deleteStage(String name) {
        Stage stage = stages.remove(name);
        if (stage == null) {
            return;
        }
        for (UUID playerId : new ArrayList<>(stage.getAudience().getPlayers())) {
            unindexPlayer(playerId, stage);
        }
        for (View view : new ArrayList<>(stage.getViews())) {
            view.destroy();
        }
        new DeleteStageEvent(stage).callEvent();
    }

    public boolean hasStage(String name) {
        return stages.containsKey(name);
    }

    public List<Stage> getStages(Player player) {
        List<Stage> list = playerStages.get(player.getUniqueId());
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(list);
    }

    public void addPlayerToStage(Stage stage, Player player) {
        if (!stage.getAudience().getPlayers().add(player.getUniqueId())) {
            return;
        }
        indexPlayer(player.getUniqueId(), stage);
        blockify.getStageBoundListener().invalidate(player.getUniqueId());
        runSync(() -> new PlayerJoinStageEvent(stage, player).callEvent());
    }

    public void removePlayerFromStage(Stage stage, Player player) {
        if (!stage.getAudience().getPlayers().remove(player.getUniqueId())) {
            return;
        }
        unindexPlayer(player.getUniqueId(), stage);
        for (View view : stage.getViews()) {
            if (view.isSubscribed(player)) {
                view.unsubscribe(player);
            }
        }
        blockify.getStageBoundListener().invalidate(player.getUniqueId());
        runSync(() -> new PlayerLeaveStageEvent(stage, player).callEvent());
    }

    public void removePlayerFromAll(Player player) {
        List<Stage> stagesForPlayer = playerStages.remove(player.getUniqueId());
        if (stagesForPlayer == null) {
            return;
        }
        for (Stage stage : new ArrayList<>(stagesForPlayer)) {
            stage.getAudience().getPlayers().remove(player.getUniqueId());
            for (View view : stage.getViews()) {
                view.unsubscribeSilent(player.getUniqueId());
            }
            runSync(() -> new PlayerLeaveStageEvent(stage, player).callEvent());
        }
        blockify.getStageBoundListener().invalidate(player.getUniqueId());
    }

    private void runSync(Runnable task) {
        if (!blockify.isEnabled() || !blockify.getHost().isEnabled()) {
            return;
        }
        blockify.getHost().getServer().getScheduler().runTask(blockify.getHost(), task);
    }

    private void indexPlayer(UUID playerId, Stage stage) {
        playerStages.compute(playerId, (id, list) -> {
            List<Stage> result = list == null ? new ArrayList<>() : new ArrayList<>(list);
            if (!result.contains(stage)) {
                result.add(stage);
            }
            return result;
        });
    }

    private void unindexPlayer(UUID playerId, Stage stage) {
        playerStages.computeIfPresent(playerId, (id, list) -> {
            List<Stage> result = new ArrayList<>(list);
            result.remove(stage);
            return result.isEmpty() ? null : result;
        });
    }

    public void clear() {
        for (Stage stage : new ArrayList<>(stages.values())) {
            deleteStage(stage.getName());
        }
        stages.clear();
        playerStages.clear();
    }
}
