package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** BRouter 서버에 물어 길을 따라 두 점을 잇는다. 두 점의 좌표가 서버로 전해진다. */
final class BRouter {
    static final String PUBLIC = "https://brouter.de/brouter";

    enum Profile {
        HIKING("걷기, 등산", "hiking-mountain"), TREKKING("자전거", "trekking"), ROAD("로드 자전거", "fastbike"),
        MTB("산악 자전거", "mtb"), SHORTEST("최단 거리", "shortest");

        final String label;
        final String id;

        Profile(String label, String id) {
            this.label = label;
            this.id = id;
        }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    private static final double MAX_OFF_ROAD = 500;

    private BRouter() {}

    static URI uri(String server, Profile profile, Point from, Point to) {
        return URI.create(String.format(Locale.ROOT, "%s?lonlats=%.6f,%.6f%%7C%.6f,%.6f&profile=%s&alternativeidx=0&format=gpx",
                server, from.lon(), from.lat(), to.lon(), to.lat(), profile.id));
    }

    static CompletableFuture<List<Point>> route(String server, Profile profile, Point from, Point to) {
        HttpRequest request = HttpRequest.newBuilder(uri(server, profile, from, to)).timeout(Duration.ofSeconds(60))
                .header("User-Agent", "GpxEditor/0.1 (desktop GPX editor)").build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).thenApply(r -> {
            try {
                return checked(points(r.statusCode(), r.body()), from, to);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
    }

    /** 서버는 길이 없는 곳을 눌러도 아주 먼 길로 끌어다 잇는다. 누른 곳에서 너무 멀면 잘못된 길로 본다. */
    static List<Point> checked(List<Point> route, Point from, Point to) throws IOException {
        double off = Math.max(from.metersTo(route.get(0)), to.metersTo(route.get(route.size() - 1)));
        if (off > MAX_OFF_ROAD) throw new IOException(String.format("누른 곳 가까이에 지나갈 길이 없습니다. 가장 가까운 길이 %.1f km 떨어져 있습니다.", off / 1000));
        return route;
    }

    /** 서버가 준 길의 좌표와 고도. 길을 못 찾으면 서버는 GPX 대신 까닭을 글로 보낸다. */
    static List<Point> points(int status, byte[] body) throws IOException {
        String text = new String(body, StandardCharsets.UTF_8).strip();
        if (text.contains("watchdog")) throw new IOException("BRouter 서버가 계산을 중단했습니다. 두 곳이 너무 멀거나 서버가 붐비는 경우입니다.");
        if (status != 200 || !text.startsWith("<")) throw new IOException("서버 응답 " + status + ": " + text.substring(0, Math.min(200, text.length())));
        List<Point> points = new ArrayList<>();
        for (Line line : GpxFile.parse(body).lines()) {
            for (Point p : line.points()) points.add(new Point(p.lat(), p.lon(), p.ele(), null, null));
        }
        if (points.size() < 2) throw new IOException("두 곳을 잇는 길이 없습니다.");
        return points;
    }
}
