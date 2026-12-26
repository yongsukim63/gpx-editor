package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
import com.example.gpxeditor.Gpx.Style;
import com.example.gpxeditor.Gpx.Waypoint;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.filechooser.FileNameExtensionFilter;
import org.w3c.dom.Document;

final class MainFrame extends JFrame {
    private static final String TITLE = "GPX편집기";

    private final Editor editor = new Editor();
    private final MapView map;
    private final JLabel status = new JLabel(" ");
    private final DefaultListModel<Object> items = new DefaultListModel<>();
    private final JList<Object> list = new JList<>(items);
    private final List<Runnable> updates = new ArrayList<>();
    private final Map<MapView.Mode, JToggleButton> toolButtons = new EnumMap<>(MapView.Mode.class);
    /** 읽어 온 문서의 파일 이름. 여러 파일을 열었을 때 선이 어느 파일에서 왔는지 보여 준다. */
    private final Map<Document, String> sources = new WeakHashMap<>();
    private boolean showSources;
    private final JPopupMenu listMenu = new JPopupMenu();
    private Gpx listed;
    private boolean updating;
    /** 저장할 파일. 아직 없으면 null. */
    private Path file;
    private File folder;

    MainFrame(Path cache) {
        super(TITLE);
        map = new MapView(editor, cache);
        list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        list.setCellRenderer(new ItemRenderer());
        // 목록에 딸린 복사/붙이기 단축키가 메뉴의 단축키를 가로채지 않게 한다.
        list.setTransferHandler(null);
        list.getInputMap().put(KeyStroke.getKeyStroke("ctrl A"), "none");
        list.addListSelectionListener(e -> {
            if (!updating) pickFromList(list.getSelectedIndices());
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) showItem(list.locationToIndex(e.getPoint()));
            }

            @Override
            public void mousePressed(MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (!SwingUtilities.isRightMouseButton(e) || i < 0 || !list.getCellBounds(i, i).contains(e.getPoint())) return;
                if (!list.isSelectedIndex(i)) list.setSelectedIndex(i);
                listMenu.show(list, e.getX(), e.getY());
            }
        });
        buildMenus();
        JPanel center = new JPanel(new BorderLayout());
        center.add(buildDrawingBar(), BorderLayout.WEST);
        center.add(map);
        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT, center, new ElevationView(editor));
        right.setResizeWeight(1);
        JScrollPane left = new JScrollPane(list);
        left.setPreferredSize(new Dimension(290, 0));
        add(new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right));
        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        add(status, BorderLayout.SOUTH);
        setTransferHandler(new DropHandler());
        map.onModeChange(this::update);
        editor.onChange(this::update);
        update();
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (confirmDiscard()) System.exit(0);
            }
        });
        pack();
        setLocationRelativeTo(null);
    }

    // ---- 메뉴 ----

    private Action action(String name, String key, BooleanSupplier enabled, Runnable run, ToolIcon icon) {
        Action action = action(name, key, enabled, run);
        action.putValue(Action.LARGE_ICON_KEY, icon);
        String keys = key == null ? "" : " (" + key.replace("ctrl ", "Ctrl+").replace("shift ", "Shift+").replace("DELETE", "Delete")
                .replace("PAGE_UP", "PageUp").replace("PAGE_DOWN", "PageDown") + ")";
        action.putValue(Action.SHORT_DESCRIPTION, name.replace("...", "") + keys);
        return action;
    }

    private Action action(String name, String key, BooleanSupplier enabled, Runnable run) {
        AbstractAction action = new AbstractAction(name) {
            @Override
            public void actionPerformed(ActionEvent e) {
                run.run();
            }
        };
        if (key != null) action.putValue(Action.ACCELERATOR_KEY, KeyStroke.getKeyStroke(key));
        updates.add(() -> action.setEnabled(enabled.getAsBoolean()));
        return action;
    }

    private void buildMenus() {
        BooleanSupplier always = () -> true;
        BooleanSupplier hasLine = () -> editor.active() != null;
        Action open = action("열기...", "ctrl O", always, this::chooseOpen, ToolIcon.OPEN);
        Action save = action("저장", "ctrl S", editor::isDirty, this::save, ToolIcon.SAVE);
        Action undo = action("되돌리기", "ctrl Z", editor::canUndo, editor::undo, ToolIcon.UNDO);
        Action redo = action("다시 실행", "ctrl Y", editor::canRedo, editor::redo, ToolIcon.REDO);
        Action delete = action("고른 것 삭제", "DELETE", editor::hasSelection, editor::deletePoints, ToolIcon.DELETE);
        Action all = action("전체 보기", "ctrl 0", always, map::showAll, ToolIcon.ALL);
        Action zoomIn = action("확대", "PAGE_UP", always, () -> map.zoomBy(1, map.getWidth() / 2.0, map.getHeight() / 2.0), ToolIcon.ZOOM_IN);
        Action zoomOut = action("축소", "PAGE_DOWN", always, () -> map.zoomBy(-1, map.getWidth() / 2.0, map.getHeight() / 2.0), ToolIcon.ZOOM_OUT);
        BooleanSupplier hasLines = () -> !editor.selectedLines().isEmpty();
        Action style = action("선 모양...", "ctrl L", hasLines, map::editStyle, ToolIcon.STYLE);

        JMenu fileMenu = new JMenu("파일");
        fileMenu.add(action("새로 만들기", "ctrl N", always, () -> {
            if (confirmDiscard()) load(Gpx.EMPTY, null);
        }));
        fileMenu.add(open);
        Action add = action("GPX 더하기...", "ctrl shift O", always, () -> append(chooseOpenFiles()), ToolIcon.ADD);
        fileMenu.add(add);
        fileMenu.addSeparator();
        fileMenu.add(save);
        fileMenu.add(action("다른 이름으로 저장...", "ctrl shift S", always, this::saveAs));
        fileMenu.add(action("고른 선만 저장...", "ctrl E", () -> editor.active() != null && editor.active().size() > 0, this::exportLine));

        JMenu edit = new JMenu("편집");
        edit.add(undo);
        edit.add(redo);
        edit.addSeparator();
        Action cut = action("잘라 내기", "ctrl X", editor::hasSelection, () -> {
            editor.cut();
            showCopied();
        }, ToolIcon.CUT);
        Action copy = action("복사", "ctrl C", () -> editor.hasSelection() || editor.active() != null && editor.active().size() > 0, () -> {
            editor.copy();
            showCopied();
        }, ToolIcon.COPY);
        Action paste = action("새 선으로 붙이기", "ctrl V", () -> editor.clip() != null, editor::pasteAsNewLine, ToolIcon.PASTE);
        Action pasteEnd = action("고른 선 끝에 붙이기", "ctrl shift V", () -> editor.clip() != null && !editor.clip().lines().isEmpty() && editor.active() != null,
                () -> editor.pasteInto(-1), ToolIcon.PASTE_END);
        for (Action a : List.of(cut, copy, paste, pasteEnd)) edit.add(a);
        edit.addSeparator();
        edit.add(action("모두 고르기", "ctrl A", always, map::selectAll));
        edit.add(action("선택 반전", "ctrl I", always, map::invertSelection));
        edit.addSeparator();
        edit.add(delete);
        edit.add(action("고른 점 삭제하고 앞뒤 잇기", "shift DELETE", editor::isMiddle, editor::deleteAndConnect));
        edit.add(action("고른 범위만 남기기", null, () -> editor.hasPoints() && editor.to() > editor.from(), editor::cropToSelection));
        edit.addSeparator();
        edit.add(action("새 선 그리기", null, always, () -> {
            editor.select(-1, -1, -1);
            map.setMode(MapView.Mode.LINE);
        }));
        Action rename = action("이름 바꾸기...", "F2", () -> editor.active() != null || editor.selectedWaypoint() >= 0, this::rename);
        edit.add(rename);
        edit.add(style);
        edit.add(action("방향 뒤집기", null, hasLine, () -> replaceLine(Edits.reverse(editor.active()))));
        edit.add(action("점 줄이기...", null, hasLine, this::simplify));
        edit.add(action("목록의 다음 선과 잇기", null, () -> editor.active() != null && editor.line() + 1 < editor.gpx().lines().size(),
                () -> editor.apply(Edits.joinNext(editor.gpx(), editor.line()), editor.line(), -1, -1)));
        BooleanSupplier hasItem = () -> editor.active() != null || editor.hasSelection();
        Action remove = action("목록에서 고른 선과 지점 삭제", null, hasItem, this::removeItems);
        edit.add(remove);

        JMenu view = new JMenu("보기");
        ButtonGroup group = new ButtonGroup();
        for (MapSource source : MapSource.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(source.label, source == MapSource.OSM);
            item.addActionListener(e -> map.setSource(source));
            group.add(item);
            view.add(item);
        }
        view.addSeparator();
        view.add(check("트랙 보이기", "ctrl T", map::showsTracks, on -> map.show(on, map.showsRoutes(), map.showsWaypoints(), map.showsNames())));
        view.add(check("경로 보이기", "ctrl R", map::showsRoutes, on -> map.show(map.showsTracks(), on, map.showsWaypoints(), map.showsNames())));
        view.add(check("지점 보이기", "ctrl W", map::showsWaypoints, on -> map.show(map.showsTracks(), map.showsRoutes(), on, map.showsNames())));
        Action hide = action("고른 선 숨기기/보이기", "ctrl H", hasLines, this::toggleHidden);
        view.add(hide);
        view.add(action("숨긴 것 모두 보이기", null, always, () -> {
            Set<Integer> hidden = new HashSet<>();
            for (int i = 0; i < editor.gpx().lines().size(); i++) if (editor.gpx().lines().get(i).style().hidden()) hidden.add(i);
            if (!hidden.isEmpty()) editor.restyle(hidden, s -> s.withHidden(false));
            map.show(true, true, true, map.showsNames());
        }));
        view.addSeparator();
        view.add(check("선 이름 표시", null, map::showsNames, on -> map.show(map.showsTracks(), map.showsRoutes(), map.showsWaypoints(), on)));
        JMenu texts = new JMenu("지점에 적을 글");
        ButtonGroup textGroup = new ButtonGroup();
        for (MapView.WaypointText text : MapView.WaypointText.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(text.label, text == MapView.WaypointText.NAME);
            item.addActionListener(e -> map.setWaypointText(text));
            textGroup.add(item);
            texts.add(item);
        }
        view.add(texts);
        view.addSeparator();
        view.add(all);
        view.add(zoomIn);
        view.add(zoomOut);
        for (Action a : List.of(rename, style, hide, remove)) listMenu.add(a);

        JMenuBar bar = new JMenuBar();
        bar.add(fileMenu);
        bar.add(edit);
        bar.add(view);
        setJMenuBar(bar);

        JToolBar tools = new JToolBar();
        tools.setFloatable(false);
        for (Action a : List.of(open, add, save, undo, redo)) tools.add(a);
        tools.addSeparator();
        for (Action a : List.of(cut, copy, paste, pasteEnd, delete)) tools.add(a);
        tools.addSeparator();
        tools.add(style);
        tools.addSeparator();
        for (Action a : List.of(all, zoomIn, zoomOut)) tools.add(a);
        for (Component c : tools.getComponents()) c.setFocusable(false);
        add(tools, BorderLayout.NORTH);

        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ESCAPE"), "select");
        getRootPane().getActionMap().put("select", action("선택", null, always, map::escape));
    }

    /** 켜고 끄는 메뉴. 지도에서 바뀌어도 표시가 맞도록 화면을 맞출 때마다 다시 읽는다. */
    private JCheckBoxMenuItem check(String name, String key, BooleanSupplier value, java.util.function.Consumer<Boolean> set) {
        JCheckBoxMenuItem item = new JCheckBoxMenuItem(name);
        if (key != null) item.setAccelerator(KeyStroke.getKeyStroke(key));
        item.addActionListener(e -> set.accept(item.isSelected()));
        updates.add(() -> item.setSelected(value.getAsBoolean()));
        return item;
    }

    private JToolBar buildDrawingBar() {
        JToolBar bar = new JToolBar(JToolBar.VERTICAL);
        bar.setFloatable(false);
        ButtonGroup group = new ButtonGroup();
        tool(bar, group, MapView.Mode.HAND, ToolIcon.HAND, "지도 이동", "끌면 지도가 움직입니다");
        tool(bar, group, MapView.Mode.ARROW, ToolIcon.ARROW, "선택", "끌면 사각형 안의 점과 지점을 고릅니다. 고른 것을 끌면 함께 옮깁니다");
        tool(bar, group, MapView.Mode.ZOOM, ToolIcon.MAGNIFIER, "돋보기", "사각형으로 끈 곳을 확대합니다");
        bar.addSeparator();
        tool(bar, group, MapView.Mode.LINE, ToolIcon.LINE, "선 그리기", "클릭할 때마다 점이 이어집니다");
        tool(bar, group, MapView.Mode.FREEHAND, ToolIcon.FREEHAND, "자유롭게 그리기", "누른 채 움직인 대로 선이 됩니다");
        tool(bar, group, MapView.Mode.JOIN, ToolIcon.JOIN, "선 끝 잇기", "선 끝에서 다른 선 끝까지 끌면 한 선이 됩니다");
        tool(bar, group, MapView.Mode.WAYPOINT, ToolIcon.WAYPOINT, "지점 추가", "클릭한 곳에 지점을 넣습니다");
        return bar;
    }

    private void tool(JToolBar bar, ButtonGroup group, MapView.Mode mode, ToolIcon icon, String name, String help) {
        JToggleButton button = new JToggleButton(icon);
        button.setToolTipText("<html><b>" + name + "</b><br>" + help + "</html>");
        button.getAccessibleContext().setAccessibleName(name);
        button.setFocusable(false);
        button.addActionListener(e -> map.setMode(mode));
        group.add(button);
        bar.add(button);
        toolButtons.put(mode, button);
    }

    // ---- 화면 맞추기 ----

    private void update() {
        updating = true;
        Gpx gpx = editor.gpx();
        if (listed != gpx) {
            listed = gpx;
            Set<String> names = new HashSet<>();
            for (Line line : gpx.lines()) names.addAll(sourcesOf(line));
            showSources = names.size() > 1;
            items.clear();
            gpx.lines().forEach(items::addElement);
            gpx.waypoints().forEach(items::addElement);
        }
        int lines = gpx.lines().size();
        List<Integer> selected = new ArrayList<>(editor.selectedLines());
        for (int i : editor.picked().waypoints()) selected.add(lines + i);
        int[] indices = selected.stream().mapToInt(i -> i).sorted().toArray();
        if (!Arrays.equals(indices, list.getSelectedIndices())) {
            list.setSelectedIndices(indices);
            if (indices.length == 1) list.ensureIndexIsVisible(indices[0]);
        }
        updating = false;
        toolButtons.get(map.mode()).setSelected(true);
        updates.forEach(Runnable::run);
        setTitle((editor.isDirty() ? "* " : "") + (file == null ? "제목 없음" : file.getFileName()) + " - " + TITLE);
        status.setText(statusText());
    }

    /** 목록에서 고른 대로 맞춘다. 선 하나면 그 선을 편집 대상으로 하고, 여럿이면 모두 고른다. */
    private void pickFromList(int[] indices) {
        Gpx gpx = editor.gpx();
        int lines = gpx.lines().size();
        if (indices.length == 1 && indices[0] < lines) {
            if (indices[0] != editor.line()) editor.select(indices[0], -1, -1);
            return;
        }
        Map<Integer, BitSet> points = new HashMap<>();
        Set<Integer> waypoints = new HashSet<>();
        for (int i : indices) {
            if (i >= lines) {
                waypoints.add(i - lines);
                continue;
            }
            BitSet bits = new BitSet();
            bits.set(0, gpx.lines().get(i).size());
            points.put(i, bits);
        }
        if (indices.length == 0) editor.select(-1, -1, -1);
        else editor.pick(new Picks(points, waypoints));
    }

    private void showCopied() {
        int points = editor.clip().lines().stream().mapToInt(Line::size).sum(), waypoints = editor.clip().waypoints().size();
        status.setText(String.format("점 %,d개%s를 복사했습니다. Ctrl+V: 새 선으로 붙이기, Ctrl+Shift+V: 고른 선 끝에 붙이기",
                points, waypoints == 0 ? "" : String.format("와 지점 %,d개", waypoints)));
    }

    private Set<String> sourcesOf(Line line) {
        Set<Document> documents = new HashSet<>();
        for (Point p : line.points()) if (p.xml() != null) documents.add(p.xml().getOwnerDocument());
        Set<String> names = new HashSet<>();
        for (Document d : documents) if (sources.containsKey(d)) names.add(sources.get(d));
        return names;
    }

    private String statusText() {
        switch (map.mode()) {
            case LINE: return "지도를 클릭하면 점이 이어집니다. Esc나 오른쪽 클릭으로 마칩니다.";
            case FREEHAND: return "누른 채 움직이면 선이 그려집니다. 고른 선의 끝에서 시작하면 그 선에 이어집니다. Esc나 오른쪽 클릭으로 마칩니다.";
            case JOIN: return "선의 끝에서 다른 선의 끝까지 끌면 한 선이 됩니다. Esc나 오른쪽 클릭으로 마칩니다.";
            case WAYPOINT: return "지점을 넣을 곳을 클릭하세요. Esc로 취소합니다.";
            case ZOOM: return "크게 볼 곳을 사각형으로 끄세요. 클릭하면 확대하고 Shift+클릭하면 축소합니다. Esc나 오른쪽 클릭으로 마칩니다.";
            default:
        }
        Line line = editor.active();
        if (line == null && editor.hasSelection()) {
            Picks p = editor.picked();
            return String.format("선 %,d개에서 점 %,d개, 지점 %,d개 선택", p.points().size(), p.pointCount(), p.waypoints().size());
        }
        if (line == null && editor.gpx().lines().isEmpty() && editor.gpx().waypoints().isEmpty()) {
            return "GPX 파일을 열거나 창에 끌어다 놓으세요. 왼쪽 그리기 도구로 새로 만들 수도 있습니다.";
        }
        if (line == null) return "왼쪽 목록이나 지도에서 선을 고르세요.";
        if (editor.hasPoints()) {
            if (editor.to() > editor.from()) {
                double[] d = line.distances();
                return String.format("점 %,d개 선택, %.2f km", editor.to() - editor.from() + 1, (d[editor.to()] - d[editor.from()]) / 1000);
            }
            Point p = line.points().get(editor.from());
            return String.format("%,d번째 점, %.6f, %.6f", editor.from() + 1, p.lat(), p.lon())
                    + (p.ele() == null ? "" : String.format(", 고도 %.0f m", p.ele()))
                    + (p.time() == null ? "" : ", " + p.time().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime().withNano(0).toString().replace('T', ' ') + " (PC 시간대)")
                    + "  |  Shift+클릭으로 범위 선택";
        }
        double[] climb = line.climb();
        Duration time = line.duration();
        return String.format("%.2f km, 점 %,d개, 상승 %.0f m, 하강 %.0f m", line.meters() / 1000, line.size(), climb[0], climb[1])
                + (time == null ? "" : String.format(", %d시간 %d분", time.toHours(), time.toMinutesPart()));
    }

    private void showItem(int index) {
        if (index < 0) return;
        int lines = editor.gpx().lines().size();
        map.fit(index < lines ? editor.gpx().lines().get(index).points() : List.of(editor.gpx().waypoints().get(index - lines).point()));
    }

    private final class ItemRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            super.getListCellRendererComponent(list, "", index, selected, focus);
            if (value instanceof Line line) {
                setText("━ " + (line.name().isEmpty() ? "(이름 없음)" : line.name()) + String.format("  %.2f km", line.meters() / 1000)
                        + (line.style().hidden() ? "  (숨김)" : "") + sourceText(line));
                if (!selected) setForeground(line.style().hidden() ? Color.GRAY : MapView.color(line, index));
            } else if (value instanceof Waypoint w) {
                Symbol symbol = Symbol.of(w.sym());
                setToolTipText(w.desc().isEmpty() ? null : w.desc());
                setText("● " + (symbol == null || symbol.label.equals(w.name()) ? "" : "[" + symbol.label + "] ") + (w.name().isEmpty() ? "(이름 없음)" : w.name()));
                if (!selected) setForeground(new Color(0x5D4037));
            }
            return this;
        }

        private String sourceText(Line line) {
            Set<String> names = showSources ? sourcesOf(line) : Set.of();
            return names.isEmpty() ? "" : names.size() == 1 ? "  · " + names.iterator().next() : "  · 파일 " + names.size() + "개";
        }
    }

    // ---- 편집 ----

    private void replaceLine(Line line) {
        editor.apply(Edits.setLine(editor.gpx(), editor.line(), line), editor.line(), -1, -1);
    }

    private void rename() {
        if (editor.active() == null) {
            map.editWaypoint(editor.selectedWaypoint());
            return;
        }
        String name = (String) JOptionPane.showInputDialog(this, "선 이름", "이름 바꾸기", JOptionPane.PLAIN_MESSAGE, null, null, editor.active().name());
        if (name != null) replaceLine(Edits.rename(editor.active(), name.strip()));
    }

    private void toggleHidden() {
        Set<Integer> lines = editor.selectedLines();
        boolean hide = lines.stream().anyMatch(i -> !editor.gpx().lines().get(i).style().hidden());
        editor.restyle(lines, (Style s) -> s.withHidden(hide));
        // 보이지 않는 점을 모르고 지우지 않게 고른 점을 푼다. 하나만 골랐으면 선은 고른 채로 둔다.
        editor.select(editor.line(), -1, -1);
    }

    private void removeItems() {
        if (editor.active() != null) {
            editor.deleteLine();
            return;
        }
        Map<Integer, BitSet> whole = new HashMap<>();
        for (int i : editor.selectedLines()) {
            BitSet bits = new BitSet();
            bits.set(0, editor.gpx().lines().get(i).size());
            whole.put(i, bits);
        }
        editor.remove(new Picks(whole, editor.picked().waypoints()), false);
    }

    private void simplify() {
        String text = JOptionPane.showInputDialog(this, "원래 선에서 몇 m까지 벗어나도 되나요? 클수록 점이 많이 줄어듭니다.\n지운 점의 고도와 시각도 함께 없어집니다.", "5");
        if (text == null) return;
        double tolerance;
        try {
            tolerance = Double.parseDouble(text.strip());
        } catch (NumberFormatException e) {
            tolerance = -1;
        }
        if (!(tolerance > 0 && tolerance <= 10000)) {
            JOptionPane.showMessageDialog(this, "0보다 큰 숫자를 적어 주세요.", TITLE, JOptionPane.WARNING_MESSAGE);
            return;
        }
        int before = editor.active().size();
        Line line = Edits.simplify(editor.active(), tolerance);
        if (line.size() < before) replaceLine(line);
        JOptionPane.showMessageDialog(this, String.format("점 %,d개를 %,d개로 줄였습니다.", before, line.size()), TITLE, JOptionPane.INFORMATION_MESSAGE);
    }

    // ---- 파일 ----

    /** 저장하지 않은 내용이 있으면 묻는다. 계속해도 되면 true. */
    private boolean confirmDiscard() {
        if (!editor.isDirty()) return true;
        String[] options = {"저장", "저장 안 함", "취소"};
        int choice = JOptionPane.showOptionDialog(this, "고친 내용을 저장할까요?", TITLE, JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        return choice == 0 ? save() : choice == 1;
    }

    private JFileChooser chooser() {
        JFileChooser chooser = new JFileChooser(folder);
        chooser.setFileFilter(new FileNameExtensionFilter("GPX 파일 (*.gpx)", "gpx"));
        return chooser;
    }

    /** 열 파일을 하나 이상 고른다. 취소하면 빈 목록. */
    private List<Path> chooseOpenFiles() {
        JFileChooser chooser = chooser();
        chooser.setMultiSelectionEnabled(true);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return List.of();
        folder = chooser.getCurrentDirectory();
        List<Path> paths = new ArrayList<>();
        for (File f : chooser.getSelectedFiles()) paths.add(f.toPath());
        return paths;
    }

    /** 저장할 파일을 고른다. 이미 있는 다른 파일이면 바꿀지 묻고, 그만두면 null. */
    private Path chooseSave(File suggested, Path current) {
        JFileChooser chooser = chooser();
        chooser.setSelectedFile(suggested);
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return null;
        folder = chooser.getCurrentDirectory();
        Path chosen = chooser.getSelectedFile().toPath();
        if (!chosen.getFileName().toString().toLowerCase().endsWith(".gpx")) chosen = chosen.resolveSibling(chosen.getFileName() + ".gpx");
        if (Files.exists(chosen) && !chosen.equals(current) && JOptionPane.showConfirmDialog(this, "이미 있는 파일입니다. 바꿀까요?\n" + chosen, TITLE,
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return null;
        return chosen;
    }

    private void chooseOpen() {
        if (!confirmDiscard()) return;
        open(chooseOpenFiles());
    }

    /** 여러 개면 합쳐서 새 문서로 연다. 저장할 때 원본 가운데 하나를 덮어쓰지 않도록 파일 이름은 비워 둔다. */
    void open(List<Path> paths) {
        Gpx gpx = readAll(Gpx.EMPTY, paths);
        if (gpx == Gpx.EMPTY) return;
        folder = paths.get(0).toAbsolutePath().getParent().toFile();
        if (paths.size() == 1) {
            load(gpx, paths.get(0));
            return;
        }
        load(Gpx.EMPTY, null);
        editor.apply(gpx, gpx.lines().isEmpty() ? -1 : 0, -1, -1);
        map.showAll();
    }

    /** 파일들을 읽어 gpx 뒤에 더한다. 읽지 못한 파일은 알리고 건너뛴다. */
    private Gpx readAll(Gpx gpx, List<Path> paths) {
        for (Path path : paths) {
            try {
                Gpx read = GpxFile.read(path);
                sources.put(read.xml().getOwnerDocument(), path.getFileName().toString());
                gpx = Edits.append(gpx, read);
            } catch (IOException e) {
                error("파일을 열지 못했습니다.\n" + path, e);
            }
        }
        return gpx;
    }

    private void load(Gpx gpx, Path path) {
        file = path;
        listed = null;
        map.escape();
        editor.open(gpx);
        map.showAll();
    }

    private void append(List<Path> paths) {
        Gpx gpx = readAll(editor.gpx(), paths);
        if (gpx == editor.gpx()) return;
        editor.apply(gpx, gpx.lines().isEmpty() ? -1 : Math.max(0, editor.line()), -1, -1);
        map.showAll();
    }

    private boolean save() {
        return file == null ? saveAs() : saveTo(file);
    }

    private boolean saveAs() {
        Path chosen = chooseSave(file == null ? new File(folder, "새 경로.gpx") : file.toFile(), file);
        return chosen != null && saveTo(chosen);
    }

    /** 고른 선 하나만 담은 파일을 따로 만든다. 편집 중인 문서와 그 파일은 그대로 둔다. */
    private void exportLine() {
        Line line = editor.active();
        String name = line.name().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").strip();
        Path chosen = chooseSave(new File(folder, (name.isEmpty() ? "고른 선" : name) + ".gpx"), null);
        if (chosen != null && write(new Gpx(List.of(line), List.of(), null), chosen)) status.setText("고른 선을 저장했습니다: " + chosen);
    }

    private boolean saveTo(Path target) {
        if (!write(editor.gpx(), target)) return false;
        file = target;
        editor.markSaved();
        return true;
    }

    private boolean write(Gpx gpx, Path target) {
        try {
            // 산행 기록은 다시 만들 수 없으므로 처음 덮어쓸 때 원본을 남긴다.
            Path backup = target.resolveSibling(target.getFileName() + ".bak");
            if (Files.exists(target) && !Files.exists(backup)) Files.copy(target, backup);
            GpxFile.write(gpx, target);
            return true;
        } catch (IOException e) {
            error("저장하지 못했습니다.\n" + target, e);
            return false;
        }
    }

    private void error(String message, Exception e) {
        JOptionPane.showMessageDialog(this, message + "\n\n" + e.getMessage(), TITLE, JOptionPane.ERROR_MESSAGE);
    }

    private final class DropHandler extends TransferHandler {
        @Override
        public boolean canImport(TransferSupport support) {
            return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
        }

        @Override
        public boolean importData(TransferSupport support) {
            try {
                List<Path> paths = new ArrayList<>();
                for (Object f : (List<?>) support.getTransferable().getTransferData(DataFlavor.javaFileListFlavor)) paths.add(((File) f).toPath());
                // 끌어다 놓기가 끝난 다음에 물어봐야 탐색기가 멈추지 않는다.
                SwingUtilities.invokeLater(() -> {
                    if (!confirmDiscard()) return;
                    open(paths);
                });
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
