package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Style;
import com.example.gpxeditor.Gpx.Waypoint;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.function.IntPredicate;
import java.util.function.UnaryOperator;

/** 편집 동작. 받은 값은 그대로 두고 바뀐 새 값을 돌려준다. */
final class Edits {
    private Edits() {}

    static Gpx setLine(Gpx gpx, int index, Line line) {
        List<Line> lines = new ArrayList<>(gpx.lines());
        lines.set(index, line);
        return new Gpx(lines, gpx.waypoints(), gpx.xml());
    }

    static Gpx addLine(Gpx gpx, Line line) {
        List<Line> lines = new ArrayList<>(gpx.lines());
        lines.add(line);
        return new Gpx(lines, gpx.waypoints(), gpx.xml());
    }

    static Gpx removeLine(Gpx gpx, int index) {
        List<Line> lines = new ArrayList<>(gpx.lines());
        lines.remove(index);
        return new Gpx(lines, gpx.waypoints(), gpx.xml());
    }

    static Gpx setWaypoints(Gpx gpx, List<Waypoint> waypoints) {
        return new Gpx(gpx.lines(), waypoints, gpx.xml());
    }

    static Gpx append(Gpx gpx, Gpx other) {
        List<Line> lines = new ArrayList<>(gpx.lines());
        lines.addAll(other.lines());
        List<Waypoint> waypoints = new ArrayList<>(gpx.waypoints());
        waypoints.addAll(other.waypoints());
        return new Gpx(lines, waypoints, gpx.xml() == null ? other.xml() : gpx.xml());
    }

    static Line rename(Line line, String name) {
        return new Line(name, line.route(), line.segments(), line.style(), line.xml());
    }

    static Line restyle(Line line, Style style) {
        return new Line(line.name(), line.route(), line.segments(), style, line.xml());
    }

    private static Line with(Line line, List<Segment> segments) {
        return new Line(line.name(), line.route(), segments, line.style(), line.xml());
    }

    static Line move(Line line, int index, double lat, double lon) {
        List<Segment> result = new ArrayList<>();
        int start = 0;
        for (Segment s : line.segments()) {
            int i = index - start;
            if (i >= 0 && i < s.points().size()) {
                List<Point> points = new ArrayList<>(s.points());
                points.set(i, points.get(i).at(lat, lon));
                s = new Segment(points, s.xml());
            }
            result.add(s);
            start += line.segments().get(result.size() - 1).points().size();
        }
        return with(line, result);
    }

    /** index번 점과 그다음 점 사이(ratio 0~1)에 점을 넣는다. 고도와 시각은 양옆에서 짐작한다. */
    static Line insert(Line line, int index, double ratio, double lat, double lon) {
        List<Segment> result = new ArrayList<>();
        int start = 0;
        for (Segment s : line.segments()) {
            int i = index - start;
            start += s.points().size();
            if (i >= 0 && i + 1 < s.points().size()) {
                Point a = s.points().get(i), b = s.points().get(i + 1);
                Double ele = a.ele() == null || b.ele() == null ? null
                        : (Double) (Math.round((a.ele() + (b.ele() - a.ele()) * ratio) * 10) / 10.0);
                Instant time = a.time() == null || b.time() == null ? null
                        : a.time().plusMillis(Math.round(Duration.between(a.time(), b.time()).toMillis() * ratio));
                List<Point> points = new ArrayList<>(s.points());
                points.add(i + 1, new Point(lat, lon, ele, time, null));
                s = new Segment(points, s.xml());
            }
            result.add(s);
        }
        return with(line, result);
    }

    static Line addLast(Line line, Point point) {
        return addLast(line, List.of(point));
    }

    static Line addLast(Line line, List<Point> added) {
        List<Segment> result = new ArrayList<>(line.segments());
        if (result.isEmpty()) result.add(new Segment(added, null));
        else {
            Segment last = result.remove(result.size() - 1);
            List<Point> points = new ArrayList<>(last.points());
            points.addAll(added);
            result.add(new Segment(points, last.xml()));
        }
        return with(line, result);
    }

    /** 남길 점만 남긴다. 빈 구간은 없앤다. */
    static Line keep(Line line, IntPredicate wanted) {
        List<Segment> result = new ArrayList<>();
        int i = 0;
        for (Segment s : line.segments()) {
            List<Point> points = new ArrayList<>();
            for (Point p : s.points()) if (wanted.test(i++)) points.add(p);
            if (!points.isEmpty()) result.add(new Segment(points, s.xml()));
        }
        return with(line, result);
    }

    /** wanted인 점이 이어진 토막마다 선을 하나씩 만든다. */
    static List<Line> runs(Line line, IntPredicate wanted) {
        List<Line> result = new ArrayList<>();
        int size = line.size();
        for (int i = 0; i < size; i++) {
            if (!wanted.test(i)) continue;
            int first = i;
            while (i + 1 < size && wanted.test(i + 1)) i++;
            int last = i;
            result.add(keep(line, k -> k >= first && k <= last));
        }
        return result;
    }

    /**
     * 고른 점과 지점을 지운다. 중간을 지운 선은 남은 토막마다 다른 선으로 나누고, connect이면 나누지 않고 이어 둔다.
     * 점이 남지 않은 선은 없앤다.
     */
    static Gpx remove(Gpx gpx, Picks picks, boolean connect) {
        List<Line> lines = new ArrayList<>();
        for (int i = 0; i < gpx.lines().size(); i++) {
            Line line = gpx.lines().get(i);
            BitSet gone = picks.points().get(i);
            if (gone == null) {
                lines.add(line);
                continue;
            }
            if (connect) {
                Line rest = keep(line, k -> !gone.get(k));
                if (rest.size() > 0) lines.add(rest);
                continue;
            }
            int n = 0;
            for (Line part : runs(line, k -> !gone.get(k))) lines.add(++n == 1 ? part : rename(part, line.name() + " (" + n + ")"));
        }
        List<Waypoint> waypoints = new ArrayList<>();
        for (int i = 0; i < gpx.waypoints().size(); i++) if (!picks.waypoints().contains(i)) waypoints.add(gpx.waypoints().get(i));
        return new Gpx(lines, waypoints, gpx.xml());
    }

    /** 고른 부분만 꺼낸다. 떨어진 토막이 서로 이어지지 않도록 트랙은 구간으로, 구간이 없는 경로는 다른 선으로 나눈다. */
    static Gpx extract(Gpx gpx, Picks picks) {
        List<Line> lines = new ArrayList<>();
        picks.points().forEach((i, wanted) -> {
            Line line = gpx.lines().get(i);
            List<Line> parts = runs(line, wanted::get);
            if (line.route()) lines.addAll(parts);
            else if (!parts.isEmpty()) lines.add(with(line, parts.stream().flatMap(p -> p.segments().stream()).toList()));
        });
        return new Gpx(lines, picks.waypoints().stream().map(gpx.waypoints()::get).toList(), null);
    }

    /** 고른 점들과, 그 뒤에 고른 지점들. */
    static List<Point> points(Gpx gpx, Picks picks) {
        List<Point> result = new ArrayList<>();
        transform(gpx, picks, p -> {
            result.add(p);
            return p;
        });
        return result;
    }

    /** 고른 점과 지점에 {@link #points} 차례대로 고도를 넣는다. onlyMissing이면 이미 있는 고도는 그대로 둔다. */
    static Gpx elevate(Gpx gpx, Picks picks, List<Double> elevations, boolean onlyMissing) {
        Iterator<Double> next = elevations.iterator();
        return transform(gpx, picks, p -> onlyMissing && p.ele() != null ? p : p.withEle(next.next()));
    }

    /** 고른 점과 지점을 모두 바꾼다. */
    static Gpx transform(Gpx gpx, Picks picks, UnaryOperator<Point> move) {
        List<Line> lines = new ArrayList<>(gpx.lines());
        picks.points().forEach((index, wanted) -> {
            List<Segment> segments = new ArrayList<>();
            int i = 0;
            for (Segment s : lines.get(index).segments()) {
                List<Point> points = new ArrayList<>();
                for (Point p : s.points()) points.add(wanted.get(i++) ? move.apply(p) : p);
                segments.add(new Segment(points, s.xml()));
            }
            lines.set(index, with(lines.get(index), segments));
        });
        List<Waypoint> waypoints = new ArrayList<>(gpx.waypoints());
        for (int i : picks.waypoints()) waypoints.set(i, waypoints.get(i).at(move.apply(waypoints.get(i).point())));
        return new Gpx(lines, waypoints, gpx.xml());
    }

    /**
     * a번 선의 한쪽 끝과 b번 선의 한쪽 끝을 선으로 잇는다. a의 이름과 방향을 따르고, 방향이 맞지 않으면 b를 뒤집는다.
     * {@link #joinNext}와 달리 사이가 비지 않고 한 구간이 된다. 시각은 {@link #inSequence}로 맞춘다.
     */
    static Gpx connect(Gpx gpx, int a, boolean aStart, int b, boolean bStart) {
        Line base = gpx.lines().get(a), other = gpx.lines().get(b);
        if (aStart == bStart) other = reverse(other);
        List<Line> parts = inSequence(aStart ? List.of(other, base) : List.of(base, other));
        List<Segment> left = new ArrayList<>(keep(parts.get(0), i -> true).segments());
        List<Segment> right = new ArrayList<>(keep(parts.get(1), i -> true).segments());
        Segment end = left.remove(left.size() - 1), start = right.remove(0);
        List<Point> points = new ArrayList<>(end.points());
        Point last = points.get(points.size() - 1), first = start.points().get(0);
        // 둘로 나눌 때 양쪽에 들어간 같은 점은 하나만 남긴다.
        boolean same = last.lat() == first.lat() && last.lon() == first.lon();
        points.addAll(start.points().subList(same ? 1 : 0, start.points().size()));
        left.add(new Segment(points, aStart ? start.xml() : end.xml()));
        left.addAll(right);
        Line joined = with(base, left);
        if (base.route()) joined = with(base, List.of(new Segment(joined.points(), null)));
        return removeLine(setLine(gpx, a, joined), b);
    }

    /**
     * 차례로 이어 붙일 선들의 시각을 맞춘다. 거꾸로 흐르는 선은 앞으로 흐르게 뒤집고, 뒤에 오는 선은 앞 선의 끝 시각에서
     * 시작하도록 통째로 옮긴다. 점 사이의 간격은 그대로다. 시각이 없는 선은 건너뛴다.
     */
    static List<Line> inSequence(List<Line> lines) {
        List<Line> result = new ArrayList<>();
        Instant end = null;
        for (Line line : lines) {
            Instant[] t = ends(line);
            if (t != null && t[1].isBefore(t[0])) {
                Instant first = t[0], last = t[1];
                line = mapTimes(line, time -> last.plus(Duration.between(time, first)));
                t = ends(line);
            }
            if (t != null && end != null && !t[0].equals(end)) {
                Duration shift = Duration.between(t[0], end);
                line = mapTimes(line, time -> time.plus(shift));
                t = ends(line);
            }
            if (t != null) end = t[1];
            result.add(line);
        }
        return result;
    }

    /** {첫 시각, 마지막 시각}. 시각이 없으면 null. */
    private static Instant[] ends(Line line) {
        List<Instant> all = line.points().stream().map(Point::time).filter(Objects::nonNull).toList();
        return all.isEmpty() ? null : new Instant[] {all.get(0), all.get(all.size() - 1)};
    }

    private static Line mapTimes(Line line, UnaryOperator<Instant> change) {
        List<Segment> result = new ArrayList<>();
        for (Segment s : line.segments()) {
            result.add(new Segment(s.points().stream().map(p -> p.time() == null ? p : p.withTime(change.apply(p.time()))).toList(), s.xml()));
        }
        return with(line, result);
    }

    /**
     * after번 점 뒤에 clip을 넣는다(-1이면 맨 뒤). {@link #joinNext}처럼 트랙은 구간을 나눠 두고, 경로는 한 줄로 잇는다.
     * 중간에 넣으면 그 뒤의 시각도 clip이 끝난 때부터 이어진다.
     */
    static Line paste(Line line, int after, Line clip) {
        int at = after < 0 ? line.size() : after + 1;
        return joined(line, inSequence(List.of(keep(line, i -> i < at), clip, keep(line, i -> i >= at))));
    }

    /** 이름과 종류는 base를 따라 parts를 차례로 담는다. 트랙은 구간을 나눠 두고, 구간이 없는 경로는 한 줄로 잇는다. */
    private static Line joined(Line base, List<Line> parts) {
        List<Segment> segments = new ArrayList<>();
        for (Line p : parts) segments.addAll(p.segments());
        if (base.route()) segments = List.of(new Segment(with(base, segments).points(), null));
        return with(base, segments);
    }

    /** index번 점에서 두 개로 나눈다. 그 점은 양쪽에 모두 들어가 선이 끊겨 보이지 않는다. */
    static Gpx split(Gpx gpx, int lineIndex, int index) {
        return split(gpx, lineIndex, index, index);
    }

    /** 앞 선은 last번 점까지, 뒤 선은 first번 점부터로 나눈다. 그 사이의 점은 없어진다. */
    static Gpx split(Gpx gpx, int lineIndex, int last, int first) {
        Line line = gpx.lines().get(lineIndex);
        List<Line> lines = new ArrayList<>(gpx.lines());
        lines.set(lineIndex, keep(line, i -> i <= last));
        lines.add(lineIndex + 1, rename(keep(line, i -> i >= first), line.name() + " (2)"));
        return new Gpx(lines, gpx.waypoints(), gpx.xml());
    }

    /** 다음 선을 뒤에 잇는다. 트랙은 구간을 나눠 두어 사이의 빈 거리를 더하지 않고, 구간이 없는 경로는 한 줄로 잇는다. */
    static Gpx joinNext(Gpx gpx, int lineIndex) {
        Line a = gpx.lines().get(lineIndex), b = gpx.lines().get(lineIndex + 1);
        return removeLine(setLine(gpx, lineIndex, joined(a, inSequence(List.of(a, b)))), lineIndex + 1);
    }

    /** 방향을 뒤집는다. 시각은 거꾸로 흐르지 않게, 같은 시작과 끝 사이에서 간격만 뒤집는다. */
    static Line reverse(Line line) {
        Instant first = null, last = null;
        for (Point p : line.points()) {
            if (p.time() == null) continue;
            if (first == null) first = p.time();
            last = p.time();
        }
        List<Segment> result = new ArrayList<>();
        for (Segment s : line.segments()) {
            List<Point> points = new ArrayList<>();
            for (Point p : s.points()) {
                points.add(p.time() == null ? p : p.withTime(first.plus(Duration.between(p.time(), last))));
            }
            Collections.reverse(points);
            result.add(new Segment(points, s.xml()));
        }
        Collections.reverse(result);
        return with(line, result);
    }

    /** 선 모양이 tolerance(m)보다 벗어나지 않는 만큼 점을 줄인다(Douglas-Peucker). */
    static Line simplify(Line line, double tolerance) {
        BitSet kept = new BitSet();
        int start = 0;
        for (Segment s : line.segments()) {
            List<Point> p = s.points();
            List<int[]> todo = new ArrayList<>();
            if (!p.isEmpty()) {
                kept.set(start);
                kept.set(start + p.size() - 1);
                todo.add(new int[] {0, p.size() - 1});
            }
            while (!todo.isEmpty()) {
                int[] range = todo.remove(todo.size() - 1);
                int far = -1;
                double max = tolerance;
                for (int i = range[0] + 1; i < range[1]; i++) {
                    double d = offset(p.get(i), p.get(range[0]), p.get(range[1]));
                    if (d > max) {
                        max = d;
                        far = i;
                    }
                }
                if (far < 0) continue;
                kept.set(start + far);
                todo.add(new int[] {range[0], far});
                todo.add(new int[] {far, range[1]});
            }
            start += p.size();
        }
        return keep(line, kept::get);
    }

    /** 점 p에서 선분 ab까지의 거리(m). */
    private static double offset(Point p, Point a, Point b) {
        double ky = 111195, kx = ky * Math.cos(Math.toRadians(p.lat()));
        double bx = (b.lon() - a.lon()) * kx, by = (b.lat() - a.lat()) * ky;
        double px = (p.lon() - a.lon()) * kx, py = (p.lat() - a.lat()) * ky;
        double length = bx * bx + by * by;
        double t = length == 0 ? 0 : Math.max(0, Math.min(1, (px * bx + py * by) / length));
        return Math.hypot(px - t * bx, py - t * by);
    }
}
