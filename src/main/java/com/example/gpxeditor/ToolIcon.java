package com.example.gpxeditor;

import static com.example.gpxeditor.Symbol.shape;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import javax.swing.Icon;

/** 도구 막대 아이콘. 어느 배율에서도 또렷하도록 24x24 칸에 바로 그린다. */
enum ToolIcon implements Icon {
    OPEN, ADD, SAVE, UNDO, REDO, CUT, COPY, PASTE, PASTE_END, DELETE, STYLE, ALL, ZOOM_IN, ZOOM_OUT,
    HAND, ARROW, MAGNIFIER, LINE, ROUTE, FREEHAND, JOIN, WAYPOINT;

    private static final Color INK = new Color(0x37474F), BLUE = new Color(0x1976D2), RED = new Color(0xD32F2F),
            GREEN = new Color(0x388E3C), YELLOW = new Color(0xFFCA28), PAPER = Color.WHITE;

    @Override
    public int getIconWidth() {
        return 24;
    }

    @Override
    public int getIconHeight() {
        return 24;
    }

    @Override
    public void paintIcon(Component c, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.translate(x, y);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        if (c != null && !c.isEnabled()) g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.3f));
        g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        switch (this) {
            case OPEN -> folder(g);
            case ADD -> {
                folder(g);
                plus(g, 18, 17);
            }
            case SAVE -> {
                both(g, shape(true, 4, 4, 17, 4, 20, 7, 20, 20, 4, 20), BLUE);
                both(g, new Rectangle2D.Double(8, 4, 8, 5), PAPER);
                both(g, new Rectangle2D.Double(7, 12, 10, 8), PAPER);
            }
            case UNDO -> turn(g);
            case REDO -> {
                g.translate(24, 0);
                g.scale(-1, 1);
                turn(g);
            }
            case CUT -> {
                g.setColor(INK);
                g.draw(shape(false, 7, 3, 15, 16));
                g.draw(shape(false, 17, 3, 9, 16));
                g.setColor(RED);
                g.draw(new Ellipse2D.Double(4, 15, 6, 6));
                g.draw(new Ellipse2D.Double(14, 15, 6, 6));
            }
            case COPY -> {
                both(g, new Rectangle2D.Double(4, 3, 11, 14), PAPER);
                both(g, new Rectangle2D.Double(9, 7, 11, 14), PAPER);
                g.setColor(RED);
                g.draw(shape(false, 11, 18, 14, 13, 16, 15, 18, 10));
            }
            case PASTE -> clipboard(g);
            case PASTE_END -> {
                clipboard(g);
                g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(GREEN);
                g.draw(shape(false, 12, 18, 21, 18));
                g.draw(shape(false, 18, 15, 21, 18, 18, 21));
            }
            case DELETE -> {
                g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(RED);
                g.draw(shape(false, 6, 6, 18, 18));
                g.draw(shape(false, 18, 6, 6, 18));
            }
            case STYLE -> {
                g.setStroke(new BasicStroke(3, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
                g.setColor(RED);
                g.draw(shape(false, 3, 6, 21, 6));
                g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[] {4, 3}, 0));
                g.setColor(BLUE);
                g.draw(shape(false, 3, 12, 21, 12));
                g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1, new float[] {0.1f, 4}, 0));
                g.setColor(GREEN);
                g.draw(shape(false, 4, 18, 21, 18));
            }
            case ALL -> {
                g.setColor(INK);
                for (int i = 0; i < 4; i++) {
                    g.draw(shape(false, 4, 9, 4, 4, 9, 4));
                    g.rotate(Math.PI / 2, 12, 12);
                }
                g.setColor(RED);
                g.draw(shape(false, 7, 16, 10, 10, 14, 14, 17, 8));
            }
            case ZOOM_IN, ZOOM_OUT -> {
                lens(g);
                g.setColor(BLUE);
                g.draw(shape(false, 7, 10, 13, 10));
                if (this == ZOOM_IN) g.draw(shape(false, 10, 7, 10, 13));
            }
            case MAGNIFIER -> {
                g.setColor(BLUE);
                g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[] {3, 2}, 0));
                g.draw(new Rectangle2D.Double(2, 2, 20, 20));
                g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.translate(4, 4);
                g.scale(0.72, 0.72);
                lens(g);
            }
            case HAND -> {
                both(g, new Ellipse2D.Double(9.5, 9.5, 5, 5), YELLOW);
                g.setColor(INK);
                for (int i = 0; i < 4; i++) {
                    g.draw(shape(false, 12, 9, 12, 3));
                    g.draw(shape(false, 9.5, 5.5, 12, 3, 14.5, 5.5));
                    g.rotate(Math.PI / 2, 12, 12);
                }
            }
            case ARROW -> both(g, shape(true, 6, 3, 6, 18, 10, 14.5, 12.5, 20.5, 15, 19.5, 12.5, 13.5, 17.5, 13), PAPER);
            case LINE -> {
                g.setColor(RED);
                g.draw(shape(false, 4, 19, 9, 8, 15, 15, 20, 5));
                for (double[] p : new double[][] {{4, 19}, {9, 8}, {15, 15}, {20, 5}}) both(g, new Rectangle2D.Double(p[0] - 2, p[1] - 2, 4, 4), PAPER);
            }
            case ROUTE -> {
                Path2D road = new Path2D.Double();
                road.moveTo(5, 19);
                road.curveTo(22, 19, 2, 7, 19, 5);
                g.setStroke(new BasicStroke(6, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(new Color(0x90A4AE));
                g.draw(road);
                g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(RED);
                g.draw(road);
                g.setStroke(new BasicStroke(1.4f));
                both(g, new Ellipse2D.Double(2.5, 16.5, 5, 5), PAPER);
                both(g, new Ellipse2D.Double(16.5, 2.5, 5, 5), PAPER);
            }
            case FREEHAND -> {
                g.setColor(RED);
                Path2D path = new Path2D.Double();
                path.moveTo(3, 20);
                path.curveTo(6, 12, 9, 24, 12, 17);
                g.draw(path);
                both(g, shape(true, 11, 18, 12, 14, 19, 4, 22, 6.5, 15, 16.5), YELLOW);
            }
            case JOIN -> {
                g.setColor(BLUE);
                g.draw(shape(false, 2, 19, 6, 12));
                g.draw(shape(false, 18, 12, 22, 5));
                g.setColor(RED);
                g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1, new float[] {2.5f, 2}, 0));
                g.draw(shape(false, 8, 12, 16, 12));
                g.setStroke(new BasicStroke(1.6f));
                both(g, new Ellipse2D.Double(4, 9.5, 5, 5), PAPER);
                both(g, new Ellipse2D.Double(15, 9.5, 5, 5), PAPER);
            }
            case WAYPOINT -> {
                g.setColor(INK);
                g.draw(shape(false, 7, 21, 7, 3));
                both(g, shape(true, 7, 4, 18, 8, 7, 12), RED);
                plus(g, 17, 18);
            }
        }
        g.dispose();
    }

    private static void both(Graphics2D g, java.awt.Shape shape, Color fill) {
        g.setColor(fill);
        g.fill(shape);
        g.setColor(INK);
        g.draw(shape);
    }

    private static void folder(Graphics2D g) {
        both(g, shape(true, 3, 19, 3, 5, 9, 5, 11, 8, 20, 8, 20, 19), YELLOW);
        both(g, shape(true, 3, 19, 6, 11, 22, 11, 20, 19), new Color(0xFFE082));
    }

    private static void plus(Graphics2D g, double x, double y) {
        g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(GREEN);
        g.draw(shape(false, x - 4, y, x + 4, y));
        g.draw(shape(false, x, y - 4, x, y + 4));
    }

    private static void turn(Graphics2D g) {
        g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(BLUE);
        g.draw(new Arc2D.Double(6, 8, 13, 11, 90, -180, Arc2D.OPEN));
        g.draw(shape(false, 12.5, 8, 4, 8));
        g.draw(shape(false, 8, 4, 4, 8, 8, 12));
        g.draw(shape(false, 12.5, 19, 8, 19));
    }

    private static void clipboard(Graphics2D g) {
        both(g, new Rectangle2D.Double(4, 5, 14, 16), new Color(0xBCAAA4));
        both(g, new Rectangle2D.Double(6.5, 8, 9, 11), PAPER);
        both(g, new Rectangle2D.Double(8, 3, 6, 4), YELLOW);
    }

    private static void lens(Graphics2D g) {
        g.setColor(INK);
        g.draw(new Ellipse2D.Double(3, 3, 14, 14));
        g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(shape(false, 16, 16, 21, 21));
        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
    }
}
