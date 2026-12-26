package com.example.gpxeditor;

import java.util.BitSet;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** 고른 것들. points는 선 번호마다 고른 점의 번호이고, waypoints는 고른 지점의 번호다. 만든 뒤에는 바꾸지 않는다. */
record Picks(Map<Integer, BitSet> points, Set<Integer> waypoints) {
    /** 복사해 붙일 때 선의 차례가 바뀌지 않도록 번호 순서로 담는다. */
    Picks {
        points = Collections.unmodifiableMap(new TreeMap<>(points));
        waypoints = Collections.unmodifiableSet(new TreeSet<>(waypoints));
    }

    static final Picks NONE = new Picks(Map.of(), Set.of());

    static Picks range(int line, int from, int to) {
        BitSet bits = new BitSet();
        bits.set(from, to + 1);
        return new Picks(Map.of(line, bits), Set.of());
    }

    static Picks waypoint(int index) {
        return new Picks(Map.of(), Set.of(index));
    }

    boolean isEmpty() {
        return points.isEmpty() && waypoints.isEmpty();
    }

    boolean has(int line, int point) {
        BitSet bits = points.get(line);
        return bits != null && bits.get(point);
    }

    int pointCount() {
        return points.values().stream().mapToInt(BitSet::cardinality).sum();
    }

    Picks plus(Picks other) {
        Map<Integer, BitSet> all = new TreeMap<>();
        for (Picks p : new Picks[] {this, other}) p.points.forEach((line, bits) -> all.computeIfAbsent(line, k -> new BitSet()).or(bits));
        Set<Integer> marks = new TreeSet<>(waypoints);
        marks.addAll(other.waypoints);
        return new Picks(all, marks);
    }

    Picks minus(Picks other) {
        Map<Integer, BitSet> rest = new TreeMap<>();
        points.forEach((line, bits) -> {
            BitSet left = (BitSet) bits.clone();
            if (other.points.containsKey(line)) left.andNot(other.points.get(line));
            if (!left.isEmpty()) rest.put(line, left);
        });
        Set<Integer> marks = new TreeSet<>(waypoints);
        marks.removeAll(other.waypoints);
        return new Picks(rest, marks);
    }
}
