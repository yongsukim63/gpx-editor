package com.example.gpxeditor;

import static org.junit.jupiter.api.Assertions.*;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Waypoint;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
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
        assertNull(Edits.paste(line, -1, line).duration());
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
}
