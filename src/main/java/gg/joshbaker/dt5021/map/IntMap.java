package gg.joshbaker.dt5021.map;

/**
 * Common contract for the two map implementations under comparison: an
 * open-addressing hash table and an unbalanced binary search tree. Both store
 * a primitive {@code int} key against a primitive {@code int} value.
 *
 * <p>Keeping a single interface lets the test and benchmark code drive either
 * structure through the same calls, so the comparison is genuinely like for
 * like.
 *
 * <p><b>Absent-key convention.</b> {@link #get(int)} returns {@link #NOT_FOUND}
 * when a key is not present. This keeps the read path free of object
 * allocation (no wrapper or result object per call), which matters for clean
 * timings and for the garbage-collection contrast between the two structures.
 * The cost is that {@link #NOT_FOUND} is reserved and must never be stored as a
 * real value; all test data stays well clear of it. Primitive-specialised maps
 * such as fastutil and Eclipse Collections use the same default-return-value
 * idea, so this is a recognised pattern rather than a shortcut.
 */
public interface IntMap {

    /** Reserved sentinel returned by {@link #get(int)} for an absent key. */
    int NOT_FOUND = Integer.MIN_VALUE;

    /**
     * Inserts a key, or overwrites the value if the key already exists (upsert).
     *
     * @return {@code true} if the key was newly added, {@code false} if an
     *         existing key had its value updated
     */
    boolean insert(int key, int value);

    /**
     * Looks up a key.
     *
     * @return the stored value, or {@link #NOT_FOUND} if the key is absent
     */
    int get(int key);

    /**
     * Removes a key if present.
     *
     * @return {@code true} if the key was found and removed, {@code false}
     *         otherwise
     */
    boolean delete(int key);

    /** @return the number of live keys currently stored. */
    int size();

    /**
     * Returns every live key in the structure's own iteration order. The hash
     * table yields keys in slot order (effectively unordered); the BST yields
     * them sorted ascending. This single polymorphic call is what makes the
     * ordered/unordered difference visible in the demo and verifiable in tests.
     */
    int[] keys();
}
