package com.example.gpxeditor;

import static org.junit.jupiter.api.Assertions.*;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Dash;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Style;
import com.example.gpxeditor.Gpx.Waypoint;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GpxEditorTest {
    private static final String SAMPLE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx xmlns="http://www.topografix.com/GPX/1/1" xmlns:t="http://www.garmin.com/xmlschemas/TrackPointExtension/v1" version="1.1" creator="Watch">
              <metadata><name>산행</name><bounds minlat="1" minlon="1" maxlat="2" maxlon="2"/></metadata>
              <wpt lat="37.5" lon="127.0"><ele>100</ele><name>정상</name><sym>Summit</sym></wpt>
              <trk><name>트랙</name><type>hiking</type>
                <trkseg>
                  <trkpt lat="37.000" lon="127.000"><ele>10.50</ele><time>2026-01-01T00:00:00Z</time><extensions><t:TrackPointExtension><t:hr>101</t:hr></t:TrackPointExtension></extensions></trkpt>
                  <trkpt lat="37.001" lon="127.000"><ele>20</ele><time>2026-01-01T00:01:00Z</time><extensions><t:TrackPointExtension><t:hr>102</t:hr></t:TrackPointExtension></extensions></trkpt>
                  <trkpt lat="37.002" lon="127.000"><ele>30</ele><time>2026-01-01T00:03:00Z</time></trkpt>
                </trkseg>
                <trkseg>
                  <trkpt lat="37.010" lon="127.000"/>
                  <trkpt lat="37.011" lon="127.000"/>
                </trkseg>
              </trk>
              <extensions><t:keep>1</t:keep></extensions>
            </gpx>""";

    private static Gpx sample() throws IOException {
        return GpxFile.parse(SAMPLE.getBytes(StandardCharsets.UTF_8));
    }

    private static String xml(Gpx gpx) throws IOException {
        return new String(GpxFile.format(gpx), StandardCharsets.UTF_8);
    }

    @Test
    void keepsWhatIsNotEdited() throws IOException {
        String out = xml(sample());
        for (String part : List.of("<t:hr>101</t:hr>", "<ele>10.50</ele>", "<sym>Summit</sym>", "<type>hiking</type>", "<t:keep>1</t:keep>",
                "lat=\"37.000\"", "creator=\"Watch\"", "<name>산행</name>")) assertTrue(out.contains(part), part);
        assertFalse(out.contains("bounds"));
        Gpx again = GpxFile.parse(out.getBytes(StandardCharsets.UTF_8));
        assertEquals(2, again.lines().get(0).segments().size());
        assertEquals(5, again.lines().get(0).size());
    }

    @Test
    void gapBetweenSegmentsIsNotDistance() throws IOException {
        assertEquals(333.6, sample().lines().get(0).meters(), 0.5);
    }

    @Test
    void moveKeepsOtherValues() throws IOException {
        Gpx gpx = sample();
        Line line = Edits.move(gpx.lines().get(0), 4, 37.5, 127.5);
        assertEquals(37.5, line.points().get(4).lat());
        assertEquals(37.010, line.points().get(3).lat());
        String out = xml(Edits.setLine(gpx, 0, Edits.move(gpx.lines().get(0), 1, 37.5, 127.5)));
        assertTrue(out.contains("lat=\"37.5000000\"") && out.contains("<t:hr>102</t:hr>"));
    }

    @Test
    void insertGuessesElevationAndTime() throws IOException {
        Point p = Edits.insert(sample().lines().get(0), 1, 0.5, 37.0015, 127).points().get(2);
        assertEquals(25.0, p.ele());
        assertEquals(Instant.parse("2026-01-01T00:02:00Z"), p.time());
        assertEquals(5, Edits.insert(sample().lines().get(0), 2, 0.5, 37, 127).size(), "구간 사이에는 넣지 않는다");
    }

    @Test
    void splitThenJoin() throws IOException {
        Gpx split = Edits.split(sample(), 0, 1);
        assertEquals(List.of(2, 4), split.lines().stream().map(Line::size).toList());
        assertEquals("트랙 (2)", GpxFile.parse(GpxFile.format(split)).lines().get(1).name());
        Gpx joined = Edits.joinNext(split, 0);
        assertEquals(1, joined.lines().size());
        assertEquals(333.6, joined.lines().get(0).meters(), 0.5);
    }

    @Test
    void reverseKeepsTimeGoingForward() throws IOException {
        List<Point> p = Edits.reverse(sample().lines().get(0)).points();
        assertEquals(37.011, p.get(0).lat());
        assertEquals(Instant.parse("2026-01-01T00:00:00Z"), p.get(2).time());
        assertEquals(Instant.parse("2026-01-01T00:02:00Z"), p.get(3).time());
        assertEquals(Instant.parse("2026-01-01T00:03:00Z"), p.get(4).time());
    }

    @Test
    void simplifyDropsStraightPoints() throws IOException {
        assertEquals(4, Edits.simplify(sample().lines().get(0), 5).size());
        Line bent = Edits.move(sample().lines().get(0), 1, 37.001, 127.001);
        assertEquals(5, Edits.simplify(bent, 5).size());
    }

    @Test
    void newFileFollowsSchemaOrder() throws IOException {
        Point p = new Point(37, 127, 5.0, Instant.parse("2026-01-01T00:00:00Z"), null);
        Gpx gpx = new Gpx(List.of(new Line("트랙", false, List.of(new Segment(List.of(p), null)), null),
                new Line("경로", true, List.of(new Segment(List.of(p), null)), null)), List.of(new Waypoint("A&B", p)), null);
        String out = xml(gpx).replaceAll("\\R", "");
        assertTrue(out.contains("<wpt lat=\"37.0000000\" lon=\"127.0000000\"><ele>5.0</ele><time>2026-01-01T00:00:00Z</time><name>A&amp;B</name></wpt><rte><name>경로</name><rtept"), out);
        assertTrue(out.indexOf("<rte>") < out.indexOf("<trk>"));
    }

    @Test
    void mixesGpx10Into11() throws IOException {
        Gpx old = GpxFile.parse(("<gpx version=\"1.0\" xmlns=\"http://www.topografix.com/GPX/1/0\" xmlns:q=\"urn:q\"><trk><name>옛것</name><trkseg>"
                + "<trkpt lat=\"1\" lon=\"2\"><q:x>7</q:x></trkpt></trkseg></trk></gpx>").getBytes(StandardCharsets.UTF_8));
        String out = xml(Edits.append(sample(), old));
        assertFalse(out.contains("GPX/1/0"), out);
        Gpx again = GpxFile.parse(out.getBytes(StandardCharsets.UTF_8));
        assertEquals("옛것", again.lines().get(1).name());
        assertTrue(out.contains("<q:x"));
    }

    @Test
    void rejectsBadFiles() {
        for (String bad : List.of("hello", "<kml/>", "<gpx><wpt lat=\"x\" lon=\"1\"/></gpx>", "<gpx><wpt lat=\"91\" lon=\"1\"/></gpx>",
                "<!DOCTYPE gpx [<!ENTITY a SYSTEM \"file:///c:/windows/win.ini\">]><gpx>&a;</gpx>")) {
            assertThrows(IOException.class, () -> GpxFile.parse(bad.getBytes(StandardCharsets.UTF_8)), bad);
        }
    }

    @Test
    void writesOverExistingFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("a.gpx");
        Files.writeString(file, "old");
        GpxFile.write(sample(), file);
        assertEquals(5, GpxFile.read(file).lines().get(0).size());
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count());
        }
    }

    @Test
    void copiesPartsOfSeveralFilesIntoNewLine() throws IOException {
        Editor editor = new Editor();
        editor.open(Edits.append(sample(), sample()));
        editor.select(0, 0, 1);
        editor.copy();
        editor.pasteAsNewLine();
        assertEquals(2, editor.line());
        assertEquals("트랙 (일부)", editor.active().name());
        editor.select(1, 2, 3);
        editor.copy();
        editor.select(2, -1, -1);
        editor.pasteInto(-1);
        assertEquals(List.of(37.0, 37.001, 37.002, 37.010), editor.active().points().stream().map(Point::lat).toList());
        assertEquals(List.of(2, 3), List.of(editor.from(), editor.to()), "붙인 범위를 고른다");
        assertEquals(List.of(5, 5, 4), editor.gpx().lines().stream().map(Line::size).toList(), "원래 선은 그대로다");
        Gpx saved = GpxFile.parse(GpxFile.format(new Gpx(List.of(editor.active()), List.of(), null)));
        assertEquals(3, saved.lines().get(0).segments().size());
        assertTrue(xml(saved).contains("<t:hr>102</t:hr>"));
        editor.undo();
        assertEquals(2, editor.active().size());
    }

    @Test
    void cutsAndPastesInTheMiddle() throws IOException {
        Editor editor = new Editor();
        editor.open(sample());
        editor.select(0, 3, 4);
        editor.cut();
        assertEquals(3, editor.active().size());
        editor.pasteInto(0);
        assertEquals(List.of(37.0, 37.010, 37.011, 37.001, 37.002), editor.active().points().stream().map(Point::lat).toList());
        assertEquals(List.of(1, 2, 2), editor.active().segments().stream().map(s -> s.points().size()).toList());
    }

    @Test
    void pastesBetweenTrackAndRoute() throws IOException {
        Gpx route = GpxFile.parse(("<gpx version=\"1.1\" xmlns=\"http://www.topografix.com/GPX/1/1\"><rte><rtept lat=\"1\" lon=\"2\"><sym>A</sym></rtept>"
                + "<rtept lat=\"3\" lon=\"4\"/></rte></gpx>").getBytes(StandardCharsets.UTF_8));
        Line track = sample().lines().get(0), rte = route.lines().get(0);
        Gpx mixed = new Gpx(List.of(Edits.paste(track, -1, rte), Edits.paste(rte, 0, track)), List.of(), null);
        String out = xml(mixed);
        assertEquals(List.of(7, 7), GpxFile.parse(out.getBytes(StandardCharsets.UTF_8)).lines().stream().map(Line::size).toList(), out);
        assertTrue(out.contains("<sym>A</sym>"));
    }

    @Test
    void noDurationWhenTimeGoesBack() throws IOException {
        Line line = sample().lines().get(0);
        assertEquals(3, line.duration().toMinutes());
        Line back = new Line("", false, List.of(line.segments().get(0), line.segments().get(0)), null);
        assertNull(back.duration());
    }

    @Test
    void deletingMiddleSplitsLine() throws IOException {
        Editor editor = new Editor();
        editor.open(sample());
        editor.select(0, 1, 1);
        editor.deletePoints();
        assertEquals(List.of(1, 3), editor.gpx().lines().stream().map(Line::size).toList());
        assertEquals("트랙 (2)", editor.gpx().lines().get(1).name());
        editor.undo();
        editor.select(0, 1, 1);
        editor.deleteAndConnect();
        assertEquals(List.of(4), editor.gpx().lines().stream().map(Line::size).toList());
        editor.undo();
        for (int end : new int[] {0, 4}) {
            editor.select(0, end, end);
            editor.deletePoints();
            assertEquals(List.of(4), editor.gpx().lines().stream().map(Line::size).toList(), "끝을 지우면 나누지 않는다");
            editor.undo();
        }
    }

    @Test
    void undoRedoAndDrag() throws IOException {
        Editor editor = new Editor();
        editor.open(sample());
        editor.select(0, 3, 1);
        editor.deletePoints();
        assertEquals(1, editor.active().size());
        assertTrue(editor.isDirty());
        editor.undo();
        assertEquals(5, editor.active().size());
        assertFalse(editor.isDirty());
        editor.redo();
        assertEquals(1, editor.active().size());
        editor.undo();
        for (int i = 1; i <= 3; i++) editor.drag(Edits.setLine(editor.gpx(), 0, Edits.move(editor.active(), 0, i, i)));
        editor.endDrag();
        assertEquals(3, editor.active().points().get(0).lat());
        editor.undo();
        assertEquals(37.0, editor.active().points().get(0).lat(), "끌기는 한 번에 되돌린다");
        editor.select(0, 0, 4);
        editor.deletePoints();
        assertTrue(editor.gpx().lines().isEmpty());
        assertEquals(-1, editor.line());
    }

    private static BitSet bits(int... indices) {
        BitSet bits = new BitSet();
        for (int i : indices) bits.set(i);
        return bits;
    }

    private static List<Integer> sizes(Gpx gpx) {
        return gpx.lines().stream().map(Line::size).toList();
    }

    private static List<Double> lats(Line line) {
        return line.points().stream().map(Point::lat).toList();
    }

    @Test
    void deletesAndMovesSeveralThingsTogether() throws IOException {
        Editor editor = new Editor();
        editor.open(Edits.append(sample(), sample()));
        Picks picks = new Picks(Map.of(0, bits(1, 3), 1, bits(0, 1, 2, 3, 4)), Set.of(1));
        editor.pick(picks);
        assertEquals(-1, editor.line());
        editor.drag(Edits.transform(editor.gpx(), picks, p -> p.at(p.lat() + 1, p.lon())));
        editor.endDrag();
        assertEquals(List.of(37.0, 38.001, 37.002, 38.010, 37.011), lats(editor.gpx().lines().get(0)));
        assertEquals(List.of(37.5, 38.5), editor.gpx().waypoints().stream().map(w -> w.point().lat()).toList());
        assertEquals(picks, editor.picked(), "옮긴 뒤에도 고른 채로 있다");
        editor.deletePoints();
        assertEquals(List.of(1, 1, 1), sizes(editor.gpx()));
        assertEquals(List.of("트랙", "트랙 (2)", "트랙 (3)"), editor.gpx().lines().stream().map(Line::name).toList());
        assertEquals(1, editor.gpx().waypoints().size());
        editor.undo();
        editor.deleteAndConnect();
        assertEquals(List.of(3), sizes(editor.gpx()));
    }

    @Test
    void copiesSeveralLinesWithoutBridgingGaps() throws IOException {
        Editor editor = new Editor();
        editor.open(Edits.append(sample(), sample()));
        editor.pick(new Picks(Map.of(0, bits(0, 2), 1, bits(3, 4)), Set.of(0)));
        editor.copy();
        editor.pasteAsNewLine();
        assertEquals(List.of(5, 5, 2, 2), sizes(editor.gpx()));
        assertEquals(2, editor.gpx().lines().get(2).segments().size(), "떨어진 점을 선으로 잇지 않는다");
        assertEquals(3, editor.gpx().waypoints().size());
    }

    @Test
    void oneRangeIsAnOrdinarySelection() throws IOException {
        Editor editor = new Editor();
        editor.open(sample());
        editor.pick(new Picks(Map.of(0, bits(1, 2, 3)), Set.of()));
        assertEquals(List.of(0, 1, 3), List.of(editor.line(), editor.from(), editor.to()));
        editor.pick(Picks.waypoint(0));
        assertEquals(List.of(-1, 0), List.of(editor.line(), editor.selectedWaypoint()));
        assertEquals(Picks.waypoint(0), Picks.range(0, 0, 4).plus(Picks.waypoint(0)).minus(Picks.range(0, 0, 4)));
    }

    @Test
    void connectsAnyTwoEnds() {
        Line a = line("a", 1, 2), b = line("b", 3, 4);
        Gpx gpx = new Gpx(List.of(b, a), List.of(), null);
        assertEquals(List.of(1.0, 2.0, 3.0, 4.0), lats(Edits.connect(gpx, 1, false, 0, true).lines().get(0)));
        assertEquals(List.of(1.0, 2.0, 4.0, 3.0), lats(Edits.connect(gpx, 1, false, 0, false).lines().get(0)));
        assertEquals(List.of(3.0, 4.0, 1.0, 2.0), lats(Edits.connect(gpx, 1, true, 0, false).lines().get(0)));
        assertEquals(List.of(4.0, 3.0, 1.0, 2.0), lats(Edits.connect(gpx, 1, true, 0, true).lines().get(0)));
        Editor editor = new Editor();
        editor.open(gpx);
        editor.connect(1, false, 0, true);
        assertEquals(List.of(0, 1), List.of(editor.line(), editor.active().segments().size()));
        assertEquals("a", editor.active().name());
        Gpx split = Edits.split(new Gpx(List.of(line("c", 1, 2, 3)), List.of(), null), 0, 1);
        assertEquals(List.of(1.0, 2.0, 3.0), lats(Edits.connect(split, 0, false, 1, true).lines().get(0)), "나눈 점이 겹치지 않는다");
    }

    private static Line line(String name, double... lats) {
        List<Point> points = java.util.Arrays.stream(lats).mapToObj(lat -> new Point(lat, 127, null, null, null)).toList();
        return new Line(name, false, List.of(new Segment(points, null)), null);
    }

    @Test
    void savesStyleBesideOtherExtensions() throws IOException {
        String garmin = SAMPLE.replace("<type>hiking</type>", "<type>hiking</type><extensions><g:TrackExtension xmlns:g=\"http://www.garmin.com/xmlschemas/GpxExtensions/v3\">"
                + "<g:DisplayColor>Blue</g:DisplayColor></g:TrackExtension></extensions>");
        Gpx gpx = GpxFile.parse(garmin.getBytes(StandardCharsets.UTF_8));
        assertEquals(0x0000FF, gpx.lines().get(0).style().color());
        assertFalse(xml(gpx).contains("gpx_style"), "고치지 않았으면 더하지 않는다");
        Style style = new Style(0xFE0102, 5, Dash.DASH_DOT, true);
        for (Gpx start : List.of(gpx, sample(), new Gpx(List.of(line("새", 1, 2)), List.of(), null))) {
            String out = xml(Edits.setLine(start, 0, Edits.restyle(start.lines().get(0), style)));
            Gpx again = GpxFile.parse(out.getBytes(StandardCharsets.UTF_8));
            assertEquals(style, again.lines().get(0).style(), out);
            assertTrue(out.indexOf("fe0102") < out.indexOf("<trkseg>"), out);
            String reset = xml(Edits.setLine(again, 0, Edits.restyle(again.lines().get(0), Style.AUTO)));
            assertEquals(Style.AUTO, GpxFile.parse(reset.getBytes(StandardCharsets.UTF_8)).lines().get(0).style(), reset);
            assertFalse(reset.contains("gpx_style"), reset);
        }
        String out = xml(Edits.setLine(gpx, 0, Edits.restyle(gpx.lines().get(0), style)));
        assertTrue(out.contains("DisplayColor>Red<"), out);
    }

    @Test
    void savesStyleInGpx10() throws IOException {
        Gpx old = GpxFile.parse(("<gpx version=\"1.0\" xmlns=\"http://www.topografix.com/GPX/1/0\"><trk><name>a</name><trkseg><trkpt lat=\"1\" lon=\"2\"/></trkseg></trk></gpx>")
                .getBytes(StandardCharsets.UTF_8));
        Style style = new Style(0x123456, 0, Dash.DOT, false);
        String out = xml(Edits.setLine(old, 0, Edits.restyle(old.lines().get(0), style)));
        assertFalse(out.contains("extensions"), out);
        assertEquals(style, GpxFile.parse(out.getBytes(StandardCharsets.UTF_8)).lines().get(0).style());
    }

    @Test
    void styleSurvivesEditing() throws IOException {
        Editor editor = new Editor();
        editor.open(sample());
        editor.select(0, 2, 2);
        editor.restyle(Set.of(0), s -> new Style(0x112233, 3, Dash.RAIL, false));
        assertEquals(2, editor.from(), "고른 점이 그대로다");
        editor.deletePoints();
        assertEquals(List.of(0x112233, 0x112233), editor.gpx().lines().stream().map(l -> l.style().color()).toList());
    }

    @Test
    void savesWaypointIconAndDescription() throws IOException {
        Gpx gpx = sample();
        Waypoint w = gpx.waypoints().get(0);
        assertEquals("Summit", w.sym());
        String out = xml(Edits.setWaypoints(gpx, List.of(new Waypoint("정상", "바람 많음", Symbol.WATER.sym, w.point())))).replaceAll("\\R", "");
        assertTrue(out.contains("<name>정상</name><desc>바람 많음</desc><sym>Drinking Water</sym>"), out);
        Gpx comment = GpxFile.parse("<gpx><wpt lat=\"1\" lon=\"2\"><name>a</name><cmt>메모</cmt><type>t</type></wpt></gpx>".getBytes(StandardCharsets.UTF_8));
        Waypoint c = comment.waypoints().get(0);
        assertEquals("메모", c.desc());
        out = xml(Edits.setWaypoints(comment, List.of(new Waypoint("a", "새 메모", "Flag, Red", c.point())))).replaceAll("\\R", "");
        assertTrue(out.contains("<cmt>새 메모</cmt><sym>Flag, Red</sym><type>t</type>"), out);
        assertEquals(Symbol.FLAG, Symbol.of("Flag, Red"));
        assertNull(Symbol.of("Fishing"));
    }

    @Test
    void readsBRouterAnswer() throws IOException {
        Point from = new Point(37.5665, 126.978, null, null, null), to = new Point(37.5512, 126.9882, null, null, null);
        assertEquals("http://localhost:17777/brouter?lonlats=126.978000,37.566500%7C126.988200,37.551200&profile=hiking-mountain&alternativeidx=0&format=gpx",
                BRouter.uri("http://localhost:17777/brouter", BRouter.Profile.HIKING, from, to).toString());
        byte[] gpx = ("<gpx xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><trkseg><trkpt lon=\"127\" lat=\"37\"><ele>40.25</ele></trkpt>"
                + "<trkpt lon=\"127.1\" lat=\"37.1\"/></trkseg></trk></gpx>").getBytes(StandardCharsets.UTF_8);
        List<Point> points = BRouter.points(200, gpx);
        assertEquals(2, points.size());
        assertEquals(40.25, points.get(0).ele());
        assertNull(points.get(0).xml());
        byte[] refused = "target island detected for section 0".getBytes(StandardCharsets.UTF_8);
        assertTrue(assertThrows(IOException.class, () -> BRouter.points(400, refused)).getMessage().contains("target island"));
        assertThrows(IOException.class, () -> BRouter.points(200, refused));
        assertEquals(4, Edits.addLast(line("a", 1, 2), points).size());
    }

    @Test
    void rejectsBadMapFile(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("a.map");
        Files.writeString(file, "이것은 지도가 아니다. ".repeat(20));
        assertThrows(IOException.class, () -> new MapsforgeMap(file, MapTheme.builtIn()));
        assertThrows(IOException.class, () -> new MapsforgeMap(dir.resolve("없음.map"), MapTheme.builtIn()));
        Files.delete(file); // 열지 못한 파일을 붙들고 있으면 여기서 실패한다.
    }

    @Test
    void remembersSettings(@TempDir Path dir) {
        Path file = dir.resolve("새 폴더").resolve("settings.properties");
        new Settings(file).set("maps.files", "C:\\지도\\한국.map\nD:\\b.map");
        assertEquals(List.of("C:\\지도\\한국.map", "D:\\b.map"), new Settings(file).list("maps.files"));
        assertEquals("기본", new Settings(file).get("없음", "기본"));
    }

    private static final String THEME = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rendertheme xmlns="http://mapsforge.org/renderTheme" version="4">
              <stylemenu id="m" defaultvalue="hike" defaultlang="en">
                <layer id="contours"><name lang="en" value="Contours"/><cat id="c1"/></layer>
                <layer id="shops" enabled="true"><name lang="en" value="Shops"/><cat id="c2"/></layer>
                <layer id="hike" visible="true"><name lang="en" value="Hiking"/><name lang="ko" value="등산"/><cat id="c0"/><overlay id="contours"/><overlay id="shops"/></layer>
                <layer id="bike" visible="true"><name lang="en" value="Cycling"/><cat id="c0"/></layer>
              </stylemenu>
              <rule e="way" k="highway" v="*"><line stroke="#FF0000" stroke-width="1"/></rule>
            </rendertheme>""";

    @Test
    void readsThemeAndItsChoices(@TempDir Path dir) throws IOException {
        Path xml = dir.resolve("a.xml");
        Files.writeString(xml, THEME);
        assertEquals(List.of(""), MapTheme.entries(xml));
        MapTheme theme = MapTheme.load(xml, "", "", null);
        assertEquals(List.of(new MapTheme.Choice("hike", "등산", true), new MapTheme.Choice("bike", "Cycling", false)), theme.styles());
        assertEquals(List.of(new MapTheme.Choice("contours", "Contours", false), new MapTheme.Choice("shops", "Shops", true)), theme.overlays());
        theme = MapTheme.load(xml, "", "hike", Set.of("contours"));
        assertEquals(List.of(true, false), theme.overlays().stream().map(MapTheme.Choice::on).toList());
        assertEquals("bike", MapTheme.load(xml, "", "bike", null).style());
        assertTrue(MapTheme.builtIn().styles().isEmpty());
    }

    @Test
    void readsThemeInZip(@TempDir Path dir) throws IOException {
        Path zip = dir.resolve("a.zip");
        try (var out = new java.util.zip.ZipOutputStream(Files.newOutputStream(zip))) {
            for (var e : Map.of("폴더/b.xml", THEME, "a.xml", THEME, "other.xml", "<x/>").entrySet()) {
                out.putNextEntry(new java.util.zip.ZipEntry(e.getKey()));
                out.write(e.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        assertEquals(List.of("a.xml", "폴더/b.xml"), MapTheme.entries(zip));
        assertEquals("hike", MapTheme.load(zip, "폴더/b.xml", "", null).style());
        assertThrows(IOException.class, () -> MapTheme.load(zip, "없음.xml", "", null));
    }

    @Test
    void rejectsBadTheme(@TempDir Path dir) throws IOException {
        Path xml = dir.resolve("a.xml"), zip = dir.resolve("a.zip");
        for (String bad : List.of("hello", "<gpx/>")) {
            Files.writeString(xml, bad);
            assertThrows(IOException.class, () -> MapTheme.load(xml, "", "", null), bad);
        }
        Files.writeString(zip, "zip이 아니다");
        assertThrows(IOException.class, () -> MapTheme.entries(zip));
    }

    private static ThemeFile theme(Path temp, String name, String body) throws IOException {
        return ThemeFile.read(Files.writeString(temp.resolve(name), "<rendertheme xmlns=\"http://mapsforge.org/renderTheme\">"
                + "<stylemenu id=\"m\" defaultvalue=\"hike\" defaultlang=\"en\">"
                + "<layer id=\"roads\" enabled=\"true\"><cat id=\"road\"/></layer><layer id=\"extra\"><cat id=\"off\"/></layer>"
                + "<layer id=\"hike\" visible=\"true\"><name lang=\"en\" value=\"Hiking\"/><name lang=\"ko\" value=\"등산\"/>"
                + "<overlay id=\"roads\"/><overlay id=\"extra\"/></layer></stylemenu>" + body + "</rendertheme>"));
    }

    @Test
    void matchesThemeToMapTags(@TempDir Path temp) throws IOException {
        String line = "<line stroke=\"#000000\"/></rule>";
        ThemeFile good = theme(temp, "good.xml", "<rule e=\"way\" k=\"highway\" v=\"path|track\"cat=\"road\">" + line); // 띄어쓰기가 빠진 테마도 있다
        assertEquals(java.util.Map.of("hike", "등산"), good.styles());
        assertEquals("hike", good.defaultStyle());
        assertEquals(java.util.Set.of("path", "track"), good.drawn().get("highway"));
        // 확대하면 사라지는 길, 다른 태그도 있어야 하는 길, 꺼진 항목의 길은 그리지 않는 것으로 본다.
        ThemeFile bad = theme(temp, "bad.xml", "<rule e=\"way\" k=\"highway\" v=\"path\" zoom-max=\"11\">" + line
                + "<rule e=\"way\" k=\"area\" v=\"yes\"><rule e=\"way\" k=\"highway\" v=\"path\">" + line + "</rule>"
                + "<rule e=\"way\" k=\"highway\" v=\"path\" cat=\"off\">" + line
                + "<rule e=\"way\" k=\"building\" v=\"*\">" + line);
        assertNull(bad.drawn().get("highway"));
        var tags = List.of(new org.mapsforge.core.model.Tag("building", "yes"), new org.mapsforge.core.model.Tag("highway", "path"));
        assertSame(good, ThemeFile.best(List.of(bad, good), tags));
        assertNull(ThemeFile.best(List.of(good), List.of(new org.mapsforge.core.model.Tag("natural", "sea"))));
        assertThrows(IOException.class, () -> ThemeFile.read(Files.writeString(temp.resolve("x.xml"), "<project/>")));
        assertEquals(2, ThemeFile.near(temp.resolve("some.map")).size());
    }

    @Test
    void refusesRouteFarFromClick() throws IOException {
        List<Point> route = line("a", 37, 37.1).points();
        assertSame(route, BRouter.checked(route, new Point(37.001, 127, null, null, null), new Point(37.1, 127, null, null, null)));
        assertThrows(IOException.class, () -> BRouter.checked(route, new Point(37.01, 127, null, null, null), new Point(37.1, 127, null, null, null)));
    }

    /** 1분에 0.001도(약 111m)씩 가는 선. */
    private static Line walk(String start, double... lats) {
        Instant first = Instant.parse(start);
        List<Point> points = new java.util.ArrayList<>();
        for (double lat : lats) points.add(new Point(lat, 127, null, first.plusSeconds(60L * points.size()), null));
        return new Line("a", false, List.of(new Segment(points, null)), null);
    }

    private static List<String> clock(Line line) {
        return line.points().stream().map(p -> p.time().toString().substring(11, 19)).toList();
    }

    @Test
    void joinedTrackStartsWhenFrontOneEnds() {
        Line a = walk("2026-01-01T09:00:00Z", 37.000, 37.001), b = walk("2026-01-01T07:00:00Z", 37.005, 37.004, 37.003);
        Gpx gpx = new Gpx(List.of(a, b), List.of(), null);
        // b를 뒤집어 뒤에 잇기
        Line line = Edits.connect(gpx, 0, false, 1, false).lines().get(0);
        assertEquals(List.of(37.0, 37.001, 37.003, 37.004, 37.005), lats(line));
        assertEquals(List.of("09:00:00", "09:01:00", "09:01:00", "09:02:00", "09:03:00"), clock(line));
        assertEquals(3, line.duration().toMinutes());
        // b를 뒤집어 앞에 잇기: 앞이 된 b가 기준이다.
        line = Edits.connect(gpx, 0, true, 1, true).lines().get(0);
        assertEquals(List.of(37.003, 37.004, 37.005, 37.0, 37.001), lats(line));
        assertEquals(List.of("07:00:00", "07:01:00", "07:02:00", "07:02:00", "07:03:00"), clock(line));
        // 뒤집지 않고 잇기
        assertEquals(List.of("09:00:00", "09:01:00", "09:01:00", "09:02:00", "09:03:00"), clock(Edits.connect(gpx, 0, false, 1, true).lines().get(0)));
        assertEquals(List.of("09:00:00", "09:01:00", "09:01:00", "09:02:00", "09:03:00"), clock(Edits.joinNext(gpx, 0).lines().get(0)));
        assertEquals(List.of("09:00:00", "09:01:00", "09:01:00", "09:02:00", "09:03:00"), clock(Edits.paste(a, -1, b)));
        // 중간에 넣으면 뒤쪽도 밀린다.
        assertEquals(List.of("09:00:00", "09:00:00", "09:01:00", "09:02:00", "09:02:00"), clock(Edits.paste(a, 0, b)));
    }

    @Test
    void backwardTimeIsTurnedWhenJoining() {
        Line b = walk("2026-01-01T07:00:00Z", 37.0, 37.001, 37.002);
        List<Point> points = b.points();
        java.util.Collections.reverse(points);
        Line backward = new Line("b", false, List.of(new Segment(points, null)), null);
        assertEquals(List.of("07:02:00", "07:01:00", "07:00:00"), clock(backward));
        Gpx gpx = new Gpx(List.of(backward, walk("2026-01-01T05:00:00Z", 38, 38.001)), List.of(), null);
        Line line = Edits.joinNext(gpx, 0).lines().get(0);
        assertEquals(List.of("07:00:00", "07:01:00", "07:02:00", "07:02:00", "07:03:00"), clock(line));
        assertEquals(List.of(37.002, 37.001, 37.0, 38.0, 38.001), lats(line), "점의 차례는 그대로다");
        Gpx noTime = new Gpx(List.of(line("c", 37), b), List.of(), null);
        assertEquals(b.points().get(0).time(), Edits.joinNext(noTime, 0).lines().get(0).points().get(1).time());
    }

    /** 동쪽으로 갈수록, 타일이 바뀌어도 고르게 높아지는 땅. 한 칸에 0.5m씩 오른다. */
    private static byte[] slope(Terrain.Tile t) throws IOException {
        var image = new java.awt.image.BufferedImage(256, 256, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 256; x++) {
            int value = (int) Math.round(((t.x() - 6980) * 256 + x) * 0.5 * 256) + (32768 << 8);
            for (int y = 0; y < 256; y++) image.setRGB(x, y, value);
        }
        var out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    @Test
    void terrainIsSmoothAcrossTiles() throws Exception {
        List<Point> points = new java.util.ArrayList<>();
        double edge = 6984 * 360.0 / 8192 - 180; // 두 타일의 경계
        for (int i = -5; i <= 5; i++) points.add(new Point(37.5, edge + i * 360.0 / 8192 / 256, null, null, null));
        assertEquals(2, Terrain.tiles(points, 13).stream().map(Terrain.Tile::x).distinct().count());
        List<Integer> progress = new java.util.ArrayList<>();
        List<Double> heights = Terrain.elevations(points, 13, GpxEditorTest::slope, progress::add);
        for (int i = 0; i < points.size(); i++) assertEquals((4 * 256 + i - 5 - 0.5) * 0.5, heights.get(i), 0.06);
        assertEquals(100, progress.get(progress.size() - 1));
        assertThrows(IOException.class, () -> Terrain.elevations(points, 13, t -> { throw new IOException("끊김"); }, p -> { }));
        assertThrows(IOException.class, () -> Terrain.elevations(points, 13, t -> new byte[] {1, 2}, p -> { }));
        List<Point> wide = new java.util.ArrayList<>();
        for (int i = 0; i < 1000; i++) wide.add(new Point(i * 0.08 - 40, i * 0.35 - 175, null, null, null));
        int zoom = Terrain.zoom(wide);
        assertTrue(zoom < 13 && Terrain.tiles(wide, zoom).size() <= 300);
        assertEquals(13, Terrain.zoom(points));
    }

    @Test
    void elevationFillsOrReplaces() throws IOException {
        Gpx gpx = sample();
        Picks all = Picks.range(0, 0, 4).plus(Picks.waypoint(0));
        assertEquals(6, Edits.points(gpx, all).size());
        Gpx filled = Edits.elevate(gpx, all, List.of(1.5, 2.5), true);
        assertEquals(List.of(10.5, 20.0, 30.0, 1.5, 2.5), filled.lines().get(0).points().stream().map(Point::ele).toList());
        assertEquals(100.0, filled.waypoints().get(0).point().ele());
        Gpx replaced = Edits.elevate(gpx, all, List.of(1.0, 2.0, 3.0, 4.0, 5.0, 6.0), false);
        assertEquals(6.0, replaced.waypoints().get(0).point().ele());
        String out = xml(replaced);
        assertTrue(out.contains("<ele>1.0</ele>") && !out.contains("10.50") && out.contains("<t:hr>101</t:hr>") && out.contains("2026-01-01T00:03:00Z"));
        Gpx part = Edits.elevate(gpx, Picks.range(0, 1, 2), List.of(7.0, 8.0), false);
        assertEquals(java.util.Arrays.asList(10.5, 7.0, 8.0, null, null), part.lines().get(0).points().stream().map(Point::ele).toList());
        assertSame(gpx.lines().get(0).segments().get(0).xml(), part.lines().get(0).segments().get(0).xml());
    }
}
