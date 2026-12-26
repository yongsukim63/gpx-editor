package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Waypoint;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.function.IntPredicate;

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
        return new Line(name, line.route(), line.segments(), line.xml());
    }

    private static Line with(Line line, List<Segment> segments) {
        return new Line(line.name(), line.route(), segments, line.xml());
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
        List<Segment> result = new ArrayList<>(line.segments());
        if (result.isEmpty()) result.add(new Segment(List.of(point), null));
        else {
            Segment last = result.remove(result.size() - 1);
            List<Point> points = new ArrayList<>(last.points());
            points.add(point);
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

    /** after번 점 뒤에 clip을 넣는다(-1이면 맨 뒤). {@link #joinNext}처럼 트랙은 구간을 나눠 두고, 경로는 한 줄로 잇는다. */
    static Line paste(Line line, int after, Line clip) {
        int at = after < 0 ? line.size() : after + 1;
        if (line.route()) {
            List<Point> points = line.points();
            points.addAll(at, clip.points());
            return with(line, List.of(new Segment(points, null)));
        }
        List<Segment> result = new ArrayList<>(keep(line, i -> i < at).segments());
        result.addAll(clip.segments());
        result.addAll(keep(line, i -> i >= at).segments());
        return with(line, result);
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
        List<Segment> segments;
        if (a.route()) {
            List<Point> points = a.points();
            points.addAll(b.points());
            segments = List.of(new Segment(points, null));
        } else {
            segments = new ArrayList<>(a.segments());
            segments.addAll(b.segments());
        }
        return removeLine(setLine(gpx, lineIndex, with(a, segments)), lineIndex + 1);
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
