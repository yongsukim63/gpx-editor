package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Segment;
import com.example.gpxeditor.Gpx.Waypoint;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/** GPX 읽기와 쓰기. 고치지 않은 내용은 읽은 그대로 다시 쓴다. */
final class GpxFile {
    private static final String GPX = "http://www.topografix.com/GPX/1/1";
    private static final String XMLNS = "http://www.w3.org/2000/xmlns/";

    private GpxFile() {}

    static Gpx read(Path file) throws IOException {
        return parse(Files.readAllBytes(file));
    }

    static Gpx parse(byte[] bytes) throws IOException {
        try {
            return parseRoot(bytes);
        } catch (IllegalArgumentException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static Gpx parseRoot(byte[] bytes) throws IOException {
        Element root;
        try {
            root = builder().parse(new ByteArrayInputStream(bytes)).getDocumentElement();
        } catch (SAXException e) {
            throw new IOException("GPX 형식이 아니거나 파일이 손상되었습니다.\n" + e.getMessage(), e);
        }
        if (!root.getLocalName().equals("gpx")) throw new IOException("GPX 파일이 아닙니다.");
        List<Line> lines = new ArrayList<>();
        List<Waypoint> waypoints = new ArrayList<>();
        for (Element e : children(root)) {
            switch (e.getLocalName()) {
                case "wpt" -> waypoints.add(new Waypoint(text(e, "name"), point(e)));
                case "rte" -> lines.add(new Line(text(e, "name"), true, List.of(new Segment(points(e, "rtept"), null)), e));
                case "trk" -> {
                    List<Segment> segments = new ArrayList<>();
                    for (Element s : children(e)) {
                        if (s.getLocalName().equals("trkseg")) segments.add(new Segment(points(s, "trkpt"), s));
                    }
                    lines.add(new Line(text(e, "name"), false, segments, e));
                }
                default -> { }
            }
        }
        return new Gpx(lines, waypoints, root);
    }

    /** 다 쓴 다음에 바꿔 넣어, 쓰다가 실패해도 원래 파일이 남는다. */
    static void write(Gpx gpx, Path file) throws IOException {
        byte[] bytes = format(gpx);
        Path target = file.toAbsolutePath();
        Path temp = Files.createTempFile(target.getParent(), "gpx", ".tmp");
        try {
            Files.write(temp, bytes);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    static byte[] format(Gpx gpx) throws IOException {
        Document doc = builder().newDocument();
        Element root;
        List<Element> last = new ArrayList<>();
        if (gpx.xml() == null) {
            root = doc.createElementNS(GPX, "gpx");
            root.setAttribute("version", "1.1");
            root.setAttribute("creator", "GPX편집기");
            doc.appendChild(root);
        } else {
            root = (Element) doc.importNode(gpx.xml(), false);
            doc.appendChild(root);
            boolean header = true;
            for (Element e : children(gpx.xml())) {
                String name = e.getLocalName();
                if (Set.of("wpt", "rte", "trk").contains(name)) header = false;
                else if (header && !name.equals("extensions")) {
                    // 범위(bounds)는 편집하면 틀려지고, 없어도 되는 값이라 뺀다.
                    if (name.equals("bounds")) continue;
                    Element copy = (Element) add(root, doc.importNode(e, true));
                    if (name.equals("metadata")) removeChildren(copy, "bounds");
                } else last.add(e);
            }
        }
        // GPX 규격의 차례: 지점, 경로, 트랙
        for (Waypoint w : gpx.waypoints()) {
            Element e = pointElement(root, "wpt", w.point());
            setText(e, "name", w.name(), Set.of("ele", "time", "magvar", "geoidheight"));
        }
        for (Line line : gpx.lines()) if (line.route()) lineElement(root, line);
        for (Line line : gpx.lines()) if (!line.route()) lineElement(root, line);
        for (Element e : last) add(root, doc.importNode(e, true));
        unify(root, root.getNamespaceURI());
        root.appendChild(doc.createTextNode("\n"));
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            TransformerFactory.newInstance().newTransformer().transform(new DOMSource(doc), new StreamResult(out));
            return out.toByteArray();
        } catch (TransformerException e) {
            throw new IOException("GPX로 쓰지 못했습니다.", e);
        }
    }

    private static void lineElement(Element root, Line line) {
        Element e = copy(root, line.route() ? "rte" : "trk", line.xml());
        for (Element c : children(e)) {
            if (Set.of("trkseg", "rtept").contains(c.getLocalName())) e.removeChild(c);
        }
        setText(e, "name", line.name(), Set.of());
        if (line.route()) {
            for (Point p : line.points()) pointElement(e, "rtept", p);
            return;
        }
        for (Segment s : line.segments()) {
            Element seg = add(e, e.getOwnerDocument().createElementNS(root.getNamespaceURI(), "trkseg"));
            for (Point p : s.points()) pointElement(seg, "trkpt", p);
            if (s.xml() == null) continue;
            for (Element c : children(s.xml())) {
                if (!c.getLocalName().equals("trkpt")) add(seg, e.getOwnerDocument().importNode(c, true));
            }
        }
    }

    private static Element pointElement(Element parent, String name, Point p) {
        Element e = copy(parent, name, p.xml());
        Point old = p.xml() == null ? null : point(p.xml());
        if (old == null || old.lat() != p.lat()) e.setAttribute("lat", degrees(p.lat()));
        if (old == null || old.lon() != p.lon()) e.setAttribute("lon", degrees(p.lon()));
        if (old == null || !Objects.equals(old.ele(), p.ele())) {
            setText(e, "ele", p.ele() == null ? "" : p.ele().toString(), Set.of());
        }
        if (old == null || !Objects.equals(old.time(), p.time())) {
            setText(e, "time", p.time() == null ? "" : p.time().toString(), Set.of("ele"));
        }
        return e;
    }

    private static String degrees(double value) {
        return String.format(java.util.Locale.ROOT, "%.7f", value);
    }

    private static Element copy(Element parent, String name, Element xml) {
        Document doc = parent.getOwnerDocument();
        if (xml == null) return add(parent, doc.createElementNS(parent.getNamespaceURI(), name));
        Element e = add(parent, (Element) doc.importNode(xml, true));
        // 경로의 점(rtept)을 트랙에 붙이는 것처럼 종류가 다른 곳으로 옮긴 점은 요소 이름을 맞춘다.
        if (e.getLocalName().equals(name)) return e;
        return (Element) doc.renameNode(e, e.getNamespaceURI(), e.getPrefix() == null ? name : e.getPrefix() + ":" + name);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Node> T add(Element parent, T child) {
        parent.appendChild(parent.getOwnerDocument().createTextNode("\n"));
        return (T) parent.appendChild(child);
    }

    /** 글을 바꾸고, 없으면 before에 적힌 요소들 뒤에 만든다. 빈 글이면 요소를 없앤다. */
    private static void setText(Element parent, String name, String value, Set<String> before) {
        if (text(parent, name).equals(value)) return;
        Element found = null, next = null;
        for (Element c : children(parent)) {
            if (c.getLocalName().equals(name)) found = c;
            else if (next == null && !before.contains(c.getLocalName())) next = c;
        }
        if (value.isEmpty()) {
            if (found != null) parent.removeChild(found);
            return;
        }
        if (found == null) {
            found = parent.getOwnerDocument().createElementNS(parent.getNamespaceURI(), name);
            parent.insertBefore(found, next);
        }
        found.setTextContent(value);
    }

    private static void removeChildren(Element parent, String name) {
        for (Element c : children(parent)) if (c.getLocalName().equals(name)) parent.removeChild(c);
    }

    /** GPX 1.0과 1.1을 합쳤을 때 이름공간이 섞이면 다른 프로그램이 못 읽으므로 하나로 맞춘다. */
    private static void unify(Element e, String namespace) {
        for (Element c : children(e)) {
            String uri = c.getNamespaceURI();
            if (!Objects.equals(uri, namespace) && (uri == null || uri.startsWith("http://www.topografix.com/GPX/1/"))) {
                c.removeAttributeNS(XMLNS, "xmlns");
                c = (Element) c.getOwnerDocument().renameNode(c, namespace, c.getLocalName());
            }
            unify(c, namespace);
        }
    }

    private static List<Point> points(Element parent, String name) {
        List<Point> points = new ArrayList<>();
        for (Element e : children(parent)) if (e.getLocalName().equals(name)) points.add(point(e));
        return points;
    }

    private static Point point(Element e) {
        double lat, lon;
        try {
            lat = Double.parseDouble(e.getAttribute("lat"));
            lon = Double.parseDouble(e.getAttribute("lon"));
        } catch (NumberFormatException ex) {
            lat = lon = Double.NaN;
        }
        if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) {
            throw new IllegalArgumentException("좌표가 잘못된 점이 있습니다: lat=" + e.getAttribute("lat") + ", lon=" + e.getAttribute("lon"));
        }
        Double ele = null;
        try {
            double value = Double.parseDouble(text(e, "ele"));
            if (Double.isFinite(value)) ele = value;
        } catch (NumberFormatException ex) {
            // 고도가 없는 점
        }
        return new Point(lat, lon, ele, time(text(e, "time")), e);
    }

    private static Instant time(String text) {
        if (text.isEmpty()) return null;
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeException e) {
            try {
                return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC); // GPX의 시각은 UTC로 정해져 있다.
            } catch (DateTimeException e2) {
                return null;
            }
        }
    }

    private static String text(Element parent, String name) {
        for (Element c : children(parent)) if (c.getLocalName().equals(name)) return c.getTextContent().strip();
        return "";
    }

    private static List<Element> children(Element parent) {
        List<Element> result = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) if (n instanceof Element e) result.add(e);
        return result;
    }

    private static DocumentBuilder builder() throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            // 남이 준 파일이 PC의 다른 파일이나 인터넷 주소를 읽게 하지 못하도록 막는다.
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder;
        } catch (ParserConfigurationException e) {
            throw new IOException(e);
        }
    }
}
