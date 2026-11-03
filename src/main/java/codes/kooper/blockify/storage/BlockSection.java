package codes.kooper.blockify.storage;

/**
 * Sparse 16x16x16 section of compact block-state ids. Empty sections use no array.
 */
public final class BlockSection {
    public static final int VOLUME = 16 * 16 * 16;

    private short[] data;
    private int count;

    public static int index(int localX, int localY, int localZ) {
        return (localY << 8) | (localZ << 4) | localX;
    }

    public synchronized short get(int index) {
        return data == null ? 0 : data[index];
    }

    public short get(int localX, int localY, int localZ) {
        return get(index(localX, localY, localZ));
    }

    public synchronized void set(int index, short id) {
        if (id == 0) {
            if (data == null) {
                return;
            }
            if (data[index] != 0) {
                data[index] = 0;
                count--;
                if (count == 0) {
                    data = null;
                }
            }
            return;
        }

        if (data == null) {
            data = new short[VOLUME];
        }
        if (data[index] == 0) {
            count++;
        }
        data[index] = id;
    }

    public void set(int localX, int localY, int localZ, short id) {
        set(index(localX, localY, localZ), id);
    }

    public synchronized boolean isEmpty() {
        return count == 0;
    }

    public int getCount() {
        return count;
    }

    public synchronized short[] getData() {
        return data;
    }

    /** Copy for readers on another thread (chunk overlay). */
    public synchronized short[] copyData() {
        if (data == null) {
            return null;
        }
        return data.clone();
    }

    public synchronized void clear() {
        data = null;
        count = 0;
    }
}
