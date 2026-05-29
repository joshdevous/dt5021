# DT5021 - Hash table vs Binary search tree

A from-scratch comparison of two `int -> int` map structures:

- **`IntHashMap`** - open-addressing hash table, linear probing, Fibonacci hashing, tombstone deletion.
- **`IntBSTMap`** - unbalanced binary search tree, all operations iterative.

Each implements three operations (insert, search, delete) plus a traversal helper exposed through `keys()`.

## Constraints

Pure Java, `java.lang` only. No `java.util`, no collection classes, no external libraries. Every structure, the test-data generator, the shuffle, and the median sort are hand-built from primitive arrays. (The only `import` lines in the source are internal cross-package references within `gg.joshbaker.dt5021`.)

## Project layout

Standard Gradle / Maven layout, single module, grouped by role:

```
build.gradle
settings.gradle
src/main/java/gg/joshbaker/dt5021/
    Main.java                        – entry point
    map/
        IntMap.java                  – shared interface, absent-key sentinel
        MapFactory.java              – one-method factory for tests/benches
        IntHashMap.java              – open-addressing hash table
        IntBSTMap.java               – unbalanced binary search tree
    util/
        TestData.java                – xorshift PRNG, Fisher-Yates, value mapping
        CorrectnessTests.java        – verification suite
        Benchmark.java               – timing harness
```

## Build and run

Requires a JDK 21 toolchain (Gradle will download one if needed).

First time only, generate the Gradle wrapper:

```
gradle wrapper
```

Then:

```
./gradlew run
```

Running `Main` produces, in order:

1. **JIT warm-up demonstration** - cold (first call) vs warm (median of 10 batches) timings, evidencing JIT compilation directly. Must run first, before anything else exercises the data structures.
2. **Demonstration** - every operation on each structure, plus a side-by-side showing the BST returns keys sorted while the hash table does not.
3. **Correctness tests** - the systematic suite run against `IntHashMap`, `IntBSTMap`, and `IntHashMap` with a deliberately degenerate hash function (the variant used by the adversarial benchmark, so its correctness is asserted too).
4. **Scaling** - insert / search-hit / search-miss / delete at n ∈ {1k, 10k, 100k, 1M}, reported as min / median / max over 15 timed batches. The min-vs-max spread surfaces GC-driven tail latency.
5. **Adversarial input** - BST on sorted input (degrades from input order) alongside a deliberately bad hash function (degrades from hash quality). Same O(n) worst case, different causes.
6. **Resize spike trace** - per-block insert timings across one fresh build, emitted as CSV between `--- BEGIN CSV ---` / `--- END CSV ---` markers. Spikes are resize events; the doubling pattern in `capacity_after` makes them identifiable.
7. **Load factor sweep** - insert ns/op across max-load settings 0.50 - 0.95, defending the chosen 0.7 against the empirical knee.
8. **Allocation contrast** - allocation counts per structure (HashMap: O(log n) backing-array sets; BST: exactly n Node objects). Structural source of the GC asymmetry.

### Interpreted-only baseline (optional)

For an even sharper JIT contrast than the in-process cold-vs-warm section, run the same program with the JIT disabled and compare to the normal output:

```
./gradlew run -PjvmArgs="-Xint"
```

`-Xint` forces interpreted execution end-to-end, so every ns/op should be roughly the "cold" column from section 1 (or worse).

## Tuning

Dataset sizes and repetition counts are constants near the top of the relevant `run*` methods in `util/Benchmark.java`. The adversarial cases are capped (BST sorted insertion and HashMap-bad insertion are both O(n²)); raise the size arrays to see the curves continue.

## Known limitations

- `get` signals an absent key with a reserved sentinel (`Integer.MIN_VALUE`), so that value cannot be stored. This keeps the read path allocation-free; a wrapper would lift the restriction at the cost of per-call allocation.
- The benchmark is a hand-rolled harness, not JMH, so results are indicative rather than publication-grade (single JVM, single machine, synthetic keys).
