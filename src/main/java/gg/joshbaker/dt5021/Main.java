package gg.joshbaker.dt5021;

import gg.joshbaker.dt5021.map.IntBSTMap;
import gg.joshbaker.dt5021.map.IntHashMap;
import gg.joshbaker.dt5021.map.IntMap;
import gg.joshbaker.dt5021.util.Benchmark;
import gg.joshbaker.dt5021.util.CorrectnessTests;
import gg.joshbaker.dt5021.util.TestData;

/**
 * Drives the whole submission: a short demonstration of every operation on both
 * structures, the systematic correctness suite, and the empirical benchmarks.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        banner("DT5021 - Hash table vs Binary search tree");

        // Cold-vs-warm must run first: every "cold" reading must be the very
        // first call to that op, before the JIT compiles its hot loop.
        banner("JIT warm-up demonstration");
        Benchmark.runColdVsWarm();

        demonstrate("Open-addressing hash table", new IntHashMap());
        demonstrate("Unbalanced binary search tree", new IntBSTMap());
        orderingContrast();

        banner("Correctness tests");
        boolean ok = CorrectnessTests.runAll();
        if (!ok) {
            System.out.println("Correctness failures detected - stopping before benchmarks.");
            return;
        }

        banner("Empirical benchmarks");
        Benchmark.runScaling();
        Benchmark.runAdversarial();
        Benchmark.runResizeSpikes();
        Benchmark.runLoadFactorSweep();
        Benchmark.runAllocationContrast();

        System.out.println();
        System.out.println("Done.");
    }

    /** Walks through insert, search, and delete on one structure, with output. */
    private static void demonstrate(String title, IntMap map) {
        banner(title);

        System.out.println("Insert 8 keys (value = key * 31 + 7):");
        int[] keys = {50, 30, 70, 20, 40, 60, 80, 35};
        for (int k : keys) {
            boolean added = map.insert(k, TestData.valueFor(k));
            System.out.printf("  insert(%2d) -> %s%n", k, added ? "added" : "updated");
        }
        System.out.println("  size = " + map.size());

        System.out.println("Upsert an existing key:");
        boolean added = map.insert(50, 999);
        System.out.printf("  insert(50, 999) -> %s, get(50) = %d%n",
                added ? "added" : "updated", map.get(50));

        System.out.println("Search:");
        System.out.printf("  get(40)  = %d (present)%n", map.get(40));
        System.out.printf("  get(999) = %s (absent -> sentinel)%n",
                map.get(999) == IntMap.NOT_FOUND ? "NOT_FOUND" : Integer.toString(map.get(999)));

        System.out.println("Delete:");
        System.out.printf("  delete(70) -> %b, get(70) = %s%n",
                map.delete(70),
                map.get(70) == IntMap.NOT_FOUND ? "NOT_FOUND" : Integer.toString(map.get(70)));
        System.out.printf("  delete(999) -> %b (was not present)%n", map.delete(999));
        System.out.println("  size = " + map.size());

        System.out.println("Contents (this structure's iteration order):");
        System.out.println("  " + format(map.keys()));
        System.out.println();
    }

    /** Inserts the same keys into both structures to show ordered vs unordered. */
    private static void orderingContrast() {
        banner("Ordered vs unordered traversal");
        int[] keys = TestData.distinctShuffled(12, 3L);
        System.out.println("Insertion order: " + format(keys));

        IntMap hash = new IntHashMap();
        IntMap bst = new IntBSTMap();
        for (int k : keys) {
            hash.insert(k, TestData.valueFor(k));
            bst.insert(k, TestData.valueFor(k));
        }

        System.out.println("Hash table keys(): " + format(hash.keys()) + "   (slot order, unordered)");
        System.out.println("BST keys():        " + format(bst.keys()) + "   (sorted, for free)");
        System.out.println();
    }

    /** Formats an int array as a bracketed list, without java.util. */
    private static String format(int[] a) {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < a.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(a[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    private static void banner(String title) {
        System.out.println();
        System.out.println("=== " + title + " ===");
    }
}
