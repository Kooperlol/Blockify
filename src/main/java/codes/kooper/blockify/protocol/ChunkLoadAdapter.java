package codes.kooper.blockify.protocol;

import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.models.Stage;
import codes.kooper.blockify.models.View;
import codes.kooper.blockify.types.BlockifyChunk;
import com.github.retrooper.packetevents.event.SimplePacketListenerAbstract;
import com.github.retrooper.packetevents.event.simple.PacketPlaySendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * Paints subscribed virtual blocks into Paper's vanilla {@code CHUNK_DATA}.
 * Never cancels, drops, or unloads the chunk.
 */
public class ChunkLoadAdapter extends SimplePacketListenerAbstract {
    private final Blockify blockify;

    public ChunkLoadAdapter(Blockify blockify) {
        this.blockify = blockify;
    }

    @Override
    public void onPacketPlaySend(PacketPlaySendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.CHUNK_DATA) {
            return;
        }

        Player player = event.getPlayer();
        if (player == null) {
            return;
        }

        WrapperPlayServerChunkData chunkData = new WrapperPlayServerChunkData(event);
        Column column = chunkData.getColumn();
        BlockifyChunk blockifyChunk = new BlockifyChunk(column.getX(), column.getZ());

        List<Stage> stages = blockify.getStageManager().getStages(player);
        if (stages.isEmpty()) {
            return;
        }

        for (Stage stage : stages) {
            if (!stage.getWorld().equals(player.getWorld())) {
                continue;
            }
            if (!stage.getChunks().contains(blockifyChunk)) {
                continue;
            }
            if (!hasSubscribedViewsInStage(player, stage)) {
                continue;
            }

            int minSectionY = stage.getWorld().getMinHeight() >> 4;
            if (blockify.getBlockChangeManager().applyOverlay(player, column, blockifyChunk, minSectionY)) {
                event.markForReEncode(true);
            }
            return;
        }
    }

    private boolean hasSubscribedViewsInStage(Player player, Stage stage) {
        for (View view : blockify.getBlockChangeManager().getSubscribedViews(player)) {
            if (view.getStage() == stage) {
                return true;
            }
        }
        return false;
    }
}
