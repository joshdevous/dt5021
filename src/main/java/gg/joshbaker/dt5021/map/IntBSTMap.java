package gg.joshbaker.dt5021.map;

/**
 * Unbalanced binary search tree mapping {@code int} to {@code int}.
 *
 * <h2>Design choices and why</h2>
 * <ul>
 *   <li><b>Deliberately not self-balancing.</b> A balanced variant (AVL or
 *       red-black) is out of scope here, and leaving the tree unbalanced makes
 *       its weakness measurable: feeding sorted keys collapses it into a linked
 *       list, turning every operation O(n). Showing that degeneration is more
 *       informative than hiding it behind balancing.</li>
 *   <li><b>Every operation is iterative.</b> A recursive insert on a degenerate
 *       (sorted-input) tree recurses to depth n and overflows the stack well
 *       before a million elements, so recursion would break the very benchmark
 *       we want to run. The iterative form is stack-safe at any tree shape. The
 *       report presents the clearer recursive pseudocode for each algorithm;
 *       the code runs iteratively for that robustness.</li>
 * </ul>
 */
public final class IntBSTMap implements IntMap {

    /** A tree node: a key/value pair and its two children. */
    private static final class Node {
        int key;
        int value;
        Node left;
        Node right;

        Node(int key, int value) {
            this.key = key;
            this.value = value;
        }
    }

    private Node root;
    private int size;
    private int nodesAllocated;

    @Override
    public boolean insert(int key, int value) {
        if (root == null) {
            root = new Node(key, value);
            nodesAllocated++;
            size++;
            return true;
        }
        Node cur = root;
        while (true) {
            if (key == cur.key) {
                cur.value = value; // upsert: overwrite, no duplicate node
                return false;
            } else if (key < cur.key) {
                if (cur.left == null) {
                    cur.left = new Node(key, value);
                    nodesAllocated++;
                    size++;
                    return true;
                }
                cur = cur.left;
            } else {
                if (cur.right == null) {
                    cur.right = new Node(key, value);
                    nodesAllocated++;
                    size++;
                    return true;
                }
                cur = cur.right;
            }
        }
    }

    /**
     * Total Node objects allocated over this instance's lifetime – one per
     * inserted key. Counterpart to {@code IntHashMap.allocationCount()},
     * used by the allocation-contrast benchmark.
     */
    public int allocationCount() {
        return nodesAllocated;
    }

    @Override
    public int get(int key) {
        Node cur = root;
        while (cur != null) {
            if (key == cur.key) return cur.value;
            cur = (key < cur.key) ? cur.left : cur.right;
        }
        return NOT_FOUND;
    }

    /**
     * Removes a key, handling the three standard cases. The two-child case is
     * resolved by promoting the in-order successor (the smallest key in the
     * right subtree): it is the unique value that keeps every node larger than
     * everything on its left and smaller than everything on its right, so the
     * ordering invariant holds without reshuffling the tree.
     */
    @Override
    public boolean delete(int key) {
        Node parent = null;
        Node cur = root;
        while (cur != null && cur.key != key) {
            parent = cur;
            cur = (key < cur.key) ? cur.left : cur.right;
        }
        if (cur == null) return false; // not present

        if (cur.left != null && cur.right != null) {
            // Two children: copy the successor's data up, then delete the
            // successor instead. The successor has no left child, so it falls
            // into the at-most-one-child case below.
            Node succParent = cur;
            Node succ = cur.right;
            while (succ.left != null) {
                succParent = succ;
                succ = succ.left;
            }
            cur.key = succ.key;
            cur.value = succ.value;
            parent = succParent;
            cur = succ;
        }

        // At most one child: splice it in where cur sat.
        Node child = (cur.left != null) ? cur.left : cur.right;
        if (parent == null) {
            root = child;               // removed the root
        } else if (parent.left == cur) {
            parent.left = child;
        } else {
            parent.right = child;
        }
        size--;
        return true;
    }

    @Override
    public int size() {
        return size;
    }

    /**
     * In-order traversal, iterative with a hand-rolled array as the explicit
     * stack so it is stack-safe even on a degenerate tree. Visiting left, node,
     * right yields the keys in ascending order, which both verifies the
     * ordering invariant and provides the ordered side of the comparison.
     */
    @Override
    public int[] keys() {
        int[] out = new int[size];
        if (root == null) return out;

        // Tree height never exceeds the node count, so size is a safe bound.
        Node[] stack = new Node[size];
        int sp = 0;
        Node cur = root;
        int idx = 0;

        while (cur != null || sp > 0) {
            while (cur != null) {       // descend left, stacking as we go
                stack[sp++] = cur;
                cur = cur.left;
            }
            cur = stack[--sp];          // visit the deepest unvisited node
            out[idx++] = cur.key;
            cur = cur.right;            // then its right subtree
        }
        return out;
    }
}
