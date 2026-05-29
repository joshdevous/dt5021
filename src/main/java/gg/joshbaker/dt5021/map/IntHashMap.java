package gg.joshbaker.dt5021.map;

/**
 * Open-addressing hash table mapping {@code int} to {@code int}, resolving
 * collisions by <b>linear probing</b>.
 *
 * <h2>Design choices and why</h2>
 * <ul>
 *   <li><b>Open addressing, not separate chaining.</b> All entries live in
 *       flat parallel arrays, so probing walks contiguous memory and stays
 *       cache-friendly. There are no per-entry node objects, so the only
 *       allocation is the occasional resize. That is the deliberate contrast
 *       with the tree, which allocates a node on every insert.</li>
 *   <li><b>Linear probing, accepting primary clustering.</b> Consecutive
 *       occupied slots tend to merge into runs that grow non-linearly with
 *       load: any key that hashes into a run lengthens it, accelerating its
 *       own future growth. This is the canonical weakness of linear probing
 *       against quadratic probing or double hashing, paid via an average
 *       probe length of roughly {@code 0.5 * (1 + 1/(1 - load))}. The trade
 *       is cache locality — walking a run touches contiguous memory, which
 *       the irregular step patterns of the alternatives do not. Capping
 *       {@code maxLoad} around 0.7 keeps the clustering manageable so the
 *       cache-locality win dominates.</li>
 *   <li><b>Power-of-two capacity.</b> Lets the home slot and probe wraparound
 *       use a bit-mask / shift instead of a costly {@code %} operation.</li>
 *   <li><b>Fibonacci (multiplicative) hashing.</b> The index is the top
 *       {@code k} bits of {@code key * 2^64/phi}. Multiplication mixes a key's
 *       information into the high bits, so we shift those down; masking the low
 *       bits after a multiply would spread strided keys poorly. This is what
 *       lets a power-of-two table cope with sequential keys, which a plain
 *       identity hash on a power-of-two table cannot.</li>
 *   <li><b>Tombstone deletion.</b> A removed slot is marked DELETED rather than
 *       EMPTY, so probe chains that pass through it survive. The load check
 *       counts tombstones, which guarantees an EMPTY slot always exists and
 *       therefore that every probe loop terminates.</li>
 *   <li><b>Tombstone-aware resize.</b> The new capacity is sized from the live
 *       count, not the slot occupancy, so a delete-heavy workload rehashes to a
 *       sensible size instead of growing without bound.</li>
 * </ul>
 */
public final class IntHashMap implements IntMap {

    // 2^64 / golden ratio, the standard multiplier for Fibonacci hashing.
    private static final long FIB = 0x9E3779B97F4A7C15L;

    // Per-slot states. byte[] defaults to zero, so a fresh table is all EMPTY.
    private static final byte EMPTY = 0;
    private static final byte OCCUPIED = 1;
    private static final byte DELETED = 2;

    private static final int INITIAL_CAPACITY = 16; // must be a power of two
    public static final double DEFAULT_MAX_LOAD = 0.7;

    private final double maxLoad;
    private final boolean fibonacciHashing;

    private int[] keys;
    private int[] values;
    private byte[] state;

    private int capacity;       // always a power of two
    private int shift;          // 64 - log2(capacity), for Fibonacci indexing
    private int threshold;      // resize once (live + tombstones) reaches this
    private int liveCount;      // OCCUPIED slots
    private int tombstoneCount; // DELETED slots
    private int allocations;    // backing-array sets created so far (initial + each resize)

    public IntHashMap() {
        this(DEFAULT_MAX_LOAD, true);
    }

    /** Construct with a non-default load factor, retaining Fibonacci hashing. */
    public IntHashMap(double maxLoad) {
        this(maxLoad, true);
    }

    /**
     * Full constructor. {@code fibonacciHashing = false} swaps in a degenerate
     * hash that sends every key to slot 0; used by the adversarial benchmark
     * to show empirically what a poor hash function costs (every operation
     * becomes O(n), regardless of insertion order).
     */
    public IntHashMap(double maxLoad, boolean fibonacciHashing) {
        if (!(maxLoad > 0.0 && maxLoad < 1.0)) {
            throw new IllegalArgumentException("maxLoad must be in (0, 1): " + maxLoad);
        }
        this.maxLoad = maxLoad;
        this.fibonacciHashing = fibonacciHashing;
        capacity = INITIAL_CAPACITY;
        keys = new int[capacity];
        values = new int[capacity];
        state = new byte[capacity];
        shift = shiftFor(capacity);
        threshold = (int) (capacity * maxLoad);
        liveCount = 0;
        tombstoneCount = 0;
        allocations = 1;
    }

    @Override
    public boolean insert(int key, int value) {
        // Counting tombstones in the load check is what keeps a free slot
        // available and stops a delete-heavy table from clustering solid.
        if (liveCount + tombstoneCount >= threshold) {
            int target = liveCount * 2;
            if (target < INITIAL_CAPACITY) target = INITIAL_CAPACITY;
            int newCapacity = getNewCapacity(target);
            resize(newCapacity);
        }
        return insertProbing(key, value);
    }

    private int getNewCapacity(int target) {
        int newCapacity = nextPowerOfTwo(target);
        // At maxLoad <= 0.5, "double the live count" collapses onto the
        // current capacity (nextPowerOfTwo rounds to the same power of
        // two we are already at), so the rehash spends O(n) work without
        // growing and the next insert triggers another resize. Force at
        // least one insert of headroom by doubling until the new
        // threshold strictly exceeds the live count.
        while ((int) (newCapacity * maxLoad) <= liveCount) {
            newCapacity *= 2;
        }
        return newCapacity;
    }

    @Override
    public int get(int key) {
        int i = homeIndex(key);
        while (true) {
            byte s = state[i];
            if (s == EMPTY) return NOT_FOUND;          // reached a gap: absent
            if (s == OCCUPIED && keys[i] == key) return values[i];
            i = (i + 1) & (capacity - 1);              // probe next, wrapping
        }
    }

    @Override
    public boolean delete(int key) {
        int i = homeIndex(key);
        while (true) {
            byte s = state[i];
            if (s == EMPTY) return false;              // absent
            if (s == OCCUPIED && keys[i] == key) {
                state[i] = DELETED;                    // tombstone, not EMPTY
                liveCount--;
                tombstoneCount++;
                return true;
            }
            i = (i + 1) & (capacity - 1);
        }
    }

    @Override
    public int size() {
        return liveCount;
    }

    @Override
    public int[] keys() {
        int[] out = new int[liveCount];
        int idx = 0;
        for (int i = 0; i < capacity; i++) {
            if (state[i] == OCCUPIED) out[idx++] = keys[i];
        }
        return out; // slot order: deliberately unordered
    }

    /** Current backing-array size. Exposed so the demo can show resizing. */
    public int capacity() {
        return capacity;
    }

    /**
     * Number of backing-array allocations performed: one at construction plus
     * one per resize. Reported by the allocation-contrast benchmark – the hash
     * table allocates O(log n) times across an insert sequence, against the
     * BST's one node per insert.
     */
    public int allocationCount() {
        return allocations;
    }

    // --- internals -------------------------------------------------------

    /**
     * Home slot for a key. Under the default ({@code fibonacciHashing = true})
     * this is the top {@code log2(capacity)} bits of {@code key * 2^64/phi}.
     * Under the degenerate path used by the adversarial benchmark every key
     * collapses onto slot 0.
     */
    private int homeIndex(int key) {
        if (fibonacciHashing) {
            return (int) ((key * FIB) >>> shift);
        }
        return 0;
    }

    /**
     * Full insert path: detects an existing key (for upsert), reuses the first
     * tombstone seen, and stops at the first EMPTY slot. Terminates because the
     * load factor keeps at least one EMPTY slot in the table.
     */
    private boolean insertProbing(int key, int value) {
        int i = homeIndex(key);
        int firstTomb = -1;
        while (true) {
            byte s = state[i];
            if (s == EMPTY) {
                // Key confirmed absent. Prefer an earlier tombstone if we saw
                // one, which keeps probe chains short.
                int slot = (firstTomb != -1) ? firstTomb : i;
                if (state[slot] == DELETED) tombstoneCount--;
                keys[slot] = key;
                values[slot] = value;
                state[slot] = OCCUPIED;
                liveCount++;
                return true;
            } else if (s == OCCUPIED) {
                if (keys[i] == key) {
                    values[i] = value; // upsert
                    return false;
                }
            } else { // DELETED
                if (firstTomb == -1) firstTomb = i;
            }
            i = (i + 1) & (capacity - 1);
        }
    }

    /**
     * Rehashes every live entry into a new table of the given capacity.
     * Tombstones are dropped in the process, so this doubles as tombstone
     * cleanup. The new size comes from the live count, so heavy deletion can
     * shrink the table rather than only ever growing it.
     */
    private void resize(int newCapacity) {
        int[] oldKeys = keys;
        int[] oldValues = values;
        byte[] oldState = state;

        keys = new int[newCapacity];
        values = new int[newCapacity];
        state = new byte[newCapacity];
        capacity = newCapacity;
        shift = shiftFor(newCapacity);
        threshold = (int) (newCapacity * maxLoad);
        liveCount = 0;
        tombstoneCount = 0;
        allocations++;

        for (int i = 0; i < oldKeys.length; i++) {
            if (oldState[i] == OCCUPIED) {
                insertClean(oldKeys[i], oldValues[i]);
            }
        }
    }

    /**
     * Insert used only during a rehash, where keys are known unique and no
     * tombstones exist, so it just walks to the first EMPTY slot.
     */
    private void insertClean(int key, int value) {
        int i = homeIndex(key);
        while (state[i] == OCCUPIED) {
            i = (i + 1) & (capacity - 1);
        }
        keys[i] = key;
        values[i] = value;
        state[i] = OCCUPIED;
        liveCount++;
    }

    /** Smallest power of two greater than or equal to {@code n} (n >= 1). */
    private static int nextPowerOfTwo(int n) {
        if (n < 1) return 1;
        n--;
        n |= n >> 1;
        n |= n >> 2;
        n |= n >> 4;
        n |= n >> 8;
        n |= n >> 16;
        return n + 1;
    }

    /** Shift amount placing the top log2(capacity) bits into the low bits. */
    private static int shiftFor(int capacity) {
        int k = 0;
        int c = capacity;
        while (c > 1) {
            c >>= 1;
            k++;
        }
        return 64 - k;
    }
}
