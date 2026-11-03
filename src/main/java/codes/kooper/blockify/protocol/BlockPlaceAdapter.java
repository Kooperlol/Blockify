package codes.kooper.blockify.protocol;

import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.events.BlockifyPlaceEvent;
import codes.kooper.blockify.models.View;
import codes.kooper.blockify.types.BlockifyPosition;
import com.github.retrooper.packetevents.event.SimplePacketListenerAbstract;
import com.github.retrooper.packetevents.event.simple.PacketPlayReceiveEvent;
import com.github.retrooper.packetevents.event.simple.PacketPlaySendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerBlockPlacement;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

public class BlockPlaceAdapter extends SimplePacketListenerAbstract {
    private final Blockify blockify;

    public BlockPlaceAdapter(Blockify blockify) {
        this.blockify = blockify;
    }

    @Override
    public void onPacketPlayReceive(PacketPlayReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT) {
            return;
        }

        WrapperPlayClientPlayerBlockPlacement wrapper = new WrapperPlayClientPlayerBlockPlacement(event);
        Player player = event.getPlayer();

        if (blockify.getStageManager().getStages(player).isEmpty()) {
            return;
        }

        BlockifyPosition position = new BlockifyPosition(
                wrapper.getBlockPosition().getX(),
                wrapper.getBlockPosition().getY(),
                wrapper.getBlockPosition().getZ()
        );

        View view = blockify.getBlockChangeManager().resolveView(player, position);
        if (view == null) {
            return;
        }

        if (!view.isPlaceable()) {
            if (blockify.isEnabled() && blockify.getHost().isEnabled()) {
                blockify.getHost().getServer().getScheduler().runTask(blockify.getHost(),
                        () -> new BlockifyPlaceEvent(player, position, view, view.getStage()).callEvent());
            }
            event.setCancelled(true);
        }
    }

    @Override
    public void onPacketPlaySend(PacketPlaySendEvent event) {
        if (event.getPacketType() != PacketType.Play.Server.BLOCK_CHANGE) {
            return;
        }

        WrapperPlayServerBlockChange wrapper = new WrapperPlayServerBlockChange(event);
        Player player = event.getPlayer();

        if (blockify.getStageManager().getStages(player).isEmpty()) {
            return;
        }

        BlockifyPosition position = new BlockifyPosition(
                wrapper.getBlockPosition().getX(),
                wrapper.getBlockPosition().getY(),
                wrapper.getBlockPosition().getZ()
        );

        BlockData virtual = blockify.getBlockChangeManager().resolveBlock(player, position);
        if (virtual == null) {
            return;
        }

        if (!wrapper.getBlockState().getType().getName().equalsIgnoreCase(virtual.getMaterial().name())) {
            event.setCancelled(true);
        }
    }
}
