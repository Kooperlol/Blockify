package codes.kooper.blockify;

import codes.kooper.blockify.models.View;
import codes.kooper.blockify.types.BlockifyPosition;
import org.bukkit.entity.Player;

/**
 * Owns a private-mine dig so the packet thread does not mutate the view.
 * Return true when the break was queued.
 */
@FunctionalInterface
public interface AsyncBreakHandler {
    boolean offer(Player player, View view, BlockifyPosition position);
}
