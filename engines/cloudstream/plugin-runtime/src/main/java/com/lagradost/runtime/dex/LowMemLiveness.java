package com.lagradost.runtime.dex;

import com.googlecode.dex2jar.ir.IrMethod;
import com.googlecode.dex2jar.ir.expr.Local;
import com.googlecode.dex2jar.ir.expr.Value;
import com.googlecode.dex2jar.ir.expr.Value.VT;
import com.googlecode.dex2jar.ir.stmt.AssignStmt;
import com.googlecode.dex2jar.ir.stmt.BaseSwitchStmt;
import com.googlecode.dex2jar.ir.stmt.JumpStmt;
import com.googlecode.dex2jar.ir.stmt.LabelStmt;
import com.googlecode.dex2jar.ir.stmt.Stmt;
import com.googlecode.dex2jar.ir.stmt.Stmt.ST;
import com.googlecode.dex2jar.ir.ts.Cfg;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * Memory-compact backward liveness over the statement-level CFG using {@link BitSet}s.
 * <p>
 * Standard dex2jar liveness allocates a frame object per {@code (statement, local)} pair, which
 * exhausts gigabytes of heap on large generated state machines (e.g. coroutine continuations).
 * This class computes dex2jar's exact {@code used} relation with one bit per pair instead:
 * <ol>
 *   <li>Call {@link #buildTree} to replay {@link Cfg#dfs} and record the first-discovery spanning
 *       tree on each reachable statement's {@link Stmt#frame}.</li>
 *   <li>Call {@link #index} to assign dense indices {@code 0..n-1}, collect uses/defs and static
 *       CFG edges, and propagate frame membership ({@link #present}) down the spanning tree.</li>
 *   <li>Optionally populate {@link #extraNormalOut} / {@link #extraExcOut} for phi operands
 *       selected along incoming edges, then run {@link #solve()} and read {@link #liveIn}.</li>
 * </ol>
 * Invariant matching dex2jar frames: a local is marked live-in at {@code s} only if it is
 * {@code present} in the initial DFS frame at {@code s} and is either read by {@code s}, live on
 * an outgoing exception edge (before {@code s} executes), or live on an outgoing normal edge
 * without being killed by an assignment at {@code s}.
 */
final class LowMemLiveness {

    /** Per-statement DFS spanning-tree node attached to {@link Stmt#frame}. */
    static final class Node {
        final Stmt stmt;
        /** Dense index into {@link LowMemLiveness#stmts}, or {@code -1} if unreachable. */
        int idx = -1;
        /** First-discovery parent in {@link Cfg#dfs} order (matches dex2jar's frame inheritance). */
        Node parent;
        /** {@code true} if first reached via an exception edge, so parent's definition is excluded. */
        boolean excEdge;
        int depth;
        int pre;
        int post;
        List<Node> children;
        private Frame afterFrame;

        Node(Stmt stmt) {
            this.stmt = stmt;
        }

        Frame afterFrame() {
            if (afterFrame == null) {
                afterFrame = new Frame(this, true);
            }
            return afterFrame;
        }
    }

    /** Temporary wrapper during {@link Cfg#dfs} distinguishing pre-exec exception vs post-exec normal merges. */
    static final class Frame {
        final Node node;
        /** {@code false} before statement execution (exception edges); flipped to {@code true} by {@code exec()}. */
        final boolean after;

        Frame(Node node, boolean after) {
            this.node = node;
            this.after = after;
        }
    }

    /** Recorded predecessor merge into a phi-bearing label, consumed during SSA destruction. */
    static final class Merge {
        final LabelStmt label;
        final Stmt from;
        final Node fromNode;
        final boolean after;

        Merge(LabelStmt label, Stmt from, Node fromNode, boolean after) {
            this.label = label;
            this.from = from;
            this.fromNode = fromNode;
            this.after = after;
        }
    }

    /**
     * Replays {@link Cfg#dfs} to match dex2jar's exact traversal order, attaching {@link Node} to
     * every reachable statement's {@link Stmt#frame} and setting {@link Stmt#visited}.
     *
     * @param merges optional sink receiving every incoming merge edge targeting a phi label
     * @return discovered nodes in parent-before-child creation order
     */
    static List<Node> buildTree(IrMethod method, final List<Merge> merges) {
        final List<Node> created = new ArrayList<>();
        Cfg.dfs(method.stmts, new Cfg.FrameVisitor<Frame>() {
            @Override
            public Frame merge(Frame srcFrame, Frame distFrame, Stmt src, Stmt dist) {
                if (distFrame == null) {
                    Node n = new Node(dist);
                    n.parent = srcFrame.node;
                    // Exception edges leave Cfg.dfs before exec() runs, so after == false.
                    n.excEdge = !srcFrame.after;
                    n.depth = srcFrame.node.depth + 1;
                    created.add(n);
                    distFrame = new Frame(n, false);
                }
                if (merges != null && dist.st == ST.LABEL) {
                    LabelStmt label = (LabelStmt) dist;
                    if (label.phis != null && !label.phis.isEmpty()) {
                        merges.add(new Merge(label, src, srcFrame.node, srcFrame.after));
                    }
                }
                return distFrame;
            }

            @Override
            public Frame initFirstFrame(Stmt first) {
                Node n = new Node(first);
                created.add(n);
                return new Frame(n, false);
            }

            @Override
            public Frame exec(Frame frame, Stmt stmt) {
                return frame.node.afterFrame();
            }
        });
        // Strip temporary Frame wrappers now that normal vs exception parent edges are recorded on Node.
        for (Stmt s = method.stmts.getFirst(); s != null; s = s.getNext()) {
            if (s.frame instanceof Frame) {
                Node node = ((Frame) s.frame).node;
                node.afterFrame = null;
                s.frame = node;
            }
        }
        return created;
    }

    final Stmt[] stmts;
    final int localCount;
    final int[] def;
    final int[][] uses;
    final BitSet[] liveIn;
    /** locals that have an entry in dex2jar's frame at each statement */
    final BitSet[] present;
    /** phi locals defined at each (label) statement, or null */
    final BitSet[] phiMask;
    /** extra locals live at the end of a normal edge from a statement (phi operands) */
    final BitSet[] extraNormalOut;
    /** extra locals live before an exceptional edge from a statement (phi operands) */
    final BitSet[] extraExcOut;
    final int[][] normalSuccs;
    final int[][] excSuccs;
    final int[][] preds;

    private LowMemLiveness(Stmt[] stmts, int localCount) {
        this.stmts = stmts;
        this.localCount = localCount;
        int n = stmts.length;
        def = new int[n];
        uses = new int[n][];
        liveIn = new BitSet[n];
        present = new BitSet[n];
        phiMask = new BitSet[n];
        extraNormalOut = new BitSet[n];
        extraExcOut = new BitSet[n];
        normalSuccs = new int[n][];
        excSuccs = new int[n][];
        preds = new int[n][];
    }

    static Node node(Stmt s) {
        return s == null ? null : (Node) s.frame;
    }

    /**
     * Indexes reachable statements in list order and computes def/use sets, static CFG edges,
     * and {@link #present} frame masks.
     *
     * @param created nodes returned by {@link #buildTree} in creation order
     */
    static LowMemLiveness index(IrMethod method, int localCount, List<Node> created) {
        List<Stmt> list = new ArrayList<>();
        for (Stmt s = method.stmts.getFirst(); s != null; s = s.getNext()) {
            Node n = node(s);
            if (n != null) {
                n.idx = list.size();
                list.add(s);
            }
        }
        int nCount = list.size();
        LowMemLiveness l = new LowMemLiveness(list.toArray(new Stmt[0]), localCount);
        IntList tmp = new IntList();
        int[] stamp = new int[Math.max(1, Math.max(localCount, nCount))];
        int stampId = 1;
        for (int i = 0; i < l.stmts.length; i++) {
            Stmt s = l.stmts[i];
            tmp.clear();
            final int useStamp = ++stampId;
            final IntList u = tmp;
            l.def[i] = -1;
            // Collect deduplicated RHS read uses only; the single LHS local definition goes into def[i].
            Cfg.travel(s, new Cfg.TravelCallBack() {
                @Override
                public Value onAssign(Local v, AssignStmt as) {
                    return v;
                }

                @Override
                public Value onUse(Local v) {
                    int idx = v.lsIndex;
                    if (idx >= 0 && idx < localCount && stamp[idx] != useStamp) {
                        stamp[idx] = useStamp;
                        u.add(idx);
                    }
                    return v;
                }
            }, false);
            if ((s.st == ST.ASSIGN || s.st == ST.IDENTITY) && s.getOp1().vt == VT.LOCAL) {
                int defIdx = ((Local) s.getOp1()).lsIndex;
                if (defIdx >= 0 && defIdx < localCount) {
                    l.def[i] = defIdx;
                }
            }
            l.uses[i] = tmp.toArray();
            if (s.st == ST.LABEL) {
                LabelStmt label = (LabelStmt) s;
                if (label.phis != null && !label.phis.isEmpty()) {
                    BitSet m = new BitSet(0);
                    for (AssignStmt phi : label.phis) {
                        int phiIdx = ((Local) phi.getOp1()).lsIndex;
                        if (phiIdx >= 0 && phiIdx < localCount) {
                            m.set(phiIdx);
                        }
                    }
                    l.phiMask[i] = m;
                }
            }
        }
        List<Stmt> succList = new ArrayList<>(8);
        IntList succIndices = new IntList();
        int[] predCounts = new int[nCount];
        for (int i = 0; i < l.stmts.length; i++) {
            Stmt s = l.stmts[i];
            normalSuccessors(s, succList);
            succIndices.clear();
            int normStamp = ++stampId;
            for (Stmt t : succList) {
                Node tn = node(t);
                if (tn != null && tn.idx >= 0 && stamp[tn.idx] != normStamp) {
                    stamp[tn.idx] = normStamp;
                    succIndices.add(tn.idx);
                }
            }
            l.normalSuccs[i] = succIndices.toArray();

            succIndices.clear();
            int excStamp = ++stampId;
            if (s.exceptionHandlers != null) {
                for (LabelStmt h : s.exceptionHandlers) {
                    Node hn = node(h);
                    if (hn != null && hn.idx >= 0 && stamp[hn.idx] != excStamp) {
                        stamp[hn.idx] = excStamp;
                        succIndices.add(hn.idx);
                    }
                }
            }
            l.excSuccs[i] = succIndices.toArray();

            int predStamp = ++stampId;
            for (int targetIdx : l.normalSuccs[i]) {
                if (stamp[targetIdx] != predStamp) {
                    stamp[targetIdx] = predStamp;
                    predCounts[targetIdx]++;
                }
            }
            for (int handlerIdx : l.excSuccs[i]) {
                if (stamp[handlerIdx] != predStamp) {
                    stamp[handlerIdx] = predStamp;
                    predCounts[handlerIdx]++;
                }
            }
        }
        for (int j = 0; j < nCount; j++) {
            l.preds[j] = predCounts[j] == 0 ? IntList.EMPTY_INT_ARRAY : new int[predCounts[j]];
            predCounts[j] = 0;
        }
        for (int i = 0; i < nCount; i++) {
            int predStamp = ++stampId;
            for (int targetIdx : l.normalSuccs[i]) {
                if (stamp[targetIdx] != predStamp) {
                    stamp[targetIdx] = predStamp;
                    l.preds[targetIdx][predCounts[targetIdx]++] = i;
                }
            }
            for (int handlerIdx : l.excSuccs[i]) {
                if (stamp[handlerIdx] != predStamp) {
                    stamp[handlerIdx] = predStamp;
                    l.preds[handlerIdx][predCounts[handlerIdx]++] = i;
                }
            }
        }
        // Replicate dex2jar's forward frame presence along the Cfg.dfs spanning tree:
        // a normal child sees parent's def; an exception child branches before parent assigns;
        // phi labels introduce their phi LHS targets at label entry.
        for (Node n : created) {
            if (n.idx < 0) continue;
            BitSet p;
            Node parent = n.parent;
            if (parent == null || parent.idx < 0) {
                p = new BitSet(0);
            } else {
                BitSet pp = l.present[parent.idx];
                int d = l.def[parent.idx];
                boolean addsDef = !n.excEdge && d >= 0 && !pp.get(d);
                if (!addsDef && l.phiMask[n.idx] == null) {
                    // Safe to share without cloning because present[] entries are immutable after construction.
                    p = pp;
                } else {
                    p = (BitSet) pp.clone();
                    if (addsDef) p.set(d);
                }
            }
            if (l.phiMask[n.idx] != null) {
                p.or(l.phiMask[n.idx]);
            }
            l.present[n.idx] = p;
        }
        return l;
    }

    void addNormalOut(int stmtIdx, int local) {
        if (local < 0 || local >= localCount) return;
        BitSet b = extraNormalOut[stmtIdx];
        if (b == null) {
            b = extraNormalOut[stmtIdx] = new BitSet(0);
        }
        b.set(local);
    }

    void addExcOut(int stmtIdx, int local) {
        if (local < 0 || local >= localCount) return;
        BitSet b = extraExcOut[stmtIdx];
        if (b == null) {
            b = extraExcOut[stmtIdx] = new BitSet(0);
        }
        b.set(local);
    }

    /** Normal successors, same order and rules as Cfg.dfs */
    static void normalSuccessors(Stmt s, List<Stmt> out) {
        out.clear();
        if (s.st.canSwitch()) {
            BaseSwitchStmt bs = (BaseSwitchStmt) s;
            for (LabelStmt t : bs.targets) {
                out.add(t);
            }
            out.add(bs.defaultTarget);
        }
        if (s.st.canBranch()) {
            out.add(((JumpStmt) s).getTarget());
        }
        if (s.st.canContinue()) {
            Stmt next = s.getNext();
            if (next != null) {
                out.add(next);
            }
        }
    }

    private void mergeTargetLiveIn(BitSet cur, BitSet scratch, int[] targets) {
        for (int targetIdx : targets) {
            BitSet mask = phiMask[targetIdx];
            if (mask == null) {
                cur.or(liveIn[targetIdx]);
            } else {
                // Exclude phi outputs defined on target label entry; selected incoming operands come from extraNormalOut/extraExcOut.
                scratch.clear();
                scratch.or(liveIn[targetIdx]);
                scratch.andNot(mask);
                cur.or(scratch);
            }
        }
    }

    /** Iterates backward over dirty reachable statements using a worklist until {@link #liveIn} stabilizes. */
    void solve() {
        int n = stmts.length;
        if (n == 0) {
            return;
        }
        BitSet cur = new BitSet(0);
        BitSet scratch = new BitSet(0);
        BitSet worklist = new BitSet(n);
        for (int i = 0; i < n; i++) {
            liveIn[i] = new BitSet(0);
        }
        worklist.set(0, n);
        while (!worklist.isEmpty()) {
            int cursor = n - 1;
            while (cursor >= 0) {
                int i = worklist.previousSetBit(cursor);
                if (i < 0) {
                    break;
                }
                worklist.clear(i);
                cursor = i - 1;

                cur.clear();
                mergeTargetLiveIn(cur, scratch, normalSuccs[i]);
                if (extraNormalOut[i] != null) {
                    cur.or(extraNormalOut[i]);
                }
                // Clear def[i] only across normal completion: exception handlers observe state before def[i] is written.
                if (def[i] >= 0) {
                    cur.clear(def[i]);
                }
                mergeTargetLiveIn(cur, scratch, excSuccs[i]);
                if (extraExcOut[i] != null) {
                    cur.or(extraExcOut[i]);
                }
                for (int u : uses[i]) {
                    cur.set(u);
                }
                // Mask to locals that have a frame entry in dex2jar at this statement.
                cur.and(present[i]);
                if (!cur.equals(liveIn[i])) {
                    liveIn[i].clear();
                    liveIn[i].or(cur);
                    for (int p : preds[i]) {
                        worklist.set(p);
                    }
                }
            }
        }
    }

    BitSet liveIn(Stmt s) {
        Node n = node(s);
        return n == null || n.idx < 0 ? null : liveIn[n.idx];
    }

    static final class IntList {
        private static final int[] EMPTY_INT_ARRAY = new int[0];
        int[] data = new int[8];
        int size;

        void add(int v) {
            if (size == data.length) {
                data = java.util.Arrays.copyOf(data, size * 2);
            }
            data[size++] = v;
        }

        void clear() {
            size = 0;
        }

        int[] toArray() {
            return size == 0 ? EMPTY_INT_ARRAY : java.util.Arrays.copyOf(data, size);
        }
    }
}
