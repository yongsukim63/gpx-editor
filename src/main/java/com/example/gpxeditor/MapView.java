package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Style;
import com.example.gpxeditor.Gpx.Waypoint;
import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

/** 지도와 그 위의 선, 점. 마우스로 고르고 옮긴다. */
final class MapView extends JComponent {
    enum Mode {
        /** 끌면 지도가 움직인다. */
        HAND,
        /** 끌면 사각형으로 고르고, 고른 것을 끌면 함께 옮긴다. */
        ARROW, ZOOM, LINE, ROUTE, FREEHAND, JOIN, WAYPOINT;

        boolean isDrawing() {
            return this != HAND && this != ARROW;
        }
    }

    enum WaypointText {
        NAME("이름"), DESC("설명"), NONE("표시 안 함");

        final String label;

        WaypointText(String label) {
            this.label = label;
        }
    }

    private enum Drag { PAN, POINT, WAYPOINT, MOVE, RECT, ZOOM, FREEHAND, JOIN }

    /** 선의 한쪽 끝. */
    private record End(int line, boolean start) {}

    private static final Color[] COLORS = {new Color(0xD32F2F), new Color(0x1565C0), new Color(0x2E7D32), new Color(0x7B1FA2), new Color(0xE65100)};
    private static final int TILE = 256;
    private static final int HIT = 9;
    /** 점이 이보다 촘촘하면 손잡이를 감추고 끌리지 않게 한다. 지도를 옮기려다 점을 옮기는 일을 막는다. */
    private static final int MAX_HANDLES = 300;
    private static final int MIN_SPACING = 12;

    private final Editor editor;
    private final Tiles tiles;
    /** 켜 둔 바탕지도. 여럿이면 {@link #layers} 차례로 겹친다. */
    private final Set<BaseMap> sources = new LinkedHashSet<>(List.of(MapSource.OSM));
    private float overlay = 0.5f;
    private String routeServer = BRouter.PUBLIC;
    private BRouter.Profile routeProfile = BRouter.Profile.HIKING;
    /** 길을 찾아 달라고 한 곳. 답을 기다리지 않으면 null. */
    private Point routeTarget;
    private int zoom = 7;
    /** 화면 가운데. 세계 전체를 0~1로 본 메르카토르 좌표. */
    private double centerX = x(127.8), centerY = y(36.4);
    private Mode mode = Mode.HAND;
    /** 그리기를 마치면 돌아갈 도구. */
    private Mode idle = Mode.HAND;
    private boolean showTracks = true, showRoutes = true, showWaypoints = true, showNames = true;
    private WaypointText waypointText = WaypointText.NAME;
    private Runnable modeChanged = () -> { };

    /** 누르고 있는 단추가 하는 일. 누르지 않았으면 null. */
    private Drag drag;
    private int button;
    private java.awt.Point pressed = new java.awt.Point(), mouse = new java.awt.Point();
    private double pressedX, pressedY;
    private boolean moved;
    private int dragPoint = -1, dragWaypoint = -1;
    /** 누를 때의 내용과 고른 것. 끄는 동안 옮긴 거리를 여기에 더한다. */
    private Gpx pressedGpx;
    private Picks pressedPicks;
    private End joinFrom;
    private final List<Point2D.Double> stroke = new ArrayList<>();

    MapView(Editor editor, Path cache) {
        this.editor = editor;
        tiles = new Tiles(cache, this::repaint);
        setPreferredSize(new Dimension(900, 560));
        setFocusable(true);
        editor.onChange(this::repaint);
        Mouse mouse = new Mouse();
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        addMouseWheelListener(mouse);
    }

    void onModeChange(Runnable listener) {
        modeChanged = listener;
    }

    Mode mode() {
        return mode;
    }

    void setMode(Mode next) {
        mode = next;
        drag = null;
        routeTarget = null;
        if (!next.isDrawing()) idle = next;
        // 그리는 것이 보이지 않으면 안 되므로 숨긴 것을 다시 보인다.
        if (next == Mode.LINE || next == Mode.ROUTE || next == Mode.FREEHAND || next == Mode.JOIN) showTracks = true;
        if (next == Mode.WAYPOINT) showWaypoints = true;
        setCursor(Cursor.getPredefinedCursor(next == Mode.HAND ? Cursor.HAND_CURSOR : next == Mode.ARROW ? Cursor.DEFAULT_CURSOR : Cursor.CROSSHAIR_CURSOR));
        modeChanged.run();
        repaint();
    }

    /** 그리기를 마친다. 그리는 중이 아니면 고른 점을 푼다. */
    void escape() {
        if (drag != null) return;
        if (mode.isDrawing()) setMode(idle);
        else editor.select(editor.line(), -1, -1);
    }

    boolean showsTracks() { return showTracks; }
    boolean showsRoutes() { return showRoutes; }
    boolean showsWaypoints() { return showWaypoints; }
    boolean showsNames() { return showNames; }

    /** 무엇을 보일지 바꾼다. 보이지 않는 것을 지우는 일이 없도록 고른 점과 지점은 푼다. */
    void show(boolean tracks, boolean routes, boolean waypoints, boolean names) {
        showTracks = tracks;
        showRoutes = routes;
        showWaypoints = waypoints;
        showNames = names;
        editor.select(editor.line(), -1, -1);
    }

    void setWaypointText(WaypointText text) {
        waypointText = text;
        repaint();
    }

    private boolean visible(int line) {
        Line l = editor.gpx().lines().get(line);
        return !l.style().hidden() && (l.route() ? showRoutes : showTracks);
    }

    private boolean activeVisible() {
        return editor.active() != null && visible(editor.line());
    }

    /** 보이는 것 전부. */
    private Picks everything() {
        Map<Integer, BitSet> points = new HashMap<>();
        List<Line> lines = editor.gpx().lines();
        for (int i = 0; i < lines.size(); i++) {
            if (!visible(i) || lines.get(i).size() == 0) continue;
            BitSet bits = new BitSet();
            bits.set(0, lines.get(i).size());
            points.put(i, bits);
        }
        Set<Integer> waypoints = new HashSet<>();
        for (int i = 0; showWaypoints && i < editor.gpx().waypoints().size(); i++) waypoints.add(i);
        return new Picks(points, waypoints);
    }

    void selectAll() {
        editor.pick(everything());
    }

    void invertSelection() {
        editor.pick(everything().minus(editor.picked()));
    }

    private Picks inside(Rectangle2D box) {
        Map<Integer, BitSet> points = new HashMap<>();
        Picks all = everything();
        for (int line : all.points().keySet()) {
            BitSet bits = new BitSet();
            int i = 0;
            for (Point p : editor.gpx().lines().get(line).points()) {
                if (box.contains(screen(p))) bits.set(i);
                i++;
            }
            if (!bits.isEmpty()) points.put(line, bits);
        }
        Set<Integer> waypoints = new HashSet<>();
        for (int i : all.waypoints()) if (box.contains(screen(editor.gpx().waypoints().get(i).point()))) waypoints.add(i);
        return new Picks(points, waypoints);
    }

    static Color color(Line line, int index) {
        return line.style().color() == null ? COLORS[index % COLORS.length] : new Color(line.style().color());
    }

    void showSource(BaseMap source, boolean on) {
        if (on) sources.add(source);
        else sources.remove(source);
        zoom = Math.min(zoom, maxZoom());
        repaint();
    }

    boolean showsSource(BaseMap source) {
        return sources.contains(source);
    }

    /** 닫은 지도를 화면과 기억에서 뺀다. */
    void forget(BaseMap source) {
        showSource(source, false);
        tiles.forget(source);
    }

    /** 아래에서 위로 위성사진, 등산 지도, 기본 지도, 지도 파일, 등산로 차례. */
    private List<BaseMap> layers() {
        List<BaseMap> result = new ArrayList<>(sources);
        result.sort(Comparator.comparingInt(m -> m == MapSource.SATELLITE ? 0 : m == MapSource.TOPO ? 1 : m == MapSource.OSM ? 2 : m == MapSource.TRAILS ? 4 : 3));
        return result;
    }

    boolean isCenterIn(MapsforgeMap map) {
        double[] at = geo(getWidth() / 2.0, getHeight() / 2.0);
        double[] min = map.corners().get(0), max = map.corners().get(1);
        return at[0] >= min[0] && at[0] <= max[0] && at[1] >= min[1] && at[1] <= max[1];
    }

    void show(MapsforgeMap map) {
        fit(map.corners().stream().map(c -> new Point(c[0], c[1], null, null, null)).toList());
    }

    void setRouting(String server, BRouter.Profile profile) {
        routeServer = server;
        routeProfile = profile;
    }

    boolean isRouting() {
        return routeTarget != null;
    }

    /** 겹친 지도의 진하기(0~1). 맨 아래 지도는 언제나 그대로 그린다. */
    void setOverlay(float value) {
        overlay = value;
        repaint();
    }

    /** 켜 둔 지도 가운데 가장 자세한 것에 맞춘다. 덜 자세한 지도는 늘려 보여 준다. */
    private int maxZoom() {
        return sources.stream().filter(m -> m != MapSource.TRAILS).mapToInt(BaseMap::maxZoom).max().orElse(19);
    }

    // ---- 좌표 ----

    private static double x(double lon) {
        return (lon + 180) / 360;
    }

    private static double y(double lat) {
        double s = Math.sin(Math.toRadians(Math.max(-85.05, Math.min(85.05, lat))));
        return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI);
    }

    private double world() {
        return TILE * Math.pow(2, zoom);
    }

    Point2D.Double screen(Point p) {
        return new Point2D.Double((x(p.lon()) - centerX) * world() + getWidth() / 2.0, (y(p.lat()) - centerY) * world() + getHeight() / 2.0);
    }

    /** 화면 자리의 {위도, 경도}. */
    private double[] geo(double sx, double sy) {
        double mx = centerX + (sx - getWidth() / 2.0) / world(), my = centerY + (sy - getHeight() / 2.0) / world();
        double lon = Math.max(-180, Math.min(180, mx * 360 - 180));
        double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * Math.max(0, Math.min(1, my))))));
        return new double[] {lat, lon};
    }

    void zoomBy(int steps, double sx, double sy) {
        int next = Math.max(2, Math.min(maxZoom(), zoom + steps));
        double dx = sx - getWidth() / 2.0, dy = sy - getHeight() / 2.0;
        double before = world();
        zoom = next;
        moveTo(centerX + dx / before - dx / world(), centerY + dy / before - dy / world());
    }

    private void moveTo(double cx, double cy) {
        centerX = Math.max(0, Math.min(1, cx));
        centerY = Math.max(0, Math.min(1, cy));
        repaint();
    }

    void showAll() {
        List<Point> points = new ArrayList<>();
        for (Line line : editor.gpx().lines()) points.addAll(line.points());
        for (Waypoint w : editor.gpx().waypoints()) points.add(w.point());
        fit(points);
    }

    void fit(List<Point> points) {
        fit(points, 80, 17);
    }

    private void fit(List<Point> points, int margin, int limit) {
        if (points.isEmpty()) return;
        double x1 = 1, x2 = 0, y1 = 1, y2 = 0;
        for (Point p : points) {
            x1 = Math.min(x1, x(p.lon()));
            x2 = Math.max(x2, x(p.lon()));
            y1 = Math.min(y1, y(p.lat()));
            y2 = Math.max(y2, y(p.lat()));
        }
        int w = Math.max(100, getWidth() - margin), h = Math.max(100, getHeight() - margin);
        zoom = Math.min(limit, maxZoom());
        while (zoom > 2 && ((x2 - x1) * world() > w || (y2 - y1) * world() > h)) zoom--;
        moveTo((x1 + x2) / 2, (y1 + y2) / 2);
    }

    // ---- 그리기 ----

    @Override
    protected void paintComponent(Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        paintTiles(g);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(getFont() == null ? new Font(Font.SANS_SERIF, Font.PLAIN, 12) : getFont());
        List<Line> lines = editor.gpx().lines();
        for (int i = 0; i < lines.size(); i++) if (i != editor.line() && visible(i)) paintLine(g, i, false);
        if (activeVisible()) paintLine(g, editor.line(), true);
        paintPicked(g);
        if (activeVisible()) paintPoints(g, editor.active().points());
        List<Rectangle2D> taken = new ArrayList<>();
        if (showWaypoints) paintWaypoints(g, taken);
        if (showNames) paintNames(g, taken);
        paintTool(g);
        if (tiles.hasFailures()) label(g, "지도를 받지 못한 곳이 있습니다. 인터넷 연결을 확인해 주세요.", 10, 20);
        int creditY = getHeight() - 7;
        for (BaseMap source : sources) {
            String credit = source.credit();
            label(g, credit, getWidth() - g.getFontMetrics().stringWidth(credit) - 6, creditY);
            creditY -= g.getFontMetrics().getHeight() + 1;
        }
        g.dispose();
    }

    private void paintTiles(Graphics2D g) {
        g.setColor(new Color(0xE4E4E0));
        g.fillRect(0, 0, getWidth(), getHeight());
        Set<Tiles.Key> keys = new LinkedHashSet<>();
        List<BaseMap> layers = layers();
        for (BaseMap source : layers) {
            Graphics2D layer = (Graphics2D) g.create();
            // 지도 파일은 지역이 서로 다른 경우가 많아 파일끼리는 비치게 하지 않는다. 등산로는 원래 투명하다.
            boolean solid = source == layers.get(0) || source == MapSource.TRAILS || source instanceof MapsforgeMap && layers.get(0) instanceof MapsforgeMap;
            if (!solid) layer.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, overlay));
            paintTiles(layer, source, keys);
            layer.dispose();
        }
        tiles.request(keys);
    }

    private void paintTiles(Graphics2D g, BaseMap source, Set<Tiles.Key> keys) {
        double left = centerX * world() - getWidth() / 2.0, top = centerY * world() - getHeight() / 2.0;
        int max = (1 << zoom) - 1;
        // 이 지도가 지금 배율까지 나오지 않으면 가장 자세한 타일을 받아 늘린다.
        int over = Math.max(0, zoom - source.maxZoom());
        for (int ty = Math.max(0, (int) Math.floor(top / TILE)); ty <= Math.min(max, (int) ((top + getHeight()) / TILE)); ty++) {
            for (int tx = Math.max(0, (int) Math.floor(left / TILE)); tx <= Math.min(max, (int) ((left + getWidth()) / TILE)); tx++) {
                if (!source.covers(zoom - over, tx >> over, ty >> over)) continue;
                keys.add(new Tiles.Key(source, zoom - over, tx >> over, ty >> over));
                int px = (int) Math.round(tx * (double) TILE - left), py = (int) Math.round(ty * (double) TILE - top);
                // 아직 못 받았으면 더 넓은 지도의 같은 자리를 늘려 보여 준다.
                for (int up = over; up <= over + 4 && up <= zoom; up++) {
                    BufferedImage image = tiles.peek(new Tiles.Key(source, zoom - up, tx >> up, ty >> up));
                    if (image == null) continue;
                    int size = image.getWidth() >> up;
                    int sx = (tx & ((1 << up) - 1)) * size, sy = (ty & ((1 << up) - 1)) * size;
                    g.drawImage(image, px, py, px + TILE, py + TILE, sx, sy, sx + size, sy + size, null);
                    break;
                }
            }
        }
    }

    private void paintLine(Graphics2D g, int index, boolean active) {
        Line line = editor.gpx().lines().get(index);
        Path2D path = new Path2D.Double();
        for (Segment s : line.segments()) {
            boolean first = true;
            for (Point p : s.points()) {
                Point2D.Double at = screen(p);
                if (first) path.moveTo(at.x, at.y);
                else path.lineTo(at.x, at.y);
                first = false;
            }
        }
        strokeLine(g, path, line.style(), color(line, index), active);
    }

    private static Stroke stroke(float width, float... dash) {
        return dash.length == 0 ? new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                : new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, dash, 0);
    }

    /** 흰 테두리를 두른 선. 겹선은 가운데를 희게 비우고, 철도는 그 안에 토막을 채운다. */
    static void strokeLine(Graphics2D g, Shape path, Style style, Color color, boolean active) {
        float w = style.width() == 0 ? active ? 4 : 2.5f : style.width() + (active ? 1.5f : 0);
        boolean wide = style.dash() == Gpx.Dash.DOUBLE || style.dash() == Gpx.Dash.RAIL;
        if (wide) w += 3;
        g.setStroke(stroke(w + (active ? 3 : 1.5f)));
        g.setColor(new Color(255, 255, 255, 200));
        g.draw(path);
        g.setColor(color);
        g.setStroke(switch (style.dash()) {
            case SOLID, DOUBLE, RAIL -> stroke(w);
            case DASH -> stroke(w, 4 * w, 2.5f * w);
            case DOT -> stroke(w, w, 1.5f * w);
            case DASH_DOT -> stroke(w, 4 * w, 1.5f * w, w, 1.5f * w);
        });
        g.draw(path);
        if (!wide) return;
        g.setColor(Color.WHITE);
        g.setStroke(style.dash() == Gpx.Dash.DOUBLE ? stroke(w / 2.4f) : stroke(w / 1.8f, 9, 9));
        g.draw(path);
    }

    private void paintPicked(Graphics2D g) {
        Picks picks = editor.picked();
        picks.points().forEach((line, bits) -> {
            if (!visible(line)) return;
            Path2D path = new Path2D.Double();
            int i = 0;
            for (Segment s : editor.gpx().lines().get(line).segments()) {
                boolean first = true;
                for (Point p : s.points()) {
                    if (!bits.get(i++)) {
                        first = true;
                        continue;
                    }
                    Point2D.Double at = screen(p);
                    if (first) {
                        path.moveTo(at.x, at.y);
                        path.lineTo(at.x, at.y); // 홀로 고른 점도 보이게 한다.
                    } else path.lineTo(at.x, at.y);
                    first = false;
                }
            }
            g.setStroke(stroke(6));
            g.setColor(new Color(0xFFEB3B));
            g.draw(path);
        });
        for (int i : picks.waypoints()) {
            if (!showWaypoints) break;
            Point2D.Double p = screen(editor.gpx().waypoints().get(i).point());
            dot(g, p, Symbol.RADIUS + 4, new Color(0xFFEB3B), Color.BLACK);
        }
    }

    /** 아이콘을 모두 그린 다음 글을 적는다. 다른 아이콘이나 글과 겹치는 글은 적지 않으며, 확대하면 나온다. */
    private void paintWaypoints(Graphics2D g, List<Rectangle2D> taken) {
        FontMetrics m = g.getFontMetrics();
        for (Waypoint w : editor.gpx().waypoints()) {
            Point2D.Double p = screen(w.point());
            Symbol symbol = Symbol.of(w.sym());
            int r = symbol == null ? 6 : Symbol.RADIUS;
            Symbol.paint(g, symbol, p.x, p.y);
            taken.add(new Rectangle2D.Double(p.x - r, p.y - r, 2 * r, 2 * r));
        }
        for (Waypoint w : editor.gpx().waypoints()) {
            String text = switch (waypointText) {
                case NAME -> w.name();
                case DESC -> w.desc().lines().findFirst().orElse("");
                case NONE -> "";
            };
            Point2D.Double p = screen(w.point());
            if (text.isEmpty() || p.x < -300 || p.x > getWidth() || p.y < -20 || p.y > getHeight() + 20) continue;
            int x = (int) p.x + (Symbol.of(w.sym()) == null ? 6 : Symbol.RADIUS) + 5, y = (int) p.y + 4;
            Rectangle box = labelBox(m, text, x, y);
            if (taken.stream().noneMatch(t -> t.intersects(box))) taken.add(label(g, text, x, y));
        }
    }

    /** 선 이름을 화면에 보이는 부분의 가운데쯤에 적는다. 다른 글과 겹치면 자리를 옮겨 보고, 그래도 겹치면 적지 않는다. */
    private void paintNames(Graphics2D g, List<Rectangle2D> taken) {
        List<Line> lines = editor.gpx().lines();
        FontMetrics m = g.getFontMetrics();
        for (int i = 0; i < lines.size(); i++) {
            String name = lines.get(i).name();
            if (name.isEmpty() || !visible(i)) continue;
            List<Point2D.Double> shown = new ArrayList<>();
            for (Point p : lines.get(i).points()) {
                Point2D.Double at = screen(p);
                if (at.x >= 0 && at.y >= 0 && at.x < getWidth() && at.y < getHeight()) shown.add(at);
            }
            if (shown.isEmpty()) continue;
            for (double ratio : new double[] {0.5, 0.35, 0.65, 0.2, 0.8, 0.05, 0.95}) {
                Point2D.Double at = shown.get((int) (ratio * (shown.size() - 1)));
                int x = (int) at.x + 8, y = (int) at.y - 6;
                Rectangle box = labelBox(m, name, x, y);
                if (taken.stream().anyMatch(t -> t.intersects(box))) continue;
                taken.add(label(g, name, x, y));
                g.setColor(color(lines.get(i), i));
                g.fillRect(x - 5, y - m.getAscent() - 1, 2, m.getHeight() + 1);
                break;
            }
        }
    }

    /** 지금 쓰는 도구의 안내선. */
    private void paintTool(Graphics2D g) {
        if (mode == Mode.JOIN) {
            for (End end : ends()) dot(g, screen(point(end)), 6, Color.WHITE, color(editor.gpx().lines().get(end.line), end.line));
        }
        g.setColor(Color.BLACK);
        g.setStroke(stroke(1.5f, 5, 4));
        if ((mode == Mode.LINE || mode == Mode.ROUTE) && drag == null && activeVisible() && editor.active().size() > 0) {
            List<Point> points = editor.active().points();
            Point2D.Double last = screen(points.get(points.size() - 1));
            Point2D.Double to = routeTarget == null ? new Point2D.Double(mouse.x, mouse.y) : screen(routeTarget);
            if (routeTarget != null) g.setColor(Color.BLUE);
            g.draw(Symbol.shape(false, last.x, last.y, to.x, to.y));
        }
        if (drag == null || !moved) return;
        if (drag == Drag.RECT || drag == Drag.ZOOM) {
            Rectangle2D box = box();
            g.setColor(new Color(25, 118, 210, 40));
            g.fill(box);
            g.setColor(new Color(0x1976D2));
            g.draw(box);
        } else if (drag == Drag.JOIN) {
            Point2D.Double from = screen(point(joinFrom));
            End to = endAt(mouse.x, mouse.y);
            Point2D.Double end = to == null ? new Point2D.Double(mouse.x, mouse.y) : screen(point(to));
            g.setStroke(stroke(3));
            g.setColor(Color.RED);
            g.draw(Symbol.shape(false, from.x, from.y, end.x, end.y));
        } else if (drag == Drag.FREEHAND) {
            Path2D path = new Path2D.Double();
            path.moveTo(stroke.get(0).x, stroke.get(0).y);
            for (Point2D.Double p : stroke) path.lineTo(p.x, p.y);
            g.setStroke(stroke(3));
            g.setColor(Color.RED);
            g.draw(path);
        }
    }

    private Rectangle2D box() {
        return new Rectangle2D.Double(Math.min(pressed.x, mouse.x), Math.min(pressed.y, mouse.y),
                Math.abs(pressed.x - mouse.x) + 1, Math.abs(pressed.y - mouse.y) + 1);
    }

    private void paintPoints(Graphics2D g, List<Point> points) {
        if (points.isEmpty()) return;
        for (int i : handles()) dot(g, screen(points.get(i)), 4, Color.WHITE, Color.DARK_GRAY);
        dot(g, screen(points.get(points.size() - 1)), 7, new Color(0x424242), Color.WHITE);
        dot(g, screen(points.get(0)), 7, new Color(0x43A047), Color.WHITE);
        if (editor.hasPoints()) {
            dot(g, screen(points.get(editor.from())), 6, new Color(0xFFEB3B), Color.BLACK);
            dot(g, screen(points.get(editor.to())), 6, new Color(0xFFEB3B), Color.BLACK);
        }
        if (editor.hover() >= 0 && editor.hover() < points.size()) dot(g, screen(points.get(editor.hover())), 6, Color.CYAN, Color.BLACK);
    }

    /** 고른 선에서 화면에 보이는 점. 너무 많거나 촘촘하면 비운다. */
    private List<Integer> handles() {
        List<Integer> result = new ArrayList<>();
        if (!activeVisible()) return result;
        List<Point> points = editor.active().points();
        double length = 0;
        Point2D.Double previous = null;
        for (int i = 0; i < points.size(); i++) {
            Point2D.Double p = screen(points.get(i));
            if (p.x < 0 || p.y < 0 || p.x > getWidth() || p.y > getHeight()) continue;
            if (previous != null) length += previous.distance(p);
            previous = p;
            result.add(i);
            if (result.size() > MAX_HANDLES) return List.of();
        }
        return result.size() > 2 && length / (result.size() - 1) < MIN_SPACING ? List.of() : result;
    }

    private static void dot(Graphics2D g, Point2D.Double p, double r, Color fill, Color border) {
        Symbol.circle(g, p.x, p.y, r, fill, border);
    }

    private static Rectangle labelBox(FontMetrics m, String text, int x, int y) {
        return new Rectangle(x - 3, y - m.getAscent() - 1, m.stringWidth(text) + 6, m.getHeight() + 1);
    }

    /** 바탕을 깐 글을 적고 차지한 자리를 돌려준다. */
    private static Rectangle label(Graphics2D g, String text, int x, int y) {
        if (text.isEmpty()) return new Rectangle();
        Rectangle box = labelBox(g.getFontMetrics(), text, x, y);
        g.setColor(new Color(255, 255, 255, 215));
        g.fill(box);
        g.setColor(Color.BLACK);
        g.drawString(text, x, y);
        return box;
    }

    // ---- 마우스 ----

    /** 마우스에 가장 가까운 점 {선, 점}. 가까이에 없으면 null. 고른 선을 먼저 본다. */
    private int[] pointAt(int mx, int my) {
        Edge edge = activeVisible() ? edgeAt(editor.line(), mx, my) : null;
        for (int i = 0; edge == null && i < editor.gpx().lines().size(); i++) if (visible(i)) edge = edgeAt(i, mx, my);
        return edge == null ? null : new int[] {edge.line, edge.nearest()};
    }

    /** 선의 index번 점과 다음 점 사이, ratio만큼 간 곳. */
    private record Edge(int line, int index, double ratio, double x, double y) {
        int nearest() {
            return ratio > 0.5 ? index + 1 : index;
        }
    }

    private Edge edgeAt(int lineIndex, int mx, int my) {
        Edge best = null;
        double bestDistance = HIT;
        int start = 0;
        for (Segment s : editor.gpx().lines().get(lineIndex).segments()) {
            List<Point> points = s.points();
            for (int i = 0; i < points.size(); i++) {
                Point2D.Double a = screen(points.get(i));
                Point2D.Double b = i + 1 < points.size() ? screen(points.get(i + 1)) : a;
                double dx = b.x - a.x, dy = b.y - a.y, length = dx * dx + dy * dy;
                double t = length == 0 ? 0 : Math.max(0, Math.min(1, ((mx - a.x) * dx + (my - a.y) * dy) / length));
                double px = a.x + t * dx, py = a.y + t * dy, d = Math.hypot(mx - px, my - py);
                if (d < bestDistance) {
                    bestDistance = d;
                    best = new Edge(lineIndex, start + i, t, px, py);
                }
            }
            start += points.size();
        }
        return best;
    }

    private int handleAt(int mx, int my) {
        int best = -1;
        double bestDistance = HIT;
        if (editor.active() == null) return -1;
        List<Point> points = editor.active().points();
        for (int i : handles()) {
            double d = screen(points.get(i)).distance(mx, my);
            if (d < bestDistance) {
                bestDistance = d;
                best = i;
            }
        }
        return best;
    }

    private int waypointAt(int mx, int my) {
        if (!showWaypoints) return -1;
        List<Waypoint> list = editor.gpx().waypoints();
        for (int i = list.size() - 1; i >= 0; i--) if (screen(list.get(i).point()).distance(mx, my) < HIT) return i;
        return -1;
    }

    /** 마우스가 고른 것 위에 있는지. 점 하나만 골랐을 때는 실수로 옮기지 않도록 흰 점(손잡이)에 맡긴다. */
    private boolean onPicked(int mx, int my) {
        Picks picks = editor.picked();
        int waypoint = waypointAt(mx, my);
        if (waypoint >= 0) return picks.waypoints().contains(waypoint);
        if (picks.pointCount() + picks.waypoints().size() < 2) return false;
        for (int line : picks.points().keySet()) {
            Edge edge = visible(line) ? edgeAt(line, mx, my) : null;
            if (edge != null && picks.has(line, edge.nearest())) return true;
        }
        return false;
    }

    private List<End> ends() {
        List<End> result = new ArrayList<>();
        for (int i = 0; i < editor.gpx().lines().size(); i++) {
            if (!visible(i) || editor.gpx().lines().get(i).size() == 0) continue;
            result.add(new End(i, true));
            result.add(new End(i, false));
        }
        return result;
    }

    private Point point(End end) {
        List<Point> points = editor.gpx().lines().get(end.line).points();
        return points.get(end.start ? 0 : points.size() - 1);
    }

    /** 마우스 가까이의 선 끝. 잇기를 시작한 선의 끝은 뺀다. */
    private End endAt(int mx, int my) {
        End best = null;
        double bestDistance = HIT + 4;
        for (End end : ends()) {
            if (drag == Drag.JOIN && end.line == joinFrom.line) continue;
            double d = screen(point(end)).distance(mx, my);
            if (d < bestDistance) {
                bestDistance = d;
                best = end;
            }
        }
        return best;
    }

    private Point pointFrom(double sx, double sy) {
        double[] at = geo(sx, sy);
        return new Point(at[0], at[1], null, null, null);
    }

    private void addNewLine(List<Point> points) {
        Line line = new Line("새 경로", false, List.of(new Segment(points, null)), null);
        editor.apply(Edits.addLine(editor.gpx(), line), editor.gpx().lines().size(), -1, -1);
    }

    private void addDrawnPoint(int mx, int my) {
        Point point = pointFrom(mx, my);
        if (!activeVisible()) addNewLine(List.of(point));
        else editor.apply(Edits.setLine(editor.gpx(), editor.line(), Edits.addLast(editor.active(), point)), editor.line(), -1, -1);
    }

    /** 고른 선의 끝에서 누른 곳까지 길을 따라 잇는다. 선이 없으면 누른 곳에서 시작한다. */
    private void addRoutedPoint(int mx, int my) {
        if (isRouting()) return;
        Point to = pointFrom(mx, my);
        if (!activeVisible() || editor.active().size() == 0) {
            addNewLine(List.of(to));
            return;
        }
        List<Point> points = editor.active().points();
        Gpx before = editor.gpx();
        int line = editor.line();
        routeTarget = to;
        modeChanged.run();
        repaint();
        BRouter.route(routeServer, routeProfile, points.get(points.size() - 1), to).whenComplete((route, error) -> SwingUtilities.invokeLater(() -> {
            if (routeTarget != to) return; // 기다리는 동안 그만두었다.
            routeTarget = null;
            modeChanged.run();
            repaint();
            if (error != null) {
                Throwable cause = error.getCause() == null ? error : error.getCause();
                JOptionPane.showMessageDialog(this, "길을 찾지 못했습니다. 길에 더 가까운 곳을 누르거나 잠시 뒤에 다시 해 보세요.\n\n"
                        + (cause.getMessage() == null ? cause.toString() : cause.getMessage()), "길 따라 그리기", JOptionPane.WARNING_MESSAGE);
            } else if (editor.gpx() == before) {
                Line old = before.lines().get(line);
                // 첫 점만 있을 때는 그 점 대신 길 위의 시작점부터 쓴다.
                Line base = old.size() == 1 ? Edits.keep(old, i -> false) : old;
                editor.apply(Edits.setLine(before, line, Edits.addLast(base, route)), line, -1, -1);
            }
        }));
    }

    /** 자유롭게 그은 선을 넣는다. 고른 선의 끝에서 시작했으면 그 선에 이어 그리고, 아니면 새 선이 된다. */
    private void finishStroke() {
        if (stroke.size() < 2) return;
        List<Point> points = new ArrayList<>();
        for (Point2D.Double p : stroke) points.add(pointFrom(p.x, p.y));
        // 화면에서 1픽셀쯤 벗어나는 만큼만 점을 줄인다.
        double metersPerPixel = 40075017 * Math.cos(Math.toRadians(points.get(0).lat())) / world();
        Line drawn = Edits.simplify(new Line("", false, List.of(new Segment(points, null)), null), metersPerPixel);
        if (activeVisible() && editor.active().size() > 0 && screen(point(new End(editor.line(), false))).distance(stroke.get(0)) < HIT) {
            Line line = editor.active();
            for (Point p : drawn.points().subList(1, drawn.size())) line = Edits.addLast(line, p);
            editor.apply(Edits.setLine(editor.gpx(), editor.line(), line), editor.line(), -1, -1);
        } else addNewLine(drawn.points());
    }

    private void addWaypoint(int mx, int my) {
        Point point = pointFrom(mx, my);
        setMode(idle);
        Waypoint added = Dialogs.waypoint(this, new Waypoint("", point), "지점 추가");
        if (added == null) return;
        List<Waypoint> list = new ArrayList<>(editor.gpx().waypoints());
        list.add(added);
        editor.applyKeeping(Edits.setWaypoints(editor.gpx(), list));
    }

    void editWaypoint(int index) {
        Waypoint w = editor.gpx().waypoints().get(index);
        Waypoint changed = Dialogs.waypoint(this, w, "지점 정보");
        if (changed == null || changed.equals(w)) return;
        List<Waypoint> list = new ArrayList<>(editor.gpx().waypoints());
        list.set(index, changed);
        editor.applyKeeping(Edits.setWaypoints(editor.gpx(), list));
    }

    /** 고른 선의 모양을 묻고 바꾼다. */
    void editStyle() {
        Set<Integer> lines = editor.selectedLines();
        if (lines.isEmpty()) return;
        int first = lines.iterator().next();
        Line line = editor.gpx().lines().get(first);
        Style style = Dialogs.style(this, line.style(), COLORS[first % COLORS.length], lines.size());
        if (style != null) editor.restyle(lines, old -> style.withHidden(old.hidden()));
    }

    private static void item(JPopupMenu menu, String text, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> action.run());
        menu.add(item);
    }

    private void showMenu(int mx, int my) {
        JPopupMenu menu = new JPopupMenu();
        int waypoint = waypointAt(mx, my);
        if (!editor.hasPoints() && onPicked(mx, my) && editor.selectedWaypoint() < 0) {
            item(menu, "고른 것 잘라 내기", editor::cut);
            item(menu, "고른 것 복사", editor::copy);
            item(menu, "고른 것 삭제", editor::deletePoints);
            if (!editor.selectedLines().isEmpty()) item(menu, "선 모양...", this::editStyle);
        } else if (waypoint >= 0) {
            item(menu, "이름, 아이콘, 설명...", () -> editWaypoint(waypoint));
            item(menu, "지점 삭제", () -> editor.remove(Picks.waypoint(waypoint), false));
        } else {
            int[] hit = pointAt(mx, my);
            if (hit == null) return;
            boolean inSelection = hit[0] == editor.line() && editor.from() <= hit[1] && hit[1] <= editor.to();
            if (!inSelection) editor.select(hit[0], hit[1], hit[1]);
            Edge edge = edgeAt(hit[0], mx, my);
            int size = editor.active().size();
            if (edge.ratio > 0 && edge.ratio < 1) {
                item(menu, "여기에 점 추가", () -> {
                    double[] at = geo(edge.x, edge.y);
                    Line line = Edits.insert(editor.active(), edge.index, edge.ratio, at[0], at[1]);
                    editor.apply(Edits.setLine(editor.gpx(), hit[0], line), hit[0], edge.index + 1, edge.index + 1);
                });
            }
            if (hit[1] > 0 && hit[1] < size - 1) {
                item(menu, "여기에서 둘로 나누기", () -> editor.apply(Edits.split(editor.gpx(), hit[0], hit[1]), hit[0], -1, -1));
                item(menu, "이 앞을 모두 삭제", () -> {
                    editor.select(hit[0], 0, hit[1] - 1);
                    editor.deletePoints();
                });
                item(menu, "이 뒤를 모두 삭제", () -> {
                    editor.select(hit[0], hit[1] + 1, size - 1);
                    editor.deletePoints();
                });
            }
            int count = editor.to() - editor.from() + 1;
            menu.addSeparator();
            if (count > 1) {
                item(menu, "고른 범위 잘라 내기", editor::cut);
                item(menu, "고른 범위 복사", editor::copy);
            }
            if (editor.clip() != null) item(menu, "이 점 뒤에 붙이기", () -> editor.pasteInto(hit[1]));
            item(menu, count == 1 ? "점 삭제" : "고른 점 " + count + "개 삭제", editor::deletePoints);
            if (editor.isMiddle()) item(menu, "삭제하고 앞뒤 잇기", editor::deleteAndConnect);
            if (count > 1) item(menu, "고른 범위만 남기기", editor::cropToSelection);
            menu.addSeparator();
            item(menu, "선 모양...", this::editStyle);
        }
        menu.show(this, mx, my);
    }

    private final class Mouse extends MouseAdapter {
        @Override
        public void mousePressed(MouseEvent e) {
            requestFocusInWindow();
            if (drag != null) return;
            button = e.getButton();
            pressed = mouse = e.getPoint();
            pressedX = centerX;
            pressedY = centerY;
            pressedGpx = editor.gpx();
            pressedPicks = editor.picked();
            moved = false;
            dragPoint = dragWaypoint = -1;
            drag = SwingUtilities.isLeftMouseButton(e) ? start(e) : Drag.PAN;
        }

        /** 왼쪽 단추를 누른 자리와 도구에 따라 끌 때 할 일. */
        private Drag start(MouseEvent e) {
            int x = e.getX(), y = e.getY();
            switch (mode) {
                case ZOOM: return Drag.ZOOM;
                case FREEHAND:
                    stroke.clear();
                    stroke.add(new Point2D.Double(x, y));
                    return Drag.FREEHAND;
                case JOIN:
                    joinFrom = endAt(x, y);
                    return joinFrom == null ? Drag.PAN : Drag.JOIN;
                case LINE, ROUTE, WAYPOINT: return Drag.PAN;
                default:
            }
            dragWaypoint = waypointAt(x, y);
            if (mode == Mode.ARROW && onPicked(x, y)) return Drag.MOVE;
            if (dragWaypoint >= 0) return Drag.WAYPOINT;
            dragPoint = e.isShiftDown() || e.isControlDown() ? -1 : handleAt(x, y);
            return dragPoint >= 0 ? Drag.POINT : mode == Mode.ARROW ? Drag.RECT : Drag.PAN;
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            mouse = e.getPoint();
            if (drag == null || !moved && pressed.distance(mouse) < 4) return;
            if (!moved && drag == Drag.POINT) editor.select(editor.line(), dragPoint, dragPoint);
            moved = true;
            double dx = mouse.x - pressed.x, dy = mouse.y - pressed.y;
            switch (drag) {
                case PAN -> moveTo(pressedX - dx / world(), pressedY - dy / world());
                case POINT -> {
                    double[] at = geo(mouse.x, mouse.y);
                    editor.drag(Edits.setLine(editor.gpx(), editor.line(), Edits.move(editor.active(), dragPoint, at[0], at[1])));
                }
                case WAYPOINT -> shift(Picks.waypoint(dragWaypoint), dx, dy);
                case MOVE -> shift(pressedPicks, dx, dy);
                case FREEHAND -> {
                    if (stroke.get(stroke.size() - 1).distance(mouse) >= 3) stroke.add(new Point2D.Double(mouse.x, mouse.y));
                }
                case RECT, ZOOM, JOIN -> { }
            }
            repaint();
        }

        private void shift(Picks picks, double dx, double dy) {
            editor.drag(Edits.transform(pressedGpx, picks, p -> {
                Point2D.Double from = screen(p);
                double[] at = geo(from.x + dx, from.y + dy);
                return p.at(at[0], at[1]);
            }));
        }

        @Override
        public void mouseMoved(MouseEvent e) {
            mouse = e.getPoint();
            if (mode == Mode.LINE || mode == Mode.ROUTE) repaint();
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            if (drag == null || e.getButton() != button) return;
            mouse = e.getPoint();
            Drag done = drag;
            End to = done == Drag.JOIN ? endAt(mouse.x, mouse.y) : null;
            drag = null;
            repaint();
            editor.endDrag();
            if (!moved) {
                if (SwingUtilities.isLeftMouseButton(e)) click(e);
                else if (SwingUtilities.isRightMouseButton(e)) {
                    if (mode.isDrawing()) setMode(idle);
                    else showMenu(e.getX(), e.getY());
                }
                return;
            }
            // 끄는 동안 단축키로 내용이 바뀌었으면 누를 때 기억한 번호가 맞지 않는다.
            if (done == Drag.JOIN && to != null && pressedGpx == editor.gpx()) editor.connect(joinFrom.line, joinFrom.start, to.line, to.start);
            else if (done == Drag.FREEHAND) finishStroke();
            else if (done == Drag.ZOOM) {
                Rectangle2D box = box();
                fit(List.of(pointFrom(box.getMinX(), box.getMinY()), pointFrom(box.getMaxX(), box.getMaxY())), 0, maxZoom());
            } else if (done == Drag.RECT) {
                Picks picks = inside(box());
                if (e.isShiftDown()) picks = everything().minus(picks);
                editor.pick(e.isControlDown() ? editor.picked().plus(picks) : picks);
            }
        }

        private void click(MouseEvent e) {
            int x = e.getX(), y = e.getY();
            switch (mode) {
                case ZOOM -> zoomBy(e.isShiftDown() ? -1 : 1, x, y);
                case LINE -> addDrawnPoint(x, y);
                case ROUTE -> addRoutedPoint(x, y);
                case WAYPOINT -> addWaypoint(x, y);
                case HAND, ARROW -> choose(e, x, y);
                default -> { }
            }
        }

        private void choose(MouseEvent e, int x, int y) {
            int waypoint = waypointAt(x, y);
            int[] hit = waypoint >= 0 ? null : pointAt(x, y);
            if (waypoint >= 0 && e.getClickCount() == 2) editWaypoint(waypoint);
            else if (waypoint < 0 && hit == null) {
                if (!e.isControlDown()) editor.select(editor.line(), -1, -1);
            } else if (e.isControlDown() || waypoint >= 0 || e.getClickCount() == 2) {
                Picks one = waypoint >= 0 ? Picks.waypoint(waypoint) : Picks.range(hit[0], 0, editor.gpx().lines().get(hit[0]).size() - 1);
                boolean had = waypoint >= 0 ? editor.picked().waypoints().contains(waypoint) : editor.picked().has(hit[0], hit[1]);
                if (!e.isControlDown()) editor.pick(one);
                else editor.pick(had ? editor.picked().minus(one) : editor.picked().plus(one));
            } else if (e.isShiftDown() && hit[0] == editor.line() && editor.hasPoints()) {
                // 고른 범위의 먼 쪽 끝을 그대로 두고 늘리거나 줄인다.
                int anchor = hit[1] < editor.from() ? editor.to() : editor.from();
                editor.select(hit[0], anchor, hit[1]);
            } else editor.select(hit[0], hit[1], hit[1]);
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            if (drag == null && e.getWheelRotation() != 0) zoomBy(-Integer.signum(e.getWheelRotation()), e.getX(), e.getY());
        }
    }
}
