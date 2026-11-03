package codes.kooper.blockify.storage;

import codes.kooper.blockify.types.BlockifyChunk;
import codes.kooper.blockify.types.BlockifyPosition;

/**
 * Packs chunk X, section Y, and chunk Z into a single long key.
 * Section Y is biased so negative world sections (1.18+) are supported.
 */
public final class SectionKey {
    private static final int SECTION_Y_BIAS = 512;

    private SectionKey() {
    }

    public static long of(int chunkX, int sectionY, int chunkZ) {
        long biasedY = sectionY + SECTION_Y_BIAS;
        return ((long) chunkX & 0x3FFFFFL)
                | (((long) chunkZ & 0x3FFFFFL) << 22)
                | ((biasedY & 0x3FFL) << 44);
    }

    public static long of(BlockifyPosition position) {
        return of(position.getX() >> 4, position.getY() >> 4, position.getZ() >> 4);
    }

    public static int chunkX(long key) {
        int value = (int) (key & 0x3FFFFFL);
        return (value << 10) >> 10;
    }

    public static int chunkZ(long key) {
        int value = (int) ((key >>> 22) & 0x3FFFFFL);
        return (value << 10) >> 10;
    }

    public static int sectionY(long key) {
        return (int) ((key >>> 44) & 0x3FFL) - SECTION_Y_BIAS;
    }

    public static BlockifyChunk toChunk(long key) {
        return new BlockifyChunk(chunkX(key), chunkZ(key));
    }
}
