package gg.joshbaker.dt5021.util;

import gg.joshbaker.dt5021.map.IntMap;

/**
 * Deterministic test-data generation, built by hand so the benchmark has no
 * library dependency at all (a random-number generator is not a data
 * structure, but hand-rolling it removes any doubt about the no-library rule).
 * A fixed seed makes every run reproducible.
 */
public final class TestData {

    private TestData() {
    }

    /**
     * A small xorshift64 pseudo-random generator. Fast, deterministic, and
     * about ten lines. The low-order modulo bias in {@link #nextInt(int)} is
     * negligible for shuffling test data.
     */
    public static final class Xorshift {
        private long state;

        public Xorshift(long seed) {
            // A zero state would stay zero forever, so swap it for a constant.
            this.state = (seed == 0) ? FIB_SEED : seed;
        }

        private static final long FIB_SEED = 0x9E3779B97F4A7C15L;

        /** Returns a non-negative int in {@code [0, bound)}. */
        public int nextInt(int bound) {
            long x = state;
            x ^= x << 13;
            x ^= x >>> 7;
            x ^= x << 17;
            state = x;
            return (int) ((x >>> 1) % bound); // >>> 1 keeps it non-negative
        }
    }

    /**
     * Keys {@code 0..n-1} in ascending order. Used as the adversarial input for
     * the BST, since sorted insertion is its worst case.
     */
    public static int[] ascending(int n) {
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = i;
        return a;
    }

    /**
     * A random permutation of {@code 0..n-1}: distinct keys in random order,
     * produced by a Fisher-Yates shuffle. Distinctness comes for free from
     * permuting a range, so no set is needed to deduplicate.
     */
    public static int[] distinctShuffled(int n, long seed) {
        int[] a = ascending(n);
        Xorshift rng = new Xorshift(seed);
        for (int i = n - 1; i > 0; i--) {
            int j = rng.nextInt(i + 1);
            int t = a[i];
            a[i] = a[j];
            a[j] = t;
        }
        return a;
    }

    /**
     * Deterministic value for a key, used so lookups can be verified. Stays a
     * long way from {@link IntMap#NOT_FOUND} for any realistic key.
     */
    public static int valueFor(int key) {
        return key * 31 + 7;
    }
}
