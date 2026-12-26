package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Style;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;

/** 편집 중인 GPX와 고른 자리, 되돌리기 기록. 화면들은 바뀔 때마다 알림을 받는다. */
final class Editor {
    private static final int LIMIT = 200;

    /**
     * line은 고른 선(없으면 -1), from~to는 고른 점의 범위(없으면 -1).
     * 여러 선이나 지점처럼 한 범위로 나타낼 수 없는 것을 고르면 picks에 담고 나머지는 모두 -1이다.
     */
    record State(Gpx gpx, int line, int from, int to, Picks picks) {
        State(Gpx gpx, int line, int from, int to) {
            this(gpx, line, from, to, Picks.NONE);
        }
    }

    private State state = new State(Gpx.EMPTY, -1, -1, -1);
    private Gpx saved = Gpx.EMPTY;
    /** 끌어 옮기는 동안의 원래 상태. */
    private State base;
    private int hover = -1;
    /** 복사한 부분. 다른 파일을 열어도 남아 있어 파일 사이에서 옮겨 붙일 수 있다. */
    private Gpx clip;
    private final Deque<State> undo = new ArrayDeque<>();
    private final Deque<State> redo = new ArrayDeque<>();
    private final List<Runnable> listeners = new ArrayList<>();

    void onChange(Runnable listener) {
        listeners.add(listener);
    }

    private void changed() {
        for (Runnable r : listeners) r.run();
    }

    Gpx gpx() { return state.gpx(); }
    int line() { return state.line(); }
    int from() { return state.from(); }
    int to() { return state.to(); }
    int hover() { return hover; }
    Line active() { return state.line() < 0 ? null : gpx().lines().get(state.line()); }
    boolean hasPoints() { return state.from() >= 0; }
    /** 고른 점과 지점 모두. 한 선의 범위를 골랐을 때도 같은 모양으로 돌려준다. */
    Picks picked() { return hasPoints() ? Picks.range(line(), from(), to()) : state.picks(); }
    boolean hasSelection() { return hasPoints() || !state.picks().isEmpty(); }
    /** 모양을 바꾸는 것처럼 선 전체에 하는 일의 대상. */
    Set<Integer> selectedLines() { return line() >= 0 ? Set.of(line()) : state.picks().points().keySet(); }
    /** 지점 하나만 골랐으면 그 번호, 아니면 -1. */
    int selectedWaypoint() {
        Picks p = state.picks();
        return p.points().isEmpty() && p.waypoints().size() == 1 ? p.waypoints().iterator().next() : -1;
    }
    boolean isDirty() { return state.gpx() != saved; }
    boolean canUndo() { return !undo.isEmpty() && base == null; }
    boolean canRedo() { return !redo.isEmpty() && base == null; }

    void open(Gpx gpx) {
        undo.clear();
        redo.clear();
        base = null;
        hover = -1;
        saved = gpx;
        state = new State(gpx, gpx.lines().isEmpty() ? -1 : 0, -1, -1);
        changed();
    }

    void markSaved() {
        saved = state.gpx();
        changed();
    }

    void select(int line, int from, int to) {
        if (base != null) return;
        hover = -1;
        state = new State(gpx(), line, Math.min(from, to), Math.max(from, to));
        changed();
    }

    /** 여러 가지를 함께 고른다. 한 선의 이어진 범위뿐이면 {@link #select}와 같다. */
    void pick(Picks picks) {
        if (base != null) return;
        if (picks.isEmpty()) {
            select(line(), -1, -1);
            return;
        }
        if (picks.waypoints().isEmpty() && picks.points().size() == 1) {
            int line = picks.points().keySet().iterator().next();
            BitSet bits = picks.points().get(line);
            if (bits.length() - Math.max(0, bits.nextSetBit(0)) == bits.cardinality()) {
                select(line, bits.nextSetBit(0), bits.length() - 1);
                return;
            }
        }
        hover = -1;
        state = new State(gpx(), -1, -1, -1, picks);
        changed();
    }

    void setHover(int index) {
        if (hover == index) return;
        hover = index;
        changed();
    }

    void apply(Gpx gpx, int line, int from, int to) {
        apply(new State(gpx, line, from, to));
    }

    /** 고른 것을 그대로 두고 내용만 바꾼다. 선과 지점, 점의 차례가 바뀌지 않는 편집에만 쓴다. */
    void applyKeeping(Gpx gpx) {
        apply(new State(gpx, line(), from(), to(), state.picks()));
    }

    void restyle(Set<Integer> lines, UnaryOperator<Style> change) {
        Gpx gpx = gpx();
        for (int i : lines) gpx = Edits.setLine(gpx, i, Edits.restyle(gpx.lines().get(i), change.apply(gpx.lines().get(i).style())));
        applyKeeping(gpx);
    }

    private void apply(State next) {
        if (base != null) return;
        undo.push(state);
        if (undo.size() > LIMIT) undo.removeLast();
        redo.clear();
        hover = -1;
        state = next;
        changed();
    }

    /** 끌고 있는 모습만 보여 준다. {@link #endDrag}를 불러야 한 번의 편집으로 남는다. */
    void drag(Gpx gpx) {
        if (base == null) base = state;
        state = new State(gpx, state.line(), state.from(), state.to(), state.picks());
        changed();
    }

    void endDrag() {
        if (base == null) return;
        State end = state;
        state = base;
        base = null;
        apply(end);
    }

    void undo() {
        if (canUndo()) step(undo, redo);
    }

    void redo() {
        if (canRedo()) step(redo, undo);
    }

    private void step(Deque<State> source, Deque<State> target) {
        target.push(state);
        state = source.pop();
        hover = -1;
        changed();
    }

    /** 고른 점과 지점을 지운다. 중간을 지우면 앞뒤를 다른 선으로 나누고, 점이 남지 않으면 선도 없앤다. */
    void deletePoints() {
        remove(picked(), false);
    }

    /** 고른 점의 앞과 뒤에 모두 점이 남을 수 있는지. */
    boolean isMiddle() {
        return hasPoints() ? from() > 0 && to() < active().size() - 1 : !state.picks().points().isEmpty();
    }

    /** 고른 점을 지우고 앞뒤를 그대로 이어 둔다. 튄 점을 없앨 때 쓴다. */
    void deleteAndConnect() {
        remove(picked(), true);
    }

    void remove(Picks picks, boolean connect) {
        if (picks.isEmpty()) return;
        Gpx next = Edits.remove(gpx(), picks, connect);
        apply(next, Math.min(line(), next.lines().size() - 1), -1, -1);
    }

    void cropToSelection() {
        if (hasPoints()) apply(Edits.setLine(gpx(), line(), Edits.keep(active(), i -> i >= from() && i <= to())), line(), -1, -1);
    }

    /** 복사해 둔 것. 없으면 null. */
    Gpx clip() { return clip; }

    /** 고른 것을 복사한다. 선만 고르고 점을 고르지 않았으면 선 전체를 복사한다. */
    void copy() {
        if (hasSelection()) clip = Edits.extract(gpx(), picked());
        else if (active() != null && active().size() > 0) clip = new Gpx(List.of(active()), List.of(), null);
        changed();
    }

    void cut() {
        if (!hasSelection()) return;
        copy();
        deletePoints();
    }

    void pasteAsNewLine() {
        if (clip == null) return;
        List<Line> lines = clip.lines().stream().map(l -> Edits.rename(l, (l.name() + " (일부)").strip())).toList();
        int first = gpx().lines().size();
        apply(Edits.append(gpx(), new Gpx(lines, clip.waypoints(), null)), lines.isEmpty() ? line() : first, -1, -1);
    }

    /** 고른 선의 after번 점 뒤에 붙이고(-1이면 맨 뒤) 붙인 범위를 고른다. 복사한 지점도 함께 넣는다. */
    void pasteInto(int after) {
        if (clip == null || clip.lines().isEmpty() || active() == null) return;
        List<Segment> segments = new ArrayList<>();
        for (Line l : Edits.inSequence(clip.lines())) segments.addAll(l.segments());
        Line all = new Line("", false, segments, null);
        int start = after < 0 ? active().size() : after + 1;
        Gpx next = Edits.setLine(gpx(), line(), Edits.paste(active(), after, all));
        apply(Edits.append(next, new Gpx(List.of(), clip.waypoints(), null)), line(), start, start + all.size() - 1);
    }

    /** 두 선의 끝을 이은 다음 이은 선을 고른다. */
    void connect(int a, boolean aStart, int b, boolean bStart) {
        if (a != b) apply(Edits.connect(gpx(), a, aStart, b, bStart), b < a ? a - 1 : a, -1, -1);
    }

    void deleteLine() {
        if (active() != null) apply(Edits.removeLine(gpx(), line()), Math.min(line(), gpx().lines().size() - 2), -1, -1);
    }
}
