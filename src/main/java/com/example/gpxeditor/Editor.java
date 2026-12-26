package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** 편집 중인 GPX와 고른 자리, 되돌리기 기록. 화면들은 바뀔 때마다 알림을 받는다. */
final class Editor {
    private static final int LIMIT = 200;

    /** line은 고른 선(없으면 -1), from~to는 고른 점의 범위(없으면 -1). */
    record State(Gpx gpx, int line, int from, int to) {}

    private State state = new State(Gpx.EMPTY, -1, -1, -1);
    private Gpx saved = Gpx.EMPTY;
    /** 끌어 옮기는 동안의 원래 상태. */
    private State base;
    private int hover = -1;
    /** 복사한 부분. 다른 파일을 열어도 남아 있어 파일 사이에서 옮겨 붙일 수 있다. */
    private Line clip;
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

    void setHover(int index) {
        if (hover == index) return;
        hover = index;
        changed();
    }

    void apply(Gpx gpx, int line, int from, int to) {
        if (base != null) return;
        undo.push(state);
        if (undo.size() > LIMIT) undo.removeLast();
        redo.clear();
        hover = -1;
        state = new State(gpx, line, from, to);
        changed();
    }

    /** 끌고 있는 모습만 보여 준다. {@link #endDrag}를 불러야 한 번의 편집으로 남는다. */
    void drag(Gpx gpx) {
        if (base == null) base = state;
        state = new State(gpx, state.line(), state.from(), state.to());
        changed();
    }

    void endDrag() {
        if (base == null) return;
        State end = state;
        state = base;
        base = null;
        apply(end.gpx(), end.line(), end.from(), end.to());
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

    /** 고른 점을 지운다. 중간을 지우면 앞뒤를 두 선으로 나누고, 점이 남지 않으면 선도 없앤다. */
    void deletePoints() {
        if (hasPoints() && isMiddle()) apply(Edits.split(gpx(), line(), from() - 1, to() + 1), line(), -1, -1);
        else deleteAndConnect();
    }

    /** 고른 점의 앞과 뒤에 모두 점이 남는지. */
    boolean isMiddle() {
        return from() > 0 && to() < active().size() - 1;
    }

    /** 고른 점을 지우고 앞뒤를 그대로 이어 둔다. 튄 점을 없앨 때 쓴다. */
    void deleteAndConnect() {
        if (hasPoints()) keepPoints(i -> i < from() || i > to());
    }

    void cropToSelection() {
        if (hasPoints()) keepPoints(i -> i >= from() && i <= to());
    }

    private void keepPoints(java.util.function.IntPredicate wanted) {
        Line line = Edits.keep(active(), wanted);
        if (line.size() == 0) deleteLine();
        else apply(Edits.setLine(gpx(), line(), line), line(), -1, -1);
    }

    Line clip() { return clip; }

    /** 고른 범위를 복사한다. 고른 점이 없으면 선 전체를 복사한다. */
    void copy() {
        if (active() == null || active().size() == 0) return;
        clip = hasPoints() ? Edits.keep(active(), i -> i >= from() && i <= to()) : active();
        changed();
    }

    void cut() {
        if (!hasPoints()) return;
        copy();
        deletePoints();
    }

    void pasteAsNewLine() {
        if (clip != null) apply(Edits.addLine(gpx(), Edits.rename(clip, (clip.name() + " (일부)").strip())), gpx().lines().size(), -1, -1);
    }

    /** 고른 선의 after번 점 뒤에 붙이고(-1이면 맨 뒤) 붙인 범위를 고른다. */
    void pasteInto(int after) {
        if (clip == null || active() == null) return;
        int start = after < 0 ? active().size() : after + 1;
        apply(Edits.setLine(gpx(), line(), Edits.paste(active(), after, clip)), line(), start, start + clip.size() - 1);
    }

    void deleteLine() {
        if (active() != null) apply(Edits.removeLine(gpx(), line()), Math.min(line(), gpx().lines().size() - 2), -1, -1);
    }
}
