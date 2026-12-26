package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.util.List;
import javax.swing.JComponent;

/** 고른 선의 고도 그래프. 끌면 그 범위의 점을 고른다. */
final class ElevationView extends JComponent {
    private static final int LEFT = 52, RIGHT = 14, TOP = 12, BOTTOM = 22;

    private final Editor editor;
    private Line cachedFor;
    private double[] distances = {};
    private List<Point> points = List.of();
    private int anchor = -1;

    ElevationView(Editor editor) {
        this.editor = editor;
        setPreferredSize(new Dimension(900, 140));
        editor.onChange(this::repaint);
        MouseAdapter mouse = new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                anchor = indexAt(e.getX());
                if (anchor >= 0) editor.select(editor.line(), anchor, anchor);
            }

            @Override
            public void mouseDragged(MouseEvent e) {
                int to = indexAt(e.getX());
                if (anchor >= 0 && to >= 0) editor.select(editor.line(), anchor, to);
            }

            @Override
            public void mouseMoved(MouseEvent e) {
                editor.setHover(indexAt(e.getX()));
            }

            @Override
            public void mouseExited(MouseEvent e) {
                editor.setHover(-1);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    private void refresh() {
        Line line = editor.active();
        if (line == cachedFor) return;
        cachedFor = line;
        anchor = -1;
        distances = line == null ? new double[0] : line.distances();
        points = line == null ? List.of() : line.points();
    }

    private double total() {
        return distances.length == 0 ? 0 : distances[distances.length - 1];
    }

    private double x(int index) {
        return LEFT + (getWidth() - LEFT - RIGHT) * distances[index] / total();
    }

    private int indexAt(int mx) {
        refresh();
        if (total() <= 0) return -1;
        double d = (mx - LEFT) * total() / (getWidth() - LEFT - RIGHT);
        int best = 0;
        for (int i = 1; i < distances.length; i++) if (Math.abs(distances[i] - d) < Math.abs(distances[best] - d)) best = i;
        return best;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        refresh();
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, getWidth(), getHeight());
        double low = Double.MAX_VALUE, high = -Double.MAX_VALUE;
        for (Point p : points) {
            if (p.ele() == null) continue;
            low = Math.min(low, p.ele());
            high = Math.max(high, p.ele());
        }
        int bottom = getHeight() - BOTTOM;
        if (total() <= 0 || low > high) {
            g.setColor(Color.GRAY);
            g.drawString(editor.active() == null ? "선을 고르면 고도 그래프가 나옵니다." : "이 선에는 고도 정보가 없습니다.", LEFT, getHeight() / 2);
            g.dispose();
            return;
        }
        double base = low, span = Math.max(10, high - low);
        if (editor.hasPoints() && editor.to() < points.size()) {
            g.setColor(new Color(0xFFF59D));
            double from = x(editor.from()), to = x(editor.to());
            g.fillRect((int) from, TOP, Math.max(2, (int) (to - from)), bottom - TOP);
        }
        Path2D path = new Path2D.Double();
        boolean first = true;
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).ele() == null) continue;
            double y = bottom - (points.get(i).ele() - base) / span * (bottom - TOP);
            if (first) path.moveTo(x(i), y);
            else path.lineTo(x(i), y);
            first = false;
        }
        g.setStroke(new BasicStroke(2));
        g.setColor(MapView.COLORS[editor.line() % MapView.COLORS.length]);
        g.draw(path);
        g.setStroke(new BasicStroke(1));
        g.setColor(Color.GRAY);
        g.drawLine(LEFT, bottom, getWidth() - RIGHT, bottom);
        g.setColor(Color.DARK_GRAY);
        g.drawString(Math.round(base + span) + " m", 6, TOP + 8);
        g.drawString(Math.round(base) + " m", 6, bottom);
        g.drawString("0", LEFT, getHeight() - 6);
        String end = String.format("%.2f km", total() / 1000);
        g.drawString(end, getWidth() - RIGHT - g.getFontMetrics().stringWidth(end), getHeight() - 6);
        int hover = editor.hover();
        if (hover >= 0 && hover < points.size()) {
            int hx = (int) x(hover);
            g.drawLine(hx, TOP, hx, bottom);
            Double ele = points.get(hover).ele();
            String text = String.format("%.2f km", distances[hover] / 1000) + (ele == null ? "" : ", " + Math.round(ele) + " m");
            g.drawString(text, Math.min(hx + 5, getWidth() - RIGHT - g.getFontMetrics().stringWidth(text)), TOP + 8);
        }
        g.dispose();
    }
}
