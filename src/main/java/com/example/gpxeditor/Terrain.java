package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Point;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntConsumer;
import javax.imageio.ImageIO;

/**
 * 지형 자료에서 좌표의 고도를 읽는다. AWS에 공개된 Terrain Tiles를 쓰며, 점의 좌표가 아니라 그 점이 든 네모난 지역의 자료를 받는다.
 * 자료의 간격은 30m쯤이라(대부분 SRTM) 뾰족한 봉우리는 실제보다 낮게 나온다.
 */
final class Terrain {
    static final String CREDIT = "Mapzen Terrain Tiles (SRTM 등)";
    private static final String URL = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/%d/%d/%d.png";
    private static final int SIZE = 256;
    /** 이보다 크게 보아도 원래 자료가 더 자세하지 않다. */
    static final int ZOOM = 13;
    /** 한 번에 받는 자료의 한도. 넘으면 덜 자세한 자료를 쓴다. */
    private static final int MAX_TILES = 300;

    record Tile(int z, int x, int y) {}

    interface Source {
        byte[] png(Tile tile) throws IOException, InterruptedException;
    }

    /** 타일 안에서 몇 번째 칸인지까지 나타낸 자리. 칸의 가운데가 정수다. */
    private record Spot(double x, double y) {}

    private Terrain() {}

    private static Spot spot(Point p, int zoom) {
        double world = SIZE * Math.pow(2, zoom);
        double lat = Math.toRadians(Math.max(-85, Math.min(85, p.lat())));
        double x = (p.lon() + 180) / 360 * world - 0.5;
        double y = (1 - Math.log(Math.tan(lat) + 1 / Math.cos(lat)) / Math.PI) / 2 * world - 0.5;
        return new Spot(x, y);
    }

    private static Tile tile(long x, long y, int zoom) {
        int count = 1 << zoom;
        return new Tile(zoom, (int) Math.floorMod(Math.floorDiv(x, SIZE), (long) count), (int) Math.max(0, Math.min(count - 1, Math.floorDiv(y, SIZE))));
    }

    static Set<Tile> tiles(List<Point> points, int zoom) {
        Set<Tile> tiles = new LinkedHashSet<>();
        for (Point p : points) {
            Spot s = spot(p, zoom);
            long x = (long) Math.floor(s.x), y = (long) Math.floor(s.y);
            for (int i = 0; i < 4; i++) tiles.add(tile(x + i % 2, y + i / 2, zoom));
        }
        return tiles;
    }

    /** 가장 자세하면서 너무 많이 받지 않는 단계. */
    static int zoom(List<Point> points) {
        int zoom = ZOOM;
        while (zoom > 5 && tiles(points, zoom).size() > MAX_TILES) zoom--;
        return zoom;
    }

    /** 점마다의 고도(m, 소수 첫째 자리까지). progress에는 받은 비율(0~100)을 알린다. 스레드를 중단하면 그만둔다. */
    static List<Double> elevations(List<Point> points, int zoom, Source source, IntConsumer progress) throws IOException, InterruptedException {
        List<Tile> tiles = new ArrayList<>(tiles(points, zoom));
        Map<Tile, float[]> heights = new HashMap<>();
        ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "terrain");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<float[]>> loading = new ArrayList<>();
            for (Tile t : tiles) loading.add(workers.submit(() -> decode(source.png(t))));
            for (int i = 0; i < tiles.size(); i++) {
                heights.put(tiles.get(i), loading.get(i).get());
                progress.accept((i + 1) * 100 / tiles.size());
            }
        } catch (ExecutionException e) {
            throw e.getCause() instanceof IOException io ? io : new IOException("지형 자료를 읽지 못했습니다.", e.getCause());
        } finally {
            workers.shutdownNow();
        }
        List<Double> result = new ArrayList<>();
        for (Point p : points) {
            Spot s = spot(p, zoom);
            long x = (long) Math.floor(s.x), y = (long) Math.floor(s.y);
            double a = s.x - x, b = s.y - y;
            double top = height(heights, x, y, zoom) * (1 - a) + height(heights, x + 1, y, zoom) * a;
            double bottom = height(heights, x, y + 1, zoom) * (1 - a) + height(heights, x + 1, y + 1, zoom) * a;
            result.add(Math.round((top * (1 - b) + bottom * b) * 10) / 10.0);
        }
        return result;
    }

    private static double height(Map<Tile, float[]> heights, long x, long y, int zoom) {
        return heights.get(tile(x, y, zoom))[Math.floorMod(y, SIZE) * SIZE + Math.floorMod(x, SIZE)];
    }

    /** 빨강 * 256 + 초록 + 파랑 / 256 - 32768 이 고도(m)다. */
    private static float[] decode(byte[] png) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        if (image == null || image.getWidth() != SIZE || image.getHeight() != SIZE) throw new IOException("지형 자료의 형식이 다릅니다.");
        float[] result = new float[SIZE * SIZE];
        int[] rgb = image.getRGB(0, 0, SIZE, SIZE, null, 0, SIZE);
        for (int i = 0; i < rgb.length; i++) result[i] = (rgb[i] >> 8 & 0xFFFF) + (rgb[i] & 0xFF) / 256f - 32768;
        return result;
    }

    /** 받은 자료를 folder에 보관하고 다음부터는 그것을 쓴다. 땅의 높이는 바뀌지 않으므로 다시 받지 않는다. */
    static Source online(Path folder) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        return t -> {
            Path file = folder.resolve(t.z + "-" + t.x + "-" + t.y + ".png");
            if (Files.exists(file)) return Files.readAllBytes(file);
            HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(URI.create(String.format(URL, t.z, t.x, t.y)))
                    .timeout(Duration.ofSeconds(30)).header("User-Agent", "GpxEditor/0.1 (desktop GPX editor)").build(), HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() != 200) throw new IOException("지형 자료 서버 응답 " + response.statusCode());
            decode(response.body()); // 망가진 자료는 보관하지 않는다.
            try {
                Files.createDirectories(folder);
                Path temp = Files.createTempFile(folder, "download", ".tmp");
                Files.write(temp, response.body());
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                // 보관하지 못해도 고도는 넣을 수 있다.
            }
            return response.body();
        };
    }
}
