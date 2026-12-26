package com.example.gpxeditor;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;

/** 지점 아이콘. name은 GPX의 sym에 적는 이름으로, Garmin 기기가 쓰는 이름을 따른다. */
enum Symbol {
    FLAG("깃발", "Flag, Blue", 0x1565C0), SUMMIT("정상", "Summit", 0x2E7D32), TRAILHEAD("들머리", "Trail Head", 0x6D4C41),
    PARKING("주차장", "Parking Area", 0x1976D2), CAMP("야영장", "Campground", 0x558B2F), WATER("물", "Drinking Water", 0x0288D1),
    FOOD("식당", "Restaurant", 0xD84315), LODGE("숙소", "Lodging", 0x6A1B9A), TOILET("화장실", "Restroom", 0x455A64),
    CAMERA("전망, 사진", "Scenic Area", 0x00838F), DANGER("위험", "Danger Area", 0xC62828);

    static final int RADIUS = 11;

    final String label, sym;
    private final Color color;

    Symbol(String label, String sym, int color) {
        this.label = label;
        this.sym = sym;
        this.color = new Color(color);
    }

    /** 모르는 이름이면 null. */
    static Symbol of(String sym) {
        for (Symbol s : values()) if (s.sym.equalsIgnoreCase(sym)) return s;
        return sym.startsWith("Flag") ? FLAG : null;
    }

    /** (x, y)를 가운데로 그린다. */
    static void paint(Graphics2D g, Symbol symbol, double x, double y) {
        if (symbol == null) {
            circle(g, x, y, 6, new Color(0xFFB300), Color.BLACK);
            return;
        }
        circle(g, x, y, RADIUS, symbol.color, Color.WHITE);
        Graphics2D h = (Graphics2D) g.create();
        h.translate(x, y);
        h.setColor(Color.WHITE);
        h.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        switch (symbol) {
            case FLAG -> {
                h.draw(shape(false, -3, 6, -3, -6));
                h.fill(shape(true, -3, -6, 5, -3, -3, 0));
            }
            case SUMMIT -> h.fill(shape(true, -7, 5, -2, -4, 1, 1, 3, -2, 7, 5));
            case TRAILHEAD -> {
                h.draw(shape(false, 0, 7, 0, -6));
                h.fill(shape(true, -5, -5, 3, -5, 6, -2.5, 3, 0, -5, 0));
            }
            case CAMP -> {
                h.draw(shape(true, -6, 5, 0, -5, 6, 5));
                h.fill(shape(true, -2, 5, 0, 0, 2, 5));
            }
            case WATER -> {
                Path2D drop = new Path2D.Double();
                drop.moveTo(0, -7);
                drop.curveTo(2, -3, 5, 0, 5, 2);
                drop.curveTo(5, 8, -5, 8, -5, 2);
                drop.curveTo(-5, 0, -2, -3, 0, -7);
                h.fill(drop);
            }
            case FOOD -> {
                h.draw(shape(false, -3, 6, -3, -6));
                h.draw(shape(false, -5, -6, -5, -2, -1, -2, -1, -6));
                h.fill(shape(true, 2, -6, 5, -4, 5, 1, 3.5, 1, 3.5, 6, 2, 6));
            }
            case LODGE -> h.fill(shape(true, 0, -6, 7, 0, 5, 0, 5, 5, 1.5, 5, 1.5, 1, -1.5, 1, -1.5, 5, -5, 5, -5, 0, -7, 0));
            case CAMERA -> {
                h.fill(shape(true, -7, -3, -3, -3, -2, -5, 2, -5, 3, -3, 7, -3, 7, 5, -7, 5));
                circle(h, 0, 1, 2.4, symbol.color, symbol.color);
            }
            case PARKING -> text(h, "P");
            case TOILET -> text(h, "WC");
            case DANGER -> text(h, "!");
        }
        h.dispose();
    }

    private static void text(Graphics2D g, String text) {
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, text.length() > 1 ? 10 : 15));
        FontMetrics m = g.getFontMetrics();
        g.drawString(text, -m.stringWidth(text) / 2f, (m.getAscent() - m.getDescent()) / 2f);
    }

    static Path2D shape(boolean closed, double... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        if (closed) path.closePath();
        return path;
    }

    static void circle(Graphics2D g, double x, double y, double r, Color fill, Color border) {
        Ellipse2D circle = new Ellipse2D.Double(x - r, y - r, 2 * r, 2 * r);
        g.setColor(fill);
        g.fill(circle);
        g.setStroke(new BasicStroke(1.5f));
        g.setColor(border);
        g.draw(circle);
    }
}
