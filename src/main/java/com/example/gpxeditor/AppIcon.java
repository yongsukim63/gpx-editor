package com.example.gpxeditor;

import static com.example.gpxeditor.Symbol.shape;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.stream.Stream;

/** 창과 실행 파일의 아이콘. 산을 넘어가는 트랙을 그린다. src/main/package의 ico도 이 그림이다. */
final class AppIcon {
    private AppIcon() {}

    static List<Image> images() {
        return Stream.of(16, 20, 24, 32, 48, 64, 128, 256).<Image>map(AppIcon::image).toList();
    }

    static BufferedImage image(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 64.0, size / 64.0);
        RoundRectangle2D card = new RoundRectangle2D.Double(2, 2, 60, 60, 14, 14);
        g.setColor(new Color(0xE3F2E8));
        g.fill(card);
        g.clip(card);
        g.setColor(new Color(0x8CC7A1));
        g.fill(shape(true, 22, 62, 45, 18, 70, 62));
        g.setColor(new Color(0x388E5A));
        g.fill(shape(true, -6, 62, 23, 24, 48, 62));
        g.setClip(null);
        // 작은 크기에서도 보이도록 선을 굵게 그린다.
        float width = size < 32 ? 7 : 5;
        Path2D track = new Path2D.Double();
        track.moveTo(12, 50);
        track.curveTo(20, 34, 28, 54, 36, 40);
        track.curveTo(42, 29, 46, 32, 51, 16);
        g.setStroke(new BasicStroke(width + 4, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(Color.WHITE);
        g.draw(track);
        g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(0xD32F2F));
        g.draw(track);
        for (double[] end : new double[][] {{12, 50}, {51, 16}}) {
            g.setColor(new Color(0xD32F2F));
            g.fill(new Ellipse2D.Double(end[0] - 7, end[1] - 7, 14, 14));
            g.setColor(Color.WHITE);
            g.fill(new Ellipse2D.Double(end[0] - 3.5, end[1] - 3.5, 7, 7));
        }
        g.dispose();
        return image;
    }
}
