package gg.joshbaker.dt5021.util;

import gg.joshbaker.dt5021.map.IntBSTMap;
import gg.joshbaker.dt5021.map.IntHashMap;
import gg.joshbaker.dt5021.map.IntMap;
import gg.joshbaker.dt5021.map.MapFactory;

/**
 * Empirical timing harness. Hand-rolled – not JMH – and deliberately careful
 * about the things that make naive Java timings wrong: JIT warm-up, dead-code
 * elimination, GC-driven variance, and load-factor sensitivity.
 *
 * <p>Sections, in the order {@link gg.joshbaker.dt5021.Main} invokes them:
 *
 * <ol>
 *   <li>{@link #runColdVsWarm()} – cold (first call) vs warm (median of
 *       repeated calls). Evidences JIT compilation directly: the cold pass
 *       runs interpreted (or only briefly tier-1 compiled); the warm pass
 *       runs after C2 has compiled the hot loops. The ratio is the JIT
 *       speed-up, made visible rather than asserted.</li>
 *   <li>{@link #runScaling()} – insert, search-hit, search-miss, delete at
 *       geometrically increasing sizes. Reports <b>min / median / max</b>
 *       per cell so GC-driven tail latency (most pronounced on the BST,
 *       which allocates per insert) is visible in the numbers themselves
 *       rather than smoothed away by a single-number average.</li>
 *   <li>{@link #runAdversarial()} – BST on sorted input plus an
 *       <i>intentionally degenerate</i> hash table (every key hashes to
 *       slot 0). Same O(n) worst case, different causes: the BST degrades
 *       from input order, the table from a poor hash function.</li>
 *   <li>{@link #runResizeSpikes()} – per-block insert timings across one
 *       fresh build. Surfaces the resize spikes that an averaged
 *       single-number benchmark hides, evidencing amortised-O(1) directly.</li>
 *   <li>{@link #runLoadFactorSweep()} – sweeps the table's max load factor.
 *       Defends "why 0.7" by showing the empirical knee.</li>
 *   <li>{@link #runAllocationContrast()} – allocation counts per structure.
 *       The hash table allocates O(log n) times across an insert sequence;
 *       the BST allocates exactly n times. Direct evidence for the
 *       GC-pressure argument.</li>
 * </ol>
 *
 * <p>Mitigations applied throughout:
 * <ul>
 *   <li><b>Warm-up.</b> Untimed passes before any measurement so hot methods
 *       are C2-compiled before timing starts.</li>
 *   <li><b>Dead-code elimination.</b> Every result feeds a {@code volatile}
 *       {@link #sink}, so the JIT cannot prove the loop is unused and delete
 *       it.</li>
 *   <li><b>Variance.</b> Each cell is min/median/max over several timed
 *       repetitions, robust to GC outliers in a way a mean is not.</li>
 * </ul>
 *
 * <p>Results remain indicative only: a single machine, a single JVM, and
 * synthetic uniform keys. JMH would add fork isolation and constant-folding
 * guards. For a truly cold reference, run also under {@code java -Xint},
 * which disables JIT entirely and shows interpreted-only timings.
 */
public final class Benchmark {

    /**
     * Publish target whose volatile write makes the loop result observable, so
     * the JIT cannot dead-code-eliminate the work that produced it. Written via
     * plain assignment ({@code sink = x}), not compound ({@code sink += x}): we
     * never read sink, so accumulation is meaningless theatre — and a long
     * write to a volatile is atomic in Java, whereas the compound form is a
     * read-modify-write that is not (would race if the harness were ever made
     * multi-threaded).
     */
    static volatile long sink;

    private Benchmark() {
    }

    // ====================================================================
    // Section 1 – JIT warm-up demonstration
    // ====================================================================

    /**
     * Side-by-side cold (first call, no warm-up) vs warm (median of repeated
     * calls) timings. Must run before any other code exercises the data
     * structures, otherwise the JIT has already compiled their hot loops and
     * the "cold" measurement is meaningless.
     */
    public static void runColdVsWarm() {
        int n = 100_000;
        int[] keys = TestData.distinctShuffled(n, 42L);
        int[] missKeys = TestData.distinctShuffled(n, 1234L);
        for (int i = 0; i < missKeys.length; i++) missKeys[i] += n; // all absent

        System.out.println("Cold (first call) vs warm (median of 10 batches) - ns/op, n = " + n);
        System.out.println("Cold timings include JVM interpreter and possibly tier-1 (C1) compilation;");
        System.out.println("warm timings reflect steady-state C2-compiled code. The ratio is the JIT speed-up.");
        System.out.println();
        System.out.printf("%-12s %-8s %12s %12s %12s%n",
                "structure", "op", "cold", "warm", "cold/warm");
        System.out.println("-----------------------------------------------------------");

        // Order matters: each op's cold reading must be its first ever call.
        coldVsWarmRow("HashMap", "insert", IntHashMap::new, keys, missKeys);
        coldVsWarmRow("HashMap", "hit", IntHashMap::new, keys, missKeys);
        coldVsWarmRow("HashMap", "miss", IntHashMap::new, keys, missKeys);
        coldVsWarmRow("HashMap", "delete", IntHashMap::new, keys, missKeys);
        coldVsWarmRow("BST",     "insert", IntBSTMap::new,  keys, missKeys);
        coldVsWarmRow("BST",     "hit", IntBSTMap::new,  keys, missKeys);
        coldVsWarmRow("BST",     "miss", IntBSTMap::new,  keys, missKeys);
        coldVsWarmRow("BST",     "delete", IntBSTMap::new,  keys, missKeys);
    }

    private static void coldVsWarmRow(String name, String op, MapFactory f, int[] keys, int[] missKeys) {
        long cold = timeOp(op, f, keys, missKeys);

        // Warm: 3 untimed passes to compile, then median of 10.
        for (int i = 0; i < 3; i++) timeOp(op, f, keys, missKeys);
        long[] warmTimes = new long[10];
        for (int i = 0; i < warmTimes.length; i++) warmTimes[i] = timeOp(op, f, keys, missKeys);
        long warmMedian = sortedCopy(warmTimes)[warmTimes.length / 2];

        double inv = 1.0 / keys.length;
        System.out.printf("%-12s %-8s %12.1f %12.1f %12.1fx%n",
                name, op, cold * inv, warmMedian * inv, cold / (double) warmMedian);
    }

    /** Times one batch of the named op against a fresh map; returns total nanos. */
    private static long timeOp(String op, MapFactory f, int[] keys, int[] missKeys) {
        return switch (op) {
            case "insert" -> timeInsertBatch(f, keys);
            case "hit" -> timeSearchBatch(buildFull(f, keys), keys);
            case "miss" -> timeSearchBatch(buildFull(f, keys), missKeys);
            case "delete" -> timeDeleteBatch(f, keys);
            default -> throw new IllegalArgumentException(op);
        };
    }

    // ====================================================================
    // Section 2 – Scaling, with min/median/max
    // ====================================================================

    public static void runScaling() {
        int[] sizes = {1_000, 10_000, 100_000, 1_000_000};
        MapFactory hash = IntHashMap::new;
        MapFactory bst = IntBSTMap::new;
        int warmup = 2;
        int reps = 15;

        System.out.println("Scaling - ns/op, min/median/max over " + reps + " timed batches"
                + " after " + warmup + " warm-up passes");
        System.out.println("The min-vs-max spread is the GC story: the BST allocates a Node per insert,");
        System.out.println("so a young-gen collection lands somewhere inside most batches and inflates max.");
        System.out.println("Search-miss (no key found) measured separately: open addressing's miss path");
        System.out.println("probes until an EMPTY slot, so it is consistently slower than hit.");

        runScalingOp("Insert",      sizes, hash, bst, warmup, reps, Op.INSERT);
        runScalingOp("Search-hit",  sizes, hash, bst, warmup, reps, Op.SEARCH_HIT);
        runScalingOp("Search-miss", sizes, hash, bst, warmup, reps, Op.SEARCH_MISS);
        runScalingOp("Delete",      sizes, hash, bst, warmup, reps, Op.DELETE);
    }

    private enum Op { INSERT, SEARCH_HIT, SEARCH_MISS, DELETE }

    private static void runScalingOp(String label, int[] sizes,
                                     MapFactory hash, MapFactory bst,
                                     int warmup, int reps, Op op) {
        System.out.println();
        System.out.println(label + " (ns/op):");
        System.out.printf("%-10s %10s %10s %10s %10s%n", "structure", "n", "min", "median", "max");
        System.out.println("--------------------------------------------------");
        for (int n : sizes) {
            int[] keys = TestData.distinctShuffled(n, 42L);
            int[] miss = absentKeys(n, 1234L);
            statsRow("HashMap", n, measure(hash, keys, miss, warmup, reps, op));
            statsRow("BST",     n, measure(bst,  keys, miss, warmup, reps, op));
        }
    }

    private static Stats measure(MapFactory f, int[] keys, int[] miss,
                                 int warmup, int reps, Op op) {
        // Warm-up
        for (int w = 0; w < warmup; w++) timeOp(opName(op), f, keys, miss);
        long[] times = new long[reps];
        for (int r = 0; r < reps; r++) times[r] = timeOp(opName(op), f, keys, miss);
        return Stats.from(times, keys.length);
    }

    private static String opName(Op op) {
        return switch (op) {
            case INSERT -> "insert";
            case SEARCH_HIT -> "hit";
            case SEARCH_MISS -> "miss";
            case DELETE -> "delete";
        };
    }

    // ====================================================================
    // Section 3 – Adversarial input
    // ====================================================================

    /**
     * Same O(n) worst case, different causes. The BST collapses to a linked
     * list on sorted insertion. The hash table is insensitive to insertion
     * order – but with a degenerate hash function (every key to slot 0) it
     * becomes O(n^2) regardless of order, which the row labelled "HashMap-bad"
     * demonstrates as the structural mirror of BST-sorted.
     */
    public static void runAdversarial() {
        int[] sizes = {1_000, 5_000, 20_000};
        MapFactory hash    = IntHashMap::new;
        MapFactory hashBad = () -> new IntHashMap(IntHashMap.DEFAULT_MAX_LOAD, false);
        MapFactory bst     = IntBSTMap::new;
        int warmup = 1;
        int reps = 3;

        System.out.println();
        System.out.println("Adversarial input - insert ns/op (median).");
        System.out.println("BST sorted: every insert lands on the rightmost spine -> O(n) per insert, O(n^2) total.");
        System.out.println("HashMap-bad: every key hashes to slot 0 -> O(n) probing per insert, O(n^2) total.");
        System.out.println("The hash table is insensitive to *insertion order* (random and sorted match), so");
        System.out.println("the degeneration is attributable to the hash function, not the input – a clean");
        System.out.println("decoupling that the BST cannot offer.");
        System.out.println();
        System.out.printf("%-14s %10s %14s %14s%n", "structure", "n", "sorted", "random");
        System.out.println("-------------------------------------------------------------");

        for (int n : sizes) {
            int[] sorted = TestData.ascending(n);
            int[] random = TestData.distinctShuffled(n, 7L);

            row2("BST",         n, medianInsert(bst, sorted, warmup, reps),
                                    medianInsert(bst, random, warmup, reps));
            row2("HashMap",     n, medianInsert(hash, sorted, warmup, reps),
                                    medianInsert(hash, random, warmup, reps));
            row2("HashMap-bad", n, medianInsert(hashBad, sorted, warmup, reps),
                                    medianInsert(hashBad, random, warmup, reps));
        }
    }

    private static double medianInsert(MapFactory f, int[] keys, int warmup, int reps) {
        for (int w = 0; w < warmup; w++) timeInsertBatch(f, keys);
        long[] times = new long[reps];
        for (int r = 0; r < reps; r++) times[r] = timeInsertBatch(f, keys);
        return sortedCopy(times)[reps / 2] / (double) keys.length;
    }

    // ====================================================================
    // Section 4 – Resize spike trace
    // ====================================================================

    /**
     * Per-block insert times across one fresh {@link IntHashMap} build,
     * printed as CSV between explicit markers. The spikes are the resize
     * events: capacity doubles and every live entry is rehashed, so a single
     * insert at that boundary pays O(current size) work. The point of the
     * trace is that the amortised-O(1) figure reported by {@link #runScaling}
     * is a sequence average across a curve that is anything but flat.
     */
    public static void runResizeSpikes() {
        int n = 50_000;
        int block = 100;
        int[] keys = TestData.distinctShuffled(n, 42L);

        // Warm up the hot path so the curve reflects the cost of the algorithm,
        // not interpretation. Cold contamination would dwarf the resize spikes.
        for (int w = 0; w < 2; w++) {
            IntHashMap m = new IntHashMap();
            for (int i = 0; i < n; i++) m.insert(keys[i], TestData.valueFor(keys[i]));
            sink = m.size();
        }

        System.out.println();
        System.out.println("Per-block insert trace, IntHashMap, n = " + n + ", block = " + block + " inserts");
        System.out.println("Each spike marks a resize: capacity doubles and live entries are rehashed.");
        System.out.println("--- BEGIN CSV ---");
        System.out.println("block_start,batch_ns,ns_per_op,capacity_after,allocations_after");

        IntHashMap m = new IntHashMap();
        for (int start = 0; start < n; start += block) {
            int end = start + block;
            if (end > n) end = n;
            long t0 = System.nanoTime();
            for (int i = start; i < end; i++) {
                m.insert(keys[i], TestData.valueFor(keys[i]));
            }
            long batch = System.nanoTime() - t0;
            int batchSize = end - start;
            System.out.printf("%d,%d,%.1f,%d,%d%n",
                    start, batch, batch / (double) batchSize,
                    m.capacity(), m.allocationCount());
        }
        System.out.println("--- END CSV ---");
        sink = m.size();
    }

    // ====================================================================
    // Section 5 – Load factor sweep
    // ====================================================================

    /**
     * Insert ns/op across a sweep of max-load-factor settings. Open addressing
     * is highly sensitive to load: average probe length grows roughly as
     * {@code 1 / (1 - load)}, so the curve is flat-ish in the safe band and
     * climbs steeply past ~0.8. The chosen default (0.7) sits just before that
     * knee, trading a little memory for stable lookup cost.
     */
    public static void runLoadFactorSweep() {
        int n = 100_000;
        int[] keys = TestData.distinctShuffled(n, 42L);
        double[] loads = {0.50, 0.60, 0.70, 0.80, 0.90, 0.95};
        int warmup = 2;
        int reps = 5;

        System.out.println();
        System.out.println("Insert ns/op vs max load factor, IntHashMap, n = " + n);
        System.out.println("Average probe length under linear probing grows like 1/(1 - load),");
        System.out.println("so the curve climbs sharply past ~0.8. The default 0.7 sits before the knee.");
        System.out.println();
        System.out.printf("%-10s %10s %10s %10s %10s%n",
                "max_load", "min", "median", "max", "resizes");
        System.out.println("--------------------------------------------------------");

        for (double load : loads) {
            MapFactory f = makeFactory(load);
            for (int w = 0; w < warmup; w++) timeInsertBatch(f, keys);
            long[] times = new long[reps];
            int resizes = 0;
            for (int r = 0; r < reps; r++) {
                IntHashMap m = new IntHashMap(load);
                long start = System.nanoTime();
                for (int i = 0; i < n; i++) m.insert(keys[i], TestData.valueFor(keys[i]));
                times[r] = System.nanoTime() - start;
                resizes = m.allocationCount() - 1; // alloc count = initial + resizes
                sink = m.size();
            }
            Stats s = Stats.from(times, n);
            System.out.printf("%-10.2f %10.1f %10.1f %10.1f %10d%n",
                    load, s.min, s.median, s.max, resizes);
        }
    }

    private static MapFactory makeFactory(double load) {
        return () -> new IntHashMap(load);
    }

    // ====================================================================
    // Section 6 – Allocation contrast
    // ====================================================================

    /**
     * Counts allocations across a full insert pass. The hash table allocates
     * three backing arrays at construction plus one set per resize – log-many
     * across an insert sequence. The BST allocates one Node per insert – n
     * exactly. This is the structural source of the GC-pause asymmetry visible
     * in {@link #runScaling}'s min/max spread.
     */
    public static void runAllocationContrast() {
        int[] sizes = {1_000, 10_000, 100_000, 1_000_000};

        System.out.println();
        System.out.println("Allocation count after a full insert pass (random keys, n distinct).");
        System.out.println("HashMap: backing-array sets (initial + per resize, so ~ log2(n / 0.7)).");
        System.out.println("BST:     Node objects (one per insert, so exactly n).");
        System.out.println();
        System.out.printf("%-10s %10s %15s %15s%n", "structure", "n", "allocations", "per-insert");
        System.out.println("------------------------------------------------------");

        for (int n : sizes) {
            int[] keys = TestData.distinctShuffled(n, 42L);

            IntHashMap h = new IntHashMap();
            for (int i = 0; i < n; i++) h.insert(keys[i], TestData.valueFor(keys[i]));
            System.out.printf("%-10s %10d %15d %15.4f%n",
                    "HashMap", n, h.allocationCount(), h.allocationCount() / (double) n);
            sink = h.size();

            IntBSTMap b = new IntBSTMap();
            for (int i = 0; i < n; i++) b.insert(keys[i], TestData.valueFor(keys[i]));
            System.out.printf("%-10s %10d %15d %15.4f%n",
                    "BST", n, b.allocationCount(), b.allocationCount() / (double) n);
            sink = b.size();
        }
    }

    // ====================================================================
    // Timing primitives
    // ====================================================================

    /** Times inserting every key into a fresh map; returns total nanoseconds. */
    private static long timeInsertBatch(MapFactory f, int[] keys) {
        IntMap m = f.create();
        long start = System.nanoTime();
        for (int key : keys) {
            m.insert(key, TestData.valueFor(key));
        }
        long elapsed = System.nanoTime() - start;
        sink = m.size();
        return elapsed;
    }

    /** Times getting every probe key against the supplied (already built) map. */
    private static long timeSearchBatch(IntMap m, int[] probe) {
        long acc = 0;
        long start = System.nanoTime();
        for (int j : probe) acc += m.get(j);
        long elapsed = System.nanoTime() - start;
        sink = acc;
        return elapsed;
    }

    /** Times deleting every key from a freshly built map; returns total nanoseconds. */
    private static long timeDeleteBatch(MapFactory f, int[] keys) {
        IntMap m = buildFull(f, keys);
        long start = System.nanoTime();
        for (int key : keys) m.delete(key);
        long elapsed = System.nanoTime() - start;
        sink = m.size();
        return elapsed;
    }

    private static IntMap buildFull(MapFactory f, int[] keys) {
        IntMap m = f.create();
        for (int key : keys) {
            m.insert(key, TestData.valueFor(key));
        }
        return m;
    }

    /**
     * Returns n distinct keys guaranteed absent from a map built with
     * {@code TestData.distinctShuffled(n, ...)}, by shifting into [n, 2n).
     */
    private static int[] absentKeys(int n, long seed) {
        int[] a = TestData.distinctShuffled(n, seed);
        for (int i = 0; i < a.length; i++) a[i] += n;
        return a;
    }

    // ====================================================================
    // Stats helpers and formatting
    // ====================================================================

    /**
     * Per-op (ns) min / median / max derived from per-batch total nanos.
     */
    record Stats(double min, double median, double max) {

    static Stats from(long[] batchTotals, int opsPerBatch) {
            long[] c = sortedCopy(batchTotals);
            double inv = 1.0 / opsPerBatch;
            return new Stats(c[0] * inv, c[c.length / 2] * inv, c[c.length - 1] * inv);
        }
    }

    /** Hand-rolled insertion sort (small arrays, no library). */
    private static long[] sortedCopy(long[] a) {
        long[] c = new long[a.length];
        for (int i = 0; i < a.length; i++) c[i] = a[i];
        for (int i = 1; i < c.length; i++) {
            long key = c[i];
            int j = i - 1;
            while (j >= 0 && c[j] > key) {
                c[j + 1] = c[j];
                j--;
            }
            c[j + 1] = key;
        }
        return c;
    }

    private static void statsRow(String name, int n, Stats s) {
        System.out.printf("%-10s %10d %10.1f %10.1f %10.1f%n", name, n, s.min, s.median, s.max);
    }

    private static void row2(String name, int n, double sorted, double random) {
        System.out.printf("%-14s %10d %14.1f %14.1f%n", name, n, sorted, random);
    }
}
