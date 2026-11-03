package codes.kooper.blockify;

import codes.kooper.blockify.listeners.PlayerLifecycleListener;
import codes.kooper.blockify.listeners.StageBoundListener;
import codes.kooper.blockify.managers.BlockChangeManager;
import codes.kooper.blockify.managers.StageManager;
import codes.kooper.blockify.protocol.BlockDigAdapter;
import codes.kooper.blockify.protocol.BlockPlaceAdapter;
import codes.kooper.blockify.protocol.ChunkLoadAdapter;
import codes.kooper.blockify.storage.BlockStateRegistry;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.SimplePacketListenerAbstract;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import lombok.Getter;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.logging.Logger;

/**
 * Embeddable Blockify engine. Host plugins create and own the lifecycle:
 * <pre>{@code
 * Blockify blockify = Blockify.create(this);
 * blockify.enable();
 * // ...
 * blockify.disable();
 * }</pre>
 * Requires PacketEvents to be installed on the server (or shaded by the host).
 */
@Getter
public final class Blockify {
    private final JavaPlugin host;
    private final StageManager stageManager;
    private final BlockChangeManager blockChangeManager;
    private final BlockStateRegistry blockStateRegistry;
    private final StageBoundListener stageBoundListener;
    private final PlayerLifecycleListener playerLifecycleListener;

    private SimplePacketListenerAbstract digAdapter;
    private SimplePacketListenerAbstract placeAdapter;
    private SimplePacketListenerAbstract chunkLoadAdapter;

    private ServerVersion serverVersion;
    private boolean enabled;
    private AsyncBreakHandler asyncBreakHandler;
    private BatchScheduler batchScheduler;

    private Blockify(JavaPlugin host) {
        this.host = Objects.requireNonNull(host, "host");
        this.blockStateRegistry = new BlockStateRegistry();
        this.stageManager = new StageManager(this);
        this.blockChangeManager = new BlockChangeManager(this);
        this.stageBoundListener = new StageBoundListener(this);
        this.playerLifecycleListener = new PlayerLifecycleListener(this);
    }

    public static Blockify create(JavaPlugin host) {
        return new Blockify(host);
    }

    public StageManager stages() {
        return stageManager;
    }

    public Logger getLogger() {
        return host.getLogger();
    }

    public void enable() {
        if (enabled) {
            return;
        }
        serverVersion = PacketEvents.getAPI().getServerManager().getVersion();
        digAdapter = new BlockDigAdapter(this);
        placeAdapter = new BlockPlaceAdapter(this);
        chunkLoadAdapter = new ChunkLoadAdapter(this);

        host.getServer().getPluginManager().registerEvents(stageBoundListener, host);
        host.getServer().getPluginManager().registerEvents(playerLifecycleListener, host);
        PacketEvents.getAPI().getEventManager().registerListeners(digAdapter, placeAdapter, chunkLoadAdapter);

        enabled = true;
        getLogger().info("Blockify library enabled for " + host.getName());
    }

    public void disable() {
        if (!enabled) {
            return;
        }
        // Mark disabled first so cleanup paths skip scheduling Bukkit tasks.
        enabled = false;
        if (digAdapter != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(digAdapter);
        }
        if (placeAdapter != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(placeAdapter);
        }
        if (chunkLoadAdapter != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(chunkLoadAdapter);
        }
        blockChangeManager.shutdown();
        stageManager.clear();
        blockStateRegistry.clear();
        getLogger().info("Blockify library disabled for " + host.getName());
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setAsyncBreakHandler(AsyncBreakHandler asyncBreakHandler) {
        this.asyncBreakHandler = asyncBreakHandler;
    }

    public AsyncBreakHandler getAsyncBreakHandler() {
        return asyncBreakHandler;
    }

    public void setBatchScheduler(BatchScheduler batchScheduler) {
        this.batchScheduler = batchScheduler;
    }

    public BatchScheduler getBatchScheduler() {
        return batchScheduler;
    }
}
