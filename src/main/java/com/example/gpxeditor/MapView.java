package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Waypoint;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseWheelEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPopupMenu;
import javax.swing.SwingUtilities;

/** 지도와 그 위의 선, 점. 마우스로 고르고 옮긴다. */
final class MapView extends JComponent {
    enum Mode { SELECT, DRAW, WAYPOINT }

    static final Color[] COLORS = {new Color(0xD32F2F), new Color(0x1565C0), new Color(0x2E7D32), new Color(0x7B1FA2), new Color(0xE65100)};
    private static final int TILE = 256;
    private static final int HIT = 9;
    /** 점이 이보다 촘촘하면 손잡이를 감추고 끌리지 않게 한다. 지도를 옮기려다 점을 옮기는 일을 막는다. */
    private static final int MAX_HANDLES = 300;
    private static final int MIN_SPACING = 12;

    private final Editor editor;
    private final Tiles tiles;
    private MapSource source = MapSource.OSM;
    private int zoom = 7;
    /** 화면 가운데. 세계 전체를 0~1로 본 메르카토르 좌표. */
    private double centerX = x(127.8), centerY = y(36.4);
    private Mode mode = Mode.SELECT;
    private Runnable modeChanged = () -> { };

    private java.awt.Point pressed;
    private double pressedX, pressedY;
    private boolean moved;
    private int dragPoint = -1, dragWaypoint = -1;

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

    void setMode(Mode mode) {
        this.mode = mode;
        setCursor(Cursor.getPredefinedCursor(mode == Mode.SELECT ? Cursor.DEFAULT_CURSOR : Cursor.CROSSHAIR_CURSOR));
        modeChanged.run();
    }

    void setSource(MapSource source) {
        this.source = source;
        zoom = Math.min(zoom, source.maxZoom);
        repaint();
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
        int next = Math.max(2, Math.min(source.maxZoom, zoom + steps));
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
        if (points.isEmpty()) return;
        double x1 = 1, x2 = 0, y1 = 1, y2 = 0;
        for (Point p : points) {
            x1 = Math.min(x1, x(p.lon()));
            x2 = Math.max(x2, x(p.lon()));
            y1 = Math.min(y1, y(p.lat()));
            y2 = Math.max(y2, y(p.lat()));
        }
        int w = Math.max(100, getWidth() - 80), h = Math.max(100, getHeight() - 80);
        zoom = Math.min(17, source.maxZoom);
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
        for (int i = 0; i < lines.size(); i++) if (i != editor.line()) paintLine(g, lines.get(i), i, false);
        if (editor.active() != null) {
            paintLine(g, editor.active(), editor.line(), true);
            paintPoints(g, editor.active().points());
        }
        for (Waypoint w : editor.gpx().waypoints()) {
            Point2D.Double p = screen(w.point());
            dot(g, p, 6, new Color(0xFFB300), Color.BLACK);
            label(g, w.name(), (int) p.x + 9, (int) p.y + 4);
        }
        if (tiles.hasFailures()) label(g, "지도를 받지 못한 곳이 있습니다. 인터넷 연결을 확인해 주세요.", 10, 20);
        label(g, source.credit, getWidth() - g.getFontMetrics().stringWidth(source.credit) - 6, getHeight() - 7);
        g.dispose();
    }

    private void paintTiles(Graphics2D g) {
        g.setColor(new Color(0xE4E4E0));
        g.fillRect(0, 0, getWidth(), getHeight());
        double left = centerX * world() - getWidth() / 2.0, top = centerY * world() - getHeight() / 2.0;
        int max = (1 << zoom) - 1;
        Set<Tiles.Key> keys = new LinkedHashSet<>();
        for (int ty = Math.max(0, (int) Math.floor(top / TILE)); ty <= Math.min(max, (int) ((top + getHeight()) / TILE)); ty++) {
            for (int tx = Math.max(0, (int) Math.floor(left / TILE)); tx <= Math.min(max, (int) ((left + getWidth()) / TILE)); tx++) {
                Tiles.Key key = new Tiles.Key(source, zoom, tx, ty);
                keys.add(key);
                int px = (int) Math.round(tx * (double) TILE - left), py = (int) Math.round(ty * (double) TILE - top);
                // 아직 못 받았으면 더 넓은 지도의 같은 자리를 늘려 보여 준다.
                for (int up = 0; up <= 4 && up <= zoom; up++) {
                    BufferedImage image = tiles.peek(new Tiles.Key(source, zoom - up, tx >> up, ty >> up));
                    if (image == null) continue;
                    int size = image.getWidth() >> up;
                    int sx = (tx & ((1 << up) - 1)) * size, sy = (ty & ((1 << up) - 1)) * size;
                    g.drawImage(image, px, py, px + TILE, py + TILE, sx, sy, sx + size, sy + size, null);
                    break;
                }
            }
        }
        tiles.request(keys);
    }

    private void paintLine(Graphics2D g, Line line, int index, boolean active) {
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
        g.setStroke(new BasicStroke(active ? 7 : 4, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(255, 255, 255, 200));
        g.draw(path);
        g.setStroke(new BasicStroke(active ? 4 : 2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(COLORS[index % COLORS.length]);
        g.draw(path);
    }

    private void paintPoints(Graphics2D g, List<Point> points) {
        if (points.isEmpty()) return;
        if (editor.hasPoints() && editor.to() > editor.from()) {
            Path2D path = new Path2D.Double();
            int start = 0;
            for (Segment s : editor.active().segments()) {
                boolean first = true;
                for (int i = Math.max(start, editor.from()); i <= Math.min(editor.to(), start + s.points().size() - 1); i++) {
                    Point2D.Double at = screen(points.get(i));
                    if (first) path.moveTo(at.x, at.y);
                    else path.lineTo(at.x, at.y);
                    first = false;
                }
                start += s.points().size();
            }
            g.setStroke(new BasicStroke(5, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0xFFEB3B));
            g.draw(path);
        }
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
        if (editor.active() == null) return result;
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
        Ellipse2D circle = new Ellipse2D.Double(p.x - r, p.y - r, 2 * r, 2 * r);
        g.setColor(fill);
        g.fill(circle);
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(border);
        g.draw(circle);
    }

    private static void label(Graphics2D g, String text, int x, int y) {
        if (text.isEmpty()) return;
        FontMetrics m = g.getFontMetrics();
        g.setColor(new Color(255, 255, 255, 215));
        g.fillRect(x - 3, y - m.getAscent() - 1, m.stringWidth(text) + 6, m.getHeight() + 1);
        g.setColor(Color.BLACK);
        g.drawString(text, x, y);
    }

    // ---- 마우스 ----

    /** 마우스에 가장 가까운 점 {선, 점}. 가까이에 없으면 null. 고른 선을 먼저 본다. */
    private int[] pointAt(int mx, int my) {
        Edge edge = editor.active() == null ? null : edgeAt(editor.line(), mx, my);
        for (int i = 0; edge == null && i < editor.gpx().lines().size(); i++) edge = edgeAt(i, mx, my);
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
        List<Waypoint> list = editor.gpx().waypoints();
        for (int i = list.size() - 1; i >= 0; i--) if (screen(list.get(i).point()).distance(mx, my) < HIT) return i;
        return -1;
    }

    private void addDrawnPoint(int mx, int my) {
        double[] at = geo(mx, my);
        Point point = new Point(at[0], at[1], null, null, null);
        Gpx gpx = editor.gpx();
        if (editor.active() == null) {
            Line line = new Line("새 경로", false, List.of(new Segment(List.of(point), null)), null);
            editor.apply(Edits.addLine(gpx, line), gpx.lines().size(), -1, -1);
        } else editor.apply(Edits.setLine(gpx, editor.line(), Edits.addLast(editor.active(), point)), editor.line(), -1, -1);
    }

    private void addWaypoint(int mx, int my) {
        double[] at = geo(mx, my);
        setMode(Mode.SELECT);
        String name = JOptionPane.showInputDialog(this, "지점 이름", "지점 추가", JOptionPane.PLAIN_MESSAGE);
        if (name == null) return;
        List<Waypoint> list = new ArrayList<>(editor.gpx().waypoints());
        list.add(new Waypoint(name.strip(), new Point(at[0], at[1], null, null, null)));
        editor.apply(Edits.setWaypoints(editor.gpx(), list), editor.line(), editor.from(), editor.to());
    }

    void renameWaypoint(int index) {
        Waypoint w = editor.gpx().waypoints().get(index);
        String name = (String) JOptionPane.showInputDialog(this, "지점 이름", "이름 바꾸기", JOptionPane.PLAIN_MESSAGE, null, null, w.name());
        if (name == null) return;
        List<Waypoint> list = new ArrayList<>(editor.gpx().waypoints());
        list.set(index, new Waypoint(name.strip(), w.point()));
        editor.apply(Edits.setWaypoints(editor.gpx(), list), editor.line(), editor.from(), editor.to());
    }

    void deleteWaypoint(int index) {
        List<Waypoint> list = new ArrayList<>(editor.gpx().waypoints());
        list.remove(index);
        editor.apply(Edits.setWaypoints(editor.gpx(), list), editor.line(), editor.from(), editor.to());
    }

    private static void item(JPopupMenu menu, String text, Runnable action) {
        JMenuItem item = new JMenuItem(text);
        item.addActionListener(e -> action.run());
        menu.add(item);
    }

    private void showMenu(int mx, int my) {
        JPopupMenu menu = new JPopupMenu();
        int waypoint = waypointAt(mx, my);
        if (waypoint >= 0) {
            item(menu, "이름 바꾸기...", () -> renameWaypoint(waypoint));
            item(menu, "지점 삭제", () -> deleteWaypoint(waypoint));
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
        }
        menu.show(this, mx, my);
    }

    private final class Mouse extends MouseAdapter {
        @Override
        public void mousePressed(MouseEvent e) {
            requestFocusInWindow();
            if (!SwingUtilities.isLeftMouseButton(e)) return;
            pressed = e.getPoint();
            pressedX = centerX;
            pressedY = centerY;
            moved = false;
            dragWaypoint = mode == Mode.SELECT ? waypointAt(e.getX(), e.getY()) : -1;
            dragPoint = mode == Mode.SELECT && dragWaypoint < 0 && !e.isShiftDown() ? handleAt(e.getX(), e.getY()) : -1;
        }

        @Override
        public void mouseDragged(MouseEvent e) {
            if (pressed == null) return;
            if (!moved && pressed.distance(e.getPoint()) < 4) return;
            if (!moved && dragPoint >= 0) editor.select(editor.line(), dragPoint, dragPoint);
            moved = true;
            double[] at = geo(e.getX(), e.getY());
            if (dragPoint >= 0) {
                editor.drag(Edits.setLine(editor.gpx(), editor.line(), Edits.move(editor.active(), dragPoint, at[0], at[1])));
            } else if (dragWaypoint >= 0) {
                List<Waypoint> list = new ArrayList<>(editor.gpx().waypoints());
                Waypoint w = list.get(dragWaypoint);
                list.set(dragWaypoint, new Waypoint(w.name(), w.point().at(at[0], at[1])));
                editor.drag(Edits.setWaypoints(editor.gpx(), list));
            } else moveTo(pressedX - (e.getX() - pressed.x) / world(), pressedY - (e.getY() - pressed.y) / world());
        }

        @Override
        public void mouseReleased(MouseEvent e) {
            if (SwingUtilities.isRightMouseButton(e) && pressed == null) {
                if (mode == Mode.SELECT) showMenu(e.getX(), e.getY());
                else setMode(Mode.SELECT);
                return;
            }
            if (!SwingUtilities.isLeftMouseButton(e) || pressed == null) return;
            pressed = null;
            editor.endDrag();
            if (moved) return;
            if (mode == Mode.DRAW) addDrawnPoint(e.getX(), e.getY());
            else if (mode == Mode.WAYPOINT) addWaypoint(e.getX(), e.getY());
            else if (dragWaypoint >= 0) {
                if (e.getClickCount() == 2) renameWaypoint(dragWaypoint);
            } else {
                int[] hit = pointAt(e.getX(), e.getY());
                if (hit == null) editor.select(editor.line(), -1, -1);
                else if (e.isShiftDown() && hit[0] == editor.line() && editor.hasPoints()) {
                    // 고른 범위의 먼 쪽 끝을 그대로 두고 늘리거나 줄인다.
                    int anchor = hit[1] < editor.from() ? editor.to() : editor.from();
                    editor.select(hit[0], anchor, hit[1]);
                } else editor.select(hit[0], hit[1], hit[1]);
            }
        }

        @Override
        public void mouseWheelMoved(MouseWheelEvent e) {
            if (pressed == null && e.getWheelRotation() != 0) zoomBy(-Integer.signum(e.getWheelRotation()), e.getX(), e.getY());
        }
    }
}
