package com.example.gpxeditor;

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
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;

/** 지도 타일을 뒤에서 내려받아 보관한다. 파일을 받는 일 말고는 모두 화면 스레드에서 쓴다. */
final class Tiles {
    record Key(BaseMap source, int z, int x, int y) {}

    private static final String USER_AGENT = "GpxEditor/0.1 (desktop GPX editor)";
    /** OpenStreetMap 정책상 최소 7일은 다시 받지 않는다. */
    private static final Duration FRESH = Duration.ofDays(7);
    private static final Duration KEEP = Duration.ofDays(60);
    private static final Duration RETRY = Duration.ofSeconds(20);
    private static final int CACHE_SIZE = 300;

    private final Path folder;
    private final Runnable loaded;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ExecutorService workers = pool(4, "map-tile");
    /** 지도 파일은 넓은 곳을 그릴 때 타일 한 장에 수백 MB를 쓰기도 하므로 한 장씩만 그린다. */
    private final ExecutorService painter = pool(1, "map-paint");
    private final Map<Key, BufferedImage> cache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Key, BufferedImage> eldest) {
            // 지도를 여러 장 겹치면 한 화면에 필요한 타일이 많다. 보이는 것을 버리고 다시 받는 일이 없게 한다.
            return size() > Math.max(CACHE_SIZE, 2 * wanted.size());
        }
    };
    private final Set<Key> loading = new HashSet<>();
    private final Map<Key, Instant> failed = new HashMap<>();
    /** 지금 화면에 필요한 타일. 지나쳐 버린 곳은 받지 않는다. */
    private volatile Set<Key> wanted = Set.of();

    Tiles(Path folder, Runnable loaded) {
        this.folder = folder;
        this.loaded = loaded;
        workers.execute(this::deleteOldFiles);
    }

    private static ExecutorService pool(int threads, String name) {
        return Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    /** 받아 둔 타일. 없으면 null. */
    BufferedImage peek(Key key) {
        return cache.get(key);
    }

    /** 닫은 지도의 타일을 버린다. */
    void forget(BaseMap source) {
        cache.keySet().removeIf(k -> k.source() == source);
        failed.keySet().removeIf(k -> k.source() == source);
    }

    boolean hasFailures() {
        return wanted.stream().anyMatch(k -> k.source() instanceof MapSource && failed.containsKey(k));
    }

    void request(Set<Key> keys) {
        wanted = Set.copyOf(keys);
        for (Key key : keys) {
            if (cache.containsKey(key) || loading.contains(key)) continue;
            Instant failure = failed.get(key);
            if (failure != null && failure.plus(RETRY).isAfter(Instant.now())) continue;
            loading.add(key);
            (key.source() instanceof MapsforgeMap ? painter : workers).execute(() -> load(key));
        }
    }

    private void load(Key key) {
        boolean skip = !wanted.contains(key);
        BufferedImage image = null;
        if (!skip) {
            try {
                image = key.source() instanceof MapsforgeMap map ? map.render(key.z(), key.x(), key.y())
                        : ImageIO.read(new ByteArrayInputStream(bytes(key, (MapSource) key.source())));
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                // 아래에서 실패로 적는다. 메모리가 모자라도 이 타일만 건너뛴다.
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        BufferedImage result = image;
        SwingUtilities.invokeLater(() -> {
            loading.remove(key);
            if (result != null) {
                cache.put(key, result);
                failed.remove(key);
            } else if (!skip) failed.put(key, Instant.now());
            loaded.run();
        });
    }

    private byte[] bytes(Key key, MapSource source) throws IOException, InterruptedException {
        if (!source.storable) return download(key, source);
        Path file = folder.resolve(source.name()).resolve(key.z() + "-" + key.x() + "-" + key.y() + ".tile");
        boolean stored = Files.exists(file);
        if (stored && Files.getLastModifiedTime(file).toInstant().isAfter(Instant.now().minus(FRESH))) return Files.readAllBytes(file);
        byte[] body;
        try {
            body = download(key, source);
        } catch (IOException e) {
            if (stored) return Files.readAllBytes(file); // 인터넷이 안 되면 오래된 지도라도 보여 준다.
            throw e;
        }
        try {
            Files.createDirectories(file.getParent());
            Path temp = Files.createTempFile(file.getParent(), "download", ".tmp");
            Files.write(temp, body);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // 보관하지 못해도 지도는 볼 수 있다.
        }
        return body;
    }

    private byte[] download(Key key, MapSource source) throws IOException, InterruptedException {
        String url = source.url.replace("{z}", "" + key.z()).replace("{x}", "" + key.x()).replace("{y}", "" + key.y());
        HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("User-Agent", USER_AGENT).build(), HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IOException("지도 서버 응답 " + response.statusCode());
        return response.body();
    }

    private void deleteOldFiles() {
        Instant limit = Instant.now().minus(KEEP);
        for (MapSource source : MapSource.values()) {
            Path dir = folder.resolve(source.name());
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : files.toList()) {
                    if (Files.getLastModifiedTime(file).toInstant().isBefore(limit)) Files.deleteIfExists(file);
                }
            } catch (IOException e) {
                // 다음 실행 때 다시 정리한다.
            }
        }
    }
}
