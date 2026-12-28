package net.actinium.perf.uranium;

import it.unimi.dsi.fastutil.longs.Long2ObjectFunction;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import java.util.function.BiFunction;
import java.util.function.LongFunction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.DataLayer;
import org.jetbrains.annotations.Nullable;

public final class SharedLightMap extends Long2ObjectOpenHashMap<DataLayer> {
    private static final long HEIGHT_BITS = SectionPos.asLong(0, -1, 0);
    private static final int START_CAPACITY = 64;
    private static final int START_LOWEST = -5;
    private static final int START_HEIGHT = 26;
    private static final int SPARE_HEIGHT = 8;
    private static final long[] NONE = new long[0];

    private long[] keys;
    private DataLayer[][] columns;
    private long[] owned;
    private boolean keysShared;
    private boolean columnsShared;
    private int shift;
    private int columnCount;
    private int layerCount;
    private int lowest = START_LOWEST;
    private int height = START_HEIGHT;

    public SharedLightMap() {
        super(0);
        this.reset();
    }

    private SharedLightMap(SharedLightMap source) {
        super(0);
        this.keys = source.keys;
        this.columns = source.columns;
        this.owned = NONE;
        this.keysShared = true;
        this.columnsShared = true;
        this.shift = source.shift;
        this.columnCount = source.columnCount;
        this.layerCount = source.layerCount;
        this.lowest = source.lowest;
        this.height = source.height;
    }

    @Override
    public SharedLightMap clone() {
        this.keysShared = true;
        this.columnsShared = true;
        return new SharedLightMap(this);
    }

    @Override
    @Nullable
    public DataLayer get(long section) {
        DataLayer[] column = this.columns[this.slotOf(section | HEIGHT_BITS)];
        int y = SectionPos.y(section) - this.lowest;
        return column != null && y >= 0 && y < column.length ? column[y] : null;
    }

    @Override
    public boolean containsKey(long section) {
        return this.get(section) != null;
    }

    @Override
    @Nullable
    public DataLayer put(long section, DataLayer layer) {
        if (layer == null) {
            return this.remove(section);
        }

        int y = SectionPos.y(section);
        if (y < this.lowest || y >= this.lowest + this.height) {
            this.extendTo(y);
        }

        this.ownColumns();
        DataLayer[] column = this.writable(this.slotForNew(section | HEIGHT_BITS));
        DataLayer previous = column[y - this.lowest];
        column[y - this.lowest] = layer;
        if (previous == null) {
            this.layerCount++;
        }
        return previous;
    }

    @Override
    @Nullable
    public DataLayer remove(long section) {
        DataLayer previous = this.get(section);
        if (previous == null) {
            return null;
        }

        this.ownColumns();
        int slot = this.slotOf(section | HEIGHT_BITS);
        DataLayer[] column = this.writable(slot);
        column[SectionPos.y(section) - this.lowest] = null;
        this.layerCount--;
        if (isEmpty(column)) {
            this.removeColumn(slot);
        }
        return previous;
    }

    @Override
    public void clear() {
        this.reset();
    }

    @Override
    public int size() {
        return this.layerCount;
    }

    @Override
    public boolean isEmpty() {
        return this.layerCount == 0;
    }

    @Override
    public FastEntrySet<DataLayer> long2ObjectEntrySet() {
        return this.flatten().long2ObjectEntrySet();
    }

    @Override
    public LongSet keySet() {
        return this.flatten().keySet();
    }

    @Override
    public ObjectCollection<DataLayer> values() {
        return this.flatten().values();
    }

    @Override
    public boolean containsValue(Object value) {
        return this.flatten().containsValue(value);
    }

    @Override
    public DataLayer getOrDefault(long section, DataLayer fallback) {
        DataLayer layer = this.get(section);
        return layer != null ? layer : fallback;
    }

    @Override
    public DataLayer putIfAbsent(long section, DataLayer layer) {
        DataLayer present = this.get(section);
        return present != null ? present : this.put(section, layer);
    }

    @Override
    public boolean remove(long section, Object layer) {
        DataLayer present = this.get(section);
        if (present == null || !present.equals(layer)) {
            return false;
        }
        this.remove(section);
        return true;
    }

    @Override
    public boolean replace(long section, DataLayer expected, DataLayer layer) {
        DataLayer present = this.get(section);
        if (present == null || !present.equals(expected)) {
            return false;
        }
        this.put(section, layer);
        return true;
    }

    @Override
    public DataLayer replace(long section, DataLayer layer) {
        return this.containsKey(section) ? this.put(section, layer) : null;
    }

    @Override
    public DataLayer computeIfAbsent(long section, LongFunction<? extends DataLayer> factory) {
        DataLayer present = this.get(section);
        return present != null ? present : this.store(section, factory.apply(section));
    }

    @Override
    public DataLayer computeIfAbsent(long section, Long2ObjectFunction<? extends DataLayer> factory) {
        DataLayer present = this.get(section);
        return present != null ? present : this.store(section, factory.get(section));
    }

    @Override
    public DataLayer computeIfPresent(long section, BiFunction<? super Long, ? super DataLayer, ? extends DataLayer> update) {
        DataLayer present = this.get(section);
        return present == null ? null : this.store(section, update.apply(section, present));
    }

    @Override
    public DataLayer compute(long section, BiFunction<? super Long, ? super DataLayer, ? extends DataLayer> update) {
        return this.store(section, update.apply(section, this.get(section)));
    }

    @Override
    public DataLayer merge(long section, DataLayer layer, BiFunction<? super DataLayer, ? super DataLayer, ? extends DataLayer> update) {
        DataLayer present = this.get(section);
        return this.store(section, present == null ? layer : update.apply(present, layer));
    }

    private DataLayer store(long section, DataLayer layer) {
        this.put(section, layer);
        return layer;
    }

    @Override
    public boolean trim() {
        return true;
    }

    @Override
    public boolean trim(int size) {
        return true;
    }

    private void reset() {
        this.keys = new long[START_CAPACITY];
        this.columns = new DataLayer[START_CAPACITY][];
        this.owned = new long[START_CAPACITY / 64];
        this.keysShared = false;
        this.columnsShared = false;
        this.shift = 64 - Integer.numberOfTrailingZeros(START_CAPACITY);
        this.columnCount = 0;
        this.layerCount = 0;
    }

    private int homeOf(long key) {
        return (int) (key * 0x9E3779B97F4A7C15L >>> this.shift);
    }

    private int slotOf(long key) {
        long[] keys = this.keys;
        int mask = keys.length - 1;
        int slot = this.homeOf(key);
        while (keys[slot] != key && keys[slot] != 0L) {
            slot = slot + 1 & mask;
        }
        return slot;
    }

    private int slotForNew(long key) {
        int slot = this.slotOf(key);
        if (this.keys[slot] == key) {
            return slot;
        }

        this.ownKeys();
        if (++this.columnCount > this.keys.length / 8 * 5) {
            this.grow();
            slot = this.slotOf(key);
        }
        this.keys[slot] = key;
        this.columns[slot] = new DataLayer[this.height];
        this.setOwned(slot, true);
        return slot;
    }

    private void ownKeys() {
        if (this.keysShared) {
            this.keys = this.keys.clone();
            this.keysShared = false;
        }
    }

    private void ownColumns() {
        if (this.columnsShared) {
            this.columns = this.columns.clone();
            this.owned = new long[this.columns.length / 64];
            this.columnsShared = false;
        }
    }

    private DataLayer[] writable(int slot) {
        if (!this.isOwned(slot)) {
            this.columns[slot] = this.columns[slot].clone();
            this.setOwned(slot, true);
        }
        return this.columns[slot];
    }

    private boolean isOwned(int slot) {
        return (this.owned[slot >> 6] & 1L << slot) != 0L;
    }

    private void setOwned(int slot, boolean own) {
        if (own) {
            this.owned[slot >> 6] |= 1L << slot;
        } else {
            this.owned[slot >> 6] &= ~(1L << slot);
        }
    }

    private void grow() {
        long[] oldKeys = this.keys;
        DataLayer[][] oldColumns = this.columns;
        long[] oldOwned = this.owned;
        int capacity = oldKeys.length * 2;
        this.keys = new long[capacity];
        this.columns = new DataLayer[capacity][];
        this.owned = new long[capacity / 64];
        this.shift--;

        for (int i = 0; i < oldKeys.length; i++) {
            if (oldKeys[i] != 0L) {
                int slot = this.slotOf(oldKeys[i]);
                this.keys[slot] = oldKeys[i];
                this.columns[slot] = oldColumns[i];
                this.setOwned(slot, (oldOwned[i >> 6] & 1L << i) != 0L);
            }
        }
    }

    private void removeColumn(int hole) {
        this.ownKeys();
        int mask = this.keys.length - 1;
        for (int i = hole + 1 & mask; this.keys[i] != 0L; i = i + 1 & mask) {
            int home = this.homeOf(this.keys[i]);
            if ((i - home & mask) >= (i - hole & mask)) {
                this.keys[hole] = this.keys[i];
                this.columns[hole] = this.columns[i];
                this.setOwned(hole, this.isOwned(i));
                hole = i;
            }
        }

        this.keys[hole] = 0L;
        this.columns[hole] = null;
        this.setOwned(hole, false);
        this.columnCount--;
    }

    private void extendTo(int y) {
        this.ownColumns();
        int newLowest = y < this.lowest ? y - SPARE_HEIGHT : this.lowest;
        int newHeight = Math.max(this.lowest + this.height, y + SPARE_HEIGHT) - newLowest;
        for (int i = 0; i < this.columns.length; i++) {
            if (this.columns[i] != null) {
                DataLayer[] taller = new DataLayer[newHeight];
                System.arraycopy(this.columns[i], 0, taller, this.lowest - newLowest, this.height);
                this.columns[i] = taller;
                this.setOwned(i, true);
            }
        }
        this.lowest = newLowest;
        this.height = newHeight;
    }

    private static boolean isEmpty(DataLayer[] column) {
        for (DataLayer layer : column) {
            if (layer != null) {
                return false;
            }
        }
        return true;
    }

    private Long2ObjectOpenHashMap<DataLayer> flatten() {
        Long2ObjectOpenHashMap<DataLayer> flat = new Long2ObjectOpenHashMap<>(this.layerCount);
        for (int i = 0; i < this.keys.length; i++) {
            DataLayer[] column = this.columns[i];
            for (int y = 0; column != null && y < column.length; y++) {
                if (column[y] != null) {
                    flat.put(SectionPos.asLong(SectionPos.x(this.keys[i]), this.lowest + y, SectionPos.z(this.keys[i])), column[y]);
                }
            }
        }
        return flat;
    }
}
