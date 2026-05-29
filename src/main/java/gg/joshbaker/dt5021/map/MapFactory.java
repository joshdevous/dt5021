package gg.joshbaker.dt5021.map;

/**
 * Minimal factory so a test or benchmark routine can build fresh maps of a
 * chosen type on demand. A one-method interface rather than anything from
 * java.util.function, to stay strictly within core language features.
 */
public interface MapFactory {
    IntMap create();
}
