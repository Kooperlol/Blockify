package codes.kooper.blockify.protocol;

import codes.kooper.blockify.AsyncBreakHandler;
import codes.kooper.blockify.Blockify;
import codes.kooper.blockify.events.BlockifyBreakEvent;
import codes.kooper.blockify.events.BlockifyInteractEvent;
import codes.kooper.blockify.models.View;
import codes.kooper.blockify.types.BlockifyPosition;
import com.github.retrooper.packetevents.event.SimplePacketListenerAbstract;
import com.github.retrooper.packetevents.event.simple.PacketPlayReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;

import java.util.Objects;

public class BlockDigAdapter extends SimplePacketListenerAbstract {
    private final Blockify blockify;

    public BlockDigAdapter(Blockify blockify) {
        this.blockify = blockify;
    }

    @Override
    public void onPacketPlayReceive(PacketPlayReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_DIGGING) {
            return;
        }

        WrapperPlayClientPlayerDigging wrapper = new WrapperPlayClientPlayerDigging(event);
        DiggingAction actionType = wrapper.getAction();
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

        BlockData blockData = view.getBlock(position);
        if (blockify.isEnabled() && blockify.getHost().isEnabled()) {
            blockify.getHost().getServer().getScheduler().runTask(blockify.getHost(),
                    () -> new BlockifyInteractEvent(player, position, blockData, view, view.getStage()).callEvent());
        }

        if (!view.isBreakable()) {
            event.setCancelled(true);
            return;
        }

        if (actionType == DiggingAction.FINISHED_DIGGING || canInstantBreak(player, blockData)) {
            AsyncBreakHandler asyncBreak = blockify.getAsyncBreakHandler();
            if (asyncBreak != null && asyncBreak.offer(player, view, position)) {
                return;
            }

            BlockifyBreakEvent blockifyBreakEvent = new BlockifyBreakEvent(player, position, blockData, view, view.getStage());
            blockifyBreakEvent.callEvent();

            if (blockifyBreakEvent.isCancelled()) {
                blockify.getBlockChangeManager().sendImmediateBlockChange(player, position);
                return;
            }

            view.setBlockSilent(position, Material.AIR.createBlockData());
            for (Player viewer : view.getOnlineSubscribers()) {
                blockify.getBlockChangeManager().sendImmediateBlockChange(viewer, position);
            }
        }
    }

    private boolean canInstantBreak(Player player, BlockData blockData) {
        ItemStack tool = player.getInventory().getItemInMainHand();
        int hasteLevel = player.hasPotionEffect(PotionEffectType.HASTE)
                ? Objects.requireNonNull(player.getPotionEffect(PotionEffectType.HASTE)).getAmplifier() + 1
                : 0;

        if (player.getGameMode() == GameMode.CREATIVE) {
            return true;
        }

        double breakSpeed = blockData.getDestroySpeed(tool, true);
        double hasteMultiplier = 1 + (hasteLevel * 0.2);
        breakSpeed *= hasteMultiplier;
        double hardness = blockData.getMaterial().getHardness();
        return breakSpeed >= hardness * 30;
    }
}
