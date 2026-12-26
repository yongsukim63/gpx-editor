package com.example.gpxeditor;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.w3c.dom.Element;

/**
 * GPX 한 개의 내용. 바뀌지 않는 값이라 편집할 때마다 새로 만들고, 되돌리기는 예전 값을 다시 쓰면 된다.
 * xml은 읽어 온 원래 요소이며(직접 만든 것은 null), 심박수처럼 화면에 없는 정보를 저장할 때 살리려고 들고 있다.
 */
record Gpx(List<Line> lines, List<Waypoint> waypoints, Element xml) {
    static final Gpx EMPTY = new Gpx(List.of(), List.of(), null);

    Gpx {
        lines = List.copyOf(lines);
        waypoints = List.copyOf(waypoints);
    }

    record Point(double lat, double lon, Double ele, Instant time, Element xml) {
        Point at(double newLat, double newLon) {
            return new Point(newLat, newLon, ele, time, xml);
        }

        Point withTime(Instant newTime) {
            return new Point(lat, lon, ele, newTime, xml);
        }

        Point withEle(Double newEle) {
            return new Point(lat, lon, newEle, time, xml);
        }

        double metersTo(Point p) {
            double dLat = Math.toRadians(p.lat - lat), dLon = Math.toRadians(p.lon - lon);
            double a = Math.pow(Math.sin(dLat / 2), 2)
                    + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(p.lat)) * Math.pow(Math.sin(dLon / 2), 2);
            return 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(a)));
        }
    }

    /** desc는 설명, sym은 아이콘 이름(GPX의 sym). 없으면 빈 글. */
    record Waypoint(String name, String desc, String sym, Point point) {
        Waypoint(String name, Point point) {
            this(name, "", "", point);
        }

        Waypoint at(Point newPoint) {
            return new Waypoint(name, desc, sym, newPoint);
        }
    }

    enum Dash {
        SOLID("실선"), DASH("파선"), DOT("점선"), DASH_DOT("일점쇄선"), DOUBLE("겹선"), RAIL("철도");

        final String label;

        Dash(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** 선 모양. color가 null이면 목록 차례에 따라 정한 색을, width가 0이면 기본 굵기를 쓴다. */
    record Style(Integer color, int width, Dash dash, boolean hidden) {
        static final Style AUTO = new Style(null, 0, Dash.SOLID, false);

        Style withHidden(boolean value) {
            return new Style(color, width, dash, value);
        }
    }

    record Segment(List<Point> points, Element xml) {
        Segment {
            points = List.copyOf(points);
        }
    }

    /** 트랙(trk)이나 경로(rte) 하나. 점 번호는 구간을 이어 센 번호다. */
    record Line(String name, boolean route, List<Segment> segments, Style style, Element xml) {
        Line(String name, boolean route, List<Segment> segments, Element xml) {
            this(name, route, segments, Style.AUTO, xml);
        }

        Line {
            segments = List.copyOf(segments);
        }

        List<Point> points() {
            List<Point> all = new ArrayList<>();
            for (Segment s : segments) all.addAll(s.points());
            return all;
        }

        int size() {
            int n = 0;
            for (Segment s : segments) n += s.points().size();
            return n;
        }

        /** 각 점까지의 거리(m). 구간 사이의 끊긴 곳은 더하지 않는다. */
        double[] distances() {
            double[] result = new double[size()];
            double sum = 0;
            int i = 0;
            for (Segment s : segments) {
                Point previous = null;
                for (Point p : s.points()) {
                    if (previous != null) sum += previous.metersTo(p);
                    result[i++] = sum;
                    previous = p;
                }
            }
            return result;
        }

        double meters() {
            double[] d = distances();
            return d.length == 0 ? 0 : d[d.length - 1];
        }

        /** {상승, 하강}. 5m보다 작은 변화는 오차로 보고 세지 않는다. */
        double[] climb() {
            double up = 0, down = 0;
            for (Segment s : segments) {
                Double base = null;
                for (Point p : s.points()) {
                    if (p.ele() == null) continue;
                    if (base == null) base = p.ele();
                    double change = p.ele() - base;
                    if (Math.abs(change) < 5) continue;
                    if (change > 0) up += change;
                    else down -= change;
                    base = p.ele();
                }
            }
            return new double[] {up, down};
        }

        /** 첫 시각부터 마지막 시각까지. 시각이 없거나, 여러 기록을 이어 붙여 거꾸로 흐르는 곳이 있으면 null. */
        Duration duration() {
            Instant first = null, last = null;
            for (Point p : points()) {
                if (p.time() == null) continue;
                if (first == null) first = p.time();
                else if (p.time().isBefore(last)) return null;
                last = p.time();
            }
            return first == null || first.equals(last) ? null : Duration.between(first, last);
        }
    }
}
