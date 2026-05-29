package gg.joshbaker.dt5021.util;

import gg.joshbaker.dt5021.map.IntBSTMap;
import gg.joshbaker.dt5021.map.IntHashMap;
import gg.joshbaker.dt5021.map.IntMap;
import gg.joshbaker.dt5021.map.MapFactory;

/**
 * Systematic correctness checks. The same suite runs against both structures
 * through the {@link IntMap} interface, so any divergence in behaviour shows
 * up immediately. Set membership is verified against a primitive
 * {@code boolean[]} oracle rather than a library collection.
 *
 * <p>Coverage: empty state, single insert, upsert, delete of the three BST
 * shapes (leaf, one child, two children) reached organically by deleting every
 * key, reinsertion after deletion (which exercises hash-table tombstone reuse),
 * the absent-key sentinel, and bulk insert/lookup at a size that forces several
 * hash-table resizes.
 */
public final class CorrectnessTests {

    private static int checks;
    private static int failures;

    private CorrectnessTests() {
    }

    /** Runs the suite for both structures. @return true if everything passed. */
    public static boolean runAll() {
        checks = 0;
        failures = 0;

        runSuite("IntHashMap", IntHashMap::new);
        runSuite("IntHashMap(bad-hash)",
                () -> new IntHashMap(IntHashMap.DEFAULT_MAX_LOAD, false));
        runSuite("IntBSTMap", IntBSTMap::new);

        System.out.println();
        System.out.printf("Correctness: %d/%d checks passed.%n", checks - failures, checks);
        return failures == 0;
    }

    private static void runSuite(String name, MapFactory factory) {
        System.out.println("Testing " + name + " ...");

        emptyState(factory.create());
        singleInsertAndUpsert(factory.create());
        absentKeySentinel(factory.create());
        reinsertAfterDelete(factory.create());
        negativeKeys(factory.create());
        bulkInsertAndLookup(factory.create(), 5000);
        deleteEveryKey(factory.create(), 300);
    }

    /**
     * Bulk test data is drawn from {@code 0..n-1}, so negative keys never
     * exercise the structures otherwise. For {@link IntHashMap} that matters:
     * {@code homeIndex} sign-extends the {@code int} key into a {@code long}
     * before the Fibonacci multiply, then takes the top bits via unsigned
     * shift. A sign-handling bug would surface here and nowhere else.
     */
    private static void negativeKeys(IntMap m) {
        int[] keys = {-1, -100, -42, Integer.MIN_VALUE, Integer.MAX_VALUE};
        for (int k : keys) {
            check(m.insert(k, TestData.valueFor(k)), "negative: each insert is new");
        }
        check(m.size() == keys.length, "negative: size matches insert count");
        for (int k : keys) {
            check(m.get(k) == TestData.valueFor(k), "negative: each key reads back");
        }
        for (int k : keys) {
            check(m.delete(k), "negative: each delete returns true");
        }
        check(m.size() == 0, "negative: empty after deleting all");
    }

    private static void emptyState(IntMap m) {
        check(m.size() == 0, "empty: size is 0");
        check(m.get(123) == IntMap.NOT_FOUND, "empty: get returns sentinel");
        check(!m.delete(123), "empty: delete of absent key returns false");
        check(m.keys().length == 0, "empty: keys() is empty");
    }

    private static void singleInsertAndUpsert(IntMap m) {
        check(m.insert(42, 100), "single: first insert reports new key");
        check(m.size() == 1, "single: size is 1");
        check(m.get(42) == 100, "single: get returns the value");

        check(!m.insert(42, 200), "upsert: re-insert reports existing key");
        check(m.size() == 1, "upsert: size unchanged");
        check(m.get(42) == 200, "upsert: value overwritten");

        int[] ks = m.keys();
        check(ks.length == 1 && ks[0] == 42, "single: keys() holds the one key");
    }

    private static void absentKeySentinel(IntMap m) {
        m.insert(1, 11);
        m.insert(2, 22);
        check(m.get(999) == IntMap.NOT_FOUND, "absent: missing key returns sentinel");
        check(m.get(1) == 11 && m.get(2) == 22, "absent: present keys still read back");
    }

    private static void reinsertAfterDelete(IntMap m) {
        m.insert(7, 70);
        check(m.delete(7), "reinsert: delete returns true");
        check(m.get(7) == IntMap.NOT_FOUND, "reinsert: gone after delete");
        check(!m.delete(7), "reinsert: second delete returns false");
        check(m.insert(7, 71), "reinsert: re-add reports new key");
        check(m.get(7) == 71, "reinsert: value reads back after re-add");
        check(m.size() == 1, "reinsert: size is 1");
    }

    private static void bulkInsertAndLookup(IntMap m, int n) {
        int[] keys = TestData.distinctShuffled(n, 42L);

        for (int i = 0; i < n; i++) {
            check(m.insert(keys[i], TestData.valueFor(keys[i])), "bulk: each key is new");
        }
        check(m.size() == n, "bulk: size matches insert count");

        boolean allValuesOk = true;
        for (int k = 0; k < n; k++) {
            if (m.get(k) != TestData.valueFor(k)) {
                allValuesOk = false;
                break;
            }
        }
        check(allValuesOk, "bulk: every key returns its stored value");
        check(isPermutationOfRange(m.keys(), n), "bulk: keys() is the full key set");
        check(ordersCorrectly(m), "bulk: BST keys() are sorted ascending");

        // Delete every even key; odd keys must remain intact.
        int deleted = 0;
        for (int k = 0; k < n; k += 2) {
            if (m.delete(k)) deleted++;
        }
        check(m.size() == n - deleted, "bulk: size drops by the number deleted");

        boolean halfStateOk = true;
        for (int k = 0; k < n; k++) {
            int expected = (k % 2 == 0) ? IntMap.NOT_FOUND : TestData.valueFor(k);
            if (m.get(k) != expected) {
                halfStateOk = false;
                break;
            }
        }
        check(halfStateOk, "bulk: deleted keys gone, survivors intact");
        check(ordersCorrectly(m), "bulk: BST stays sorted after deletions");
    }

    /**
     * Inserts n keys then deletes them one at a time in a different random
     * order, checking the surviving set after every removal. Deleting from a
     * populated tree naturally exercises leaf, one-child, and two-child cases,
     * and the per-step check confirms the ordering invariant holds throughout.
     */
    private static void deleteEveryKey(IntMap m, int n) {
        int[] insertOrder = TestData.distinctShuffled(n, 9L);
        for (int i = 0; i < n; i++) {
            m.insert(insertOrder[i], TestData.valueFor(insertOrder[i]));
        }

        boolean[] present = new boolean[n];
        for (int k = 0; k < n; k++) present[k] = true;

        int[] deleteOrder = TestData.distinctShuffled(n, 5L);
        boolean ok = true;
        for (int i = 0; i < n && ok; i++) {
            int k = deleteOrder[i];
            if (!m.delete(k)) ok = false;
            present[k] = false;

            if (!matchesOracle(m.keys(), present)) ok = false;
            if (!ordersCorrectly(m)) ok = false;
        }
        check(ok, "delete-all: invariant holds after every single deletion");
        check(m.size() == 0, "delete-all: empty at the end");
    }

    // --- verification helpers -------------------------------------------

    /** True if {@code keys} is exactly each value 0..n-1 once, in any order. */
    private static boolean isPermutationOfRange(int[] keys, int n) {
        if (keys.length != n) return false;
        boolean[] seen = new boolean[n];
        for (int k : keys) {
            if (k < 0 || k >= n || seen[k]) return false;
            seen[k] = true;
        }
        return true;
    }

    /** True if {@code keys} is exactly the set of indices flagged in oracle. */
    private static boolean matchesOracle(int[] keys, boolean[] oracle) {
        int expected = 0;
        for (boolean b : oracle) if (b) expected++;
        if (keys.length != expected) return false;
        for (int k : keys) {
            if (k < 0 || k >= oracle.length || !oracle[k]) return false;
        }
        return true;
    }

    /**
     * The BST must return keys in ascending order; the hash table makes no
     * ordering promise, so it passes trivially.
     */
    private static boolean ordersCorrectly(IntMap m) {
        if (!(m instanceof IntBSTMap)) return true;
        int[] keys = m.keys();
        for (int i = 1; i < keys.length; i++) {
            if (keys[i] <= keys[i - 1]) return false;
        }
        return true;
    }

    private static void check(boolean condition, String description) {
        checks++;
        if (!condition) {
            failures++;
            System.out.println("  FAIL: " + description);
        }
    }
}
