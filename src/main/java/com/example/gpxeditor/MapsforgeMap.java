package com.example.gpxeditor;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.mapsforge.core.graphics.TileBitmap;
import org.mapsforge.core.model.BoundingBox;
import org.mapsforge.core.model.Rectangle;
import org.mapsforge.core.model.Tag;
import org.mapsforge.core.model.Tile;
import org.mapsforge.map.awt.graphics.AwtGraphicFactory;
import org.mapsforge.map.layer.labels.MapDataStoreLabelStore;
import org.mapsforge.map.layer.renderer.DatabaseRenderer;
import org.mapsforge.map.layer.renderer.RendererJob;
import org.mapsforge.map.reader.MapFile;

/** PC에 있는 Mapsforge 벡터 지도(.map). 인터넷 없이 타일을 직접 그린다. 테마를 바꾸려면 새로 만든다. */
final class MapsforgeMap implements BaseMap {
    static final int TILE = 256;

    final Path path;
    private final MapFile file;
    private final BoundingBox bounds;
    private final MapTheme theme;
    private final DatabaseRenderer renderer;

    MapsforgeMap(Path path, MapTheme theme) throws IOException {
        this.theme = theme;
        this.path = path.toAbsolutePath().normalize();
        try {
            file = new MapFile(this.path.toFile(), "ko");
        } catch (RuntimeException e) {
            throw new IOException("Mapsforge 지도가 아니거나 파일이 손상되었습니다.\n" + e.getMessage(), e);
        }
        bounds = file.boundingBox();
        // 옆 타일의 글까지 함께 살펴, 어느 타일을 먼저 그려도 경계에서 글이 잘리지 않게 한다.
        renderer = new DatabaseRenderer(file, AwtGraphicFactory.INSTANCE, null,
                new MapDataStoreLabelStore(file, theme.future, 1, theme.display, AwtGraphicFactory.INSTANCE), true, false, null);
    }

    @Override
    public String label() {
        return path.getFileName().toString();
    }

    @Override
    public String credit() {
        return label() + " (© OpenStreetMap 기여자, Mapsforge)";
    }

    @Override
    public int maxZoom() {
        return 20;
    }

    @Override
    public boolean covers(int z, int x, int y) {
        return new Tile(x, y, (byte) z, TILE).getBoundingBox().intersects(bounds);
    }

    /** 지도 범위의 두 모서리 {{위도, 경도}, {위도, 경도}}. */
    List<double[]> corners() {
        return List.of(new double[] {bounds.minLatitude, bounds.minLongitude}, new double[] {bounds.maxLatitude, bounds.maxLongitude});
    }

    /** 지도 범위 밖은 비워 두어 아래 지도가 보이게 한다. */
    BufferedImage render(int z, int x, int y) throws IOException {
        Tile tile = new Tile(x, y, (byte) z, TILE);
        TileBitmap bitmap = renderer.executeJob(new RendererJob(tile, file, theme.future, theme.display, 1, false, false));
        if (bitmap == null) throw new IOException("타일을 그리지 못했습니다.");
        BufferedImage result = new BufferedImage(TILE, TILE, BufferedImage.TYPE_INT_ARGB);
        Rectangle inside = bounds.getPositionRelativeToTile(tile);
        Graphics2D g = result.createGraphics();
        int left = (int) Math.max(0, inside.left), top = (int) Math.max(0, inside.top);
        g.clipRect(left, top, (int) Math.ceil(Math.min(TILE, inside.right)) - left, (int) Math.ceil(Math.min(TILE, inside.bottom)) - top);
        g.drawImage(AwtGraphicFactory.getBitmap(bitmap), 0, 0, null);
        g.dispose();
        return result;
    }

    /** 지도에 들어 있는 선과 면의 태그. 많이 나오는 순서다. */
    List<Tag> tags() {
        return List.of(file.getMapFileInfo().wayTags);
    }

    void close() {
        file.close();
    }
}
