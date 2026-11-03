package codes.kooper.blockify.listeners;

import codes.kooper.blockify.Blockify;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class PlayerLifecycleListener implements Listener {
    private final Blockify blockify;

    public PlayerLifecycleListener(Blockify blockify) {
        this.blockify = blockify;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        blockify.getBlockChangeManager().initializePlayer(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        blockify.getBlockChangeManager().removePlayer(event.getPlayer());
        blockify.getStageManager().removePlayerFromAll(event.getPlayer());
        blockify.getStageBoundListener().invalidate(event.getPlayer().getUniqueId());
    }
}
