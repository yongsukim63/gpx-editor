package com.example.gpxeditor;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import org.mapsforge.map.awt.graphics.AwtGraphicFactory;
import org.mapsforge.map.model.DisplayModel;
import org.mapsforge.map.model.FixedTileSizeDisplayModel;
import org.mapsforge.map.rendertheme.ExternalRenderTheme;
import org.mapsforge.map.rendertheme.XmlRenderTheme;
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleLayer;
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleMenu;
import org.mapsforge.map.rendertheme.ZipRenderTheme;
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes;
import org.mapsforge.map.rendertheme.rule.RenderThemeFuture;

/** Mapsforge 지도를 그리는 테마. 앱에 든 기본 테마이거나, 가져온 .xml 또는 .zip 파일이다. */
final class MapTheme {
    /** 테마 그림의 글꼴을 못 찾는다는 경고가 수천 줄씩 나와 심각한 것만 남긴다. 참조를 놓으면 설정이 사라진다. */
    private static final Logger SVG = Logger.getLogger("com.kitfox.svg");

    static {
        SVG.setLevel(Level.SEVERE);
    }

    /** 테마가 내놓은 선택지. on은 지금 켜져 있는지. */
    record Choice(String id, String title, boolean on) {}

    /** 가져온 파일. 기본 테마이면 null. */
    final Path file;
    /** zip 안에서 쓰는 테마의 이름. zip이 아니면 빈 글. */
    final String entry;
    final DisplayModel display = new FixedTileSizeDisplayModel(MapsforgeMap.TILE);
    final RenderThemeFuture future;
    private XmlRenderThemeStyleMenu menu;
    private String style;
    private final Set<String> overlays = new LinkedHashSet<>();

    private MapTheme(Path file, String entry, XmlRenderTheme theme, String wantedStyle, Set<String> wantedOverlays) throws IOException {
        this.file = file;
        this.entry = entry;
        if (file != null) theme.setMenuCallback(m -> choose(m, wantedStyle, wantedOverlays));
        future = new RenderThemeFuture(AwtGraphicFactory.INSTANCE, theme, display);
        // 잘못된 파일이면 지도를 그릴 때가 아니라 여기서 알 수 있게 바로 읽는다.
        future.run();
        try {
            if (future.get() == null) throw new IOException("테마를 읽지 못했습니다.");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause().getCause() == null ? e.getCause() : e.getCause().getCause();
            throw new IOException("Mapsforge 테마가 아니거나 파일이 손상되었습니다.\n" + cause.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    static MapTheme builtIn() {
        try {
            return new MapTheme(null, "", MapsforgeThemes.DEFAULT, "", null);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 파일에 든 테마의 이름들. zip이 아니면 빈 글 하나. */
    static List<String> entries(Path file) throws IOException {
        if (!isZip(file)) return List.of("");
        List<String> result = new ArrayList<>();
        unzip(file).forEach((name, bytes) -> {
            if (name.toLowerCase().endsWith(".xml") && new String(bytes, StandardCharsets.UTF_8).contains("<rendertheme")) result.add(name);
        });
        if (result.isEmpty()) throw new IOException("압축 파일 안에 Mapsforge 테마(.xml)가 없습니다.");
        result.sort(String.CASE_INSENSITIVE_ORDER);
        return result;
    }

    /** style이 테마에 없는 이름이면 테마가 정한 것을, overlays가 null이면 그 스타일의 기본 항목을 쓴다. */
    static MapTheme load(Path file, String entry, String style, Set<String> overlays) throws IOException {
        Path full = file.toAbsolutePath().normalize();
        if (!isZip(full)) return new MapTheme(full, "", new ExternalRenderTheme(full.toFile()), style, overlays);
        Map<String, byte[]> files = unzip(full);
        if (!files.containsKey(entry)) throw new IOException("압축 파일 안에 테마가 없습니다: " + entry);
        XmlRenderTheme theme = new ZipRenderTheme(entry, (folder, source) -> {
            byte[] bytes = files.get(resolve(folder == null ? "" : folder, source));
            return bytes == null ? null : new ByteArrayInputStream(bytes);
        });
        return new MapTheme(full, entry, theme, style, overlays);
    }

    private static String resolve(String folder, String source) {
        String path = source.startsWith("file:") ? source.substring(5) : source;
        return Path.of(folder + "/" + path).normalize().toString().replace(File.separatorChar, '/').replaceFirst("^/+", "");
    }

    private static boolean isZip(Path file) {
        return file.toString().toLowerCase().endsWith(".zip");
    }

    private static Map<String, byte[]> unzip(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IOException("파일이 없습니다: " + file);
        try {
            return unzip(file, StandardCharsets.UTF_8);
        } catch (ZipException | IllegalArgumentException e) {
            return unzip(file, Charset.forName("MS949")); // 한글 Windows에서 만든 압축 파일
        }
    }

    private static Map<String, byte[]> unzip(Path file, Charset names) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        try (ZipFile zip = new ZipFile(file.toFile(), names)) {
            for (ZipEntry e : Collections.list(zip.entries())) {
                if (e.isDirectory()) continue;
                try (InputStream in = zip.getInputStream(e)) {
                    files.put(e.getName().replace('\\', '/').replaceFirst("^/+", ""), in.readAllBytes());
                }
            }
        }
        return files;
    }

    /** 테마의 항목 가운데 그릴 것을 정한다. */
    private Set<String> choose(XmlRenderThemeStyleMenu m, String wantedStyle, Set<String> wantedOverlays) {
        XmlRenderThemeStyleLayer layer = m.getLayer(wantedStyle);
        if (layer == null) layer = m.getLayer(m.getDefaultValue());
        if (layer == null) return null; // 모두 그린다.
        menu = m;
        style = layer.getId();
        Set<String> categories = new LinkedHashSet<>(layer.getCategories());
        for (XmlRenderThemeStyleLayer o : layer.getOverlays()) {
            if (wantedOverlays == null ? !o.isEnabled() : !wantedOverlays.contains(o.getId())) continue;
            overlays.add(o.getId());
            categories.addAll(o.getCategories());
        }
        return categories;
    }

    String label() {
        return file == null ? "기본 테마" : file.getFileName() + (entry.isEmpty() ? "" : " - " + entry);
    }

    /** 고른 스타일. 테마에 스타일이 없으면 빈 글. */
    String style() {
        return style == null ? "" : style;
    }

    List<Choice> styles() {
        List<Choice> result = new ArrayList<>();
        if (menu != null) for (XmlRenderThemeStyleLayer l : menu.getLayers().values()) if (l.isVisible()) result.add(choice(l, l.getId().equals(style)));
        return result;
    }

    List<Choice> overlays() {
        List<Choice> result = new ArrayList<>();
        if (menu != null) for (XmlRenderThemeStyleLayer l : menu.getLayer(style).getOverlays()) result.add(choice(l, overlays.contains(l.getId())));
        return result;
    }

    private static Choice choice(XmlRenderThemeStyleLayer layer, boolean on) {
        String title = layer.getTitles().get("ko");
        if (title == null) title = layer.getTitles().get("en");
        if (title == null) title = layer.getTitle("en");
        return new Choice(layer.getId(), title == null ? layer.getId() : title, on);
    }
}
