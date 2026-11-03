package codes.kooper.blockify;

import codes.kooper.blockify.types.BlockifyChunk;
import org.bukkit.Bukkit;

import java.util.Collection;
import java.util.stream.Collectors;

/**
 * Temporary mine/Jackhammer packet diagnostics. Grep console for {@code [MineDebug]}.
 */
public final class MineDebug {
    public static final boolean ENABLED = false;

    private MineDebug() {}

    public static void log(String message) {
        if (!ENABLED) {
            return;
        }
        Bukkit.getLogger().info("[MineDebug] " + message);
    }

    public static String chunks(Collection<BlockifyChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return "[]";
        }
        return chunks.stream()
            .map(chunk -> chunk.x() + "," + chunk.z())
            .sorted()
            .collect(Collectors.joining(" ", "[", "]"));
    }
}
