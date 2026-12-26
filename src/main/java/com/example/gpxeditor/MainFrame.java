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
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;
import javax.swing.AbstractAction;
import javax.swing.Action;
import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JProgressBar;
import javax.swing.JRadioButtonMenuItem;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JToggleButton;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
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
    private final JMenu maps = new JMenu("지도");
    private final List<MapsforgeMap> mapFiles = new ArrayList<>();
    private JMenu overlay;
    /** 지도 파일을 처음 열 때 읽는다. 그전에는 null. */
    private MapTheme theme;
    /** 열어 둔 지도 파일 가까이에서 찾은 테마. */
    private final Map<Path, ThemeFile> nearThemes = new java.util.TreeMap<>();
    private final Settings settings;
    private final Terrain.Source terrain;
    private final JPopupMenu listMenu = new JPopupMenu();
    private Gpx listed;
    private boolean updating;
    /** 저장할 파일. 아직 없으면 null. */
    private Path file;
    private File folder;

    MainFrame(Path cache) {
        super(TITLE);
        setIconImages(AppIcon.images());
        map = new MapView(editor, cache);
        settings = new Settings(cache.resolveSibling("settings.properties"));
        terrain = Terrain.online(cache.resolveSibling("elevation"));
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
        overlay = overlayMenu();
        restoreMaps();
        restoreRouting();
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
        Action elevate = action("고도 입히기...", null, () -> editor.active() != null || editor.hasSelection(), this::elevate);
        edit.add(elevate);
        edit.add(action("목록의 다음 선과 잇기", null, () -> editor.active() != null && editor.line() + 1 < editor.gpx().lines().size(),
                () -> editor.apply(Edits.joinNext(editor.gpx(), editor.line()), editor.line(), -1, -1)));
        BooleanSupplier hasItem = () -> editor.active() != null || editor.hasSelection();
        Action remove = action("목록에서 고른 선과 지점 삭제", null, hasItem, this::removeItems);
        edit.add(remove);

        edit.addSeparator();
        edit.add(routingMenu());

        JMenu view = new JMenu("보기");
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
        for (Action a : List.of(rename, style, elevate, hide, remove)) listMenu.add(a);

        JMenuBar bar = new JMenuBar();
        bar.add(fileMenu);
        bar.add(edit);
        bar.add(view);
        bar.add(maps);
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
        tool(bar, group, MapView.Mode.ROUTE, ToolIcon.ROUTE, "길 따라 그리기 (BRouter)", "클릭한 곳까지 길을 찾아 이어 줍니다.<br>누른 곳의 좌표를 BRouter 서버로 보냅니다");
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

    // ---- 바탕지도와 길 찾기 설정 ----

    /** 지난번에 켜 둔 지도를 다시 켠다. 옮기거나 지운 파일은 건너뛴다. */
    private void restoreMaps() {
        for (String path : settings.list("maps.files")) {
            try {
                mapFiles.add(new MapsforgeMap(Path.of(path), theme()));
            } catch (IOException | RuntimeException e) {
                // 다시 열면 된다.
            }
        }
        List<BaseMap> all = allMaps();
        if (!settings.get("maps.shown", "-").equals("-")) {
            List<String> shown = settings.list("maps.shown");
            for (BaseMap m : all) map.showSource(m, shown.contains(id(m)));
            // 켜 둔 지도 파일이 없어졌는데 빈 화면만 나오지 않게 한다.
            if (!shown.isEmpty() && all.stream().noneMatch(map::showsSource)) map.showSource(MapSource.OSM, true);
        }
        buildMapMenu();
        findThemes(List.copyOf(mapFiles), false);
    }

    private List<BaseMap> allMaps() {
        List<BaseMap> all = new ArrayList<>(List.of(MapSource.values()));
        all.addAll(mapFiles);
        return all;
    }

    private static String id(BaseMap m) {
        return m instanceof MapsforgeMap f ? f.path.toString() : ((MapSource) m).name();
    }

    private void saveMaps() {
        settings.set("maps.files", String.join("\n", mapFiles.stream().map(MainFrame::id).toList()));
        settings.set("maps.shown", String.join("\n", allMaps().stream().filter(map::showsSource).map(MainFrame::id).toList()));
    }

    private void buildMapMenu() {
        maps.removeAll();
        for (MapSource source : MapSource.values()) {
            if (source == MapSource.TRAILS) maps.addSeparator();
            maps.add(mapItem(source));
        }
        maps.addSeparator();
        for (MapsforgeMap file : mapFiles) maps.add(mapItem(file));
        maps.add(menuItem("Mapsforge 지도 파일 열기(.map)...", this::chooseMaps));
        if (!mapFiles.isEmpty()) {
            JMenu close = new JMenu("지도 파일 닫기"), show = new JMenu("지도 파일의 지역으로 가기");
            for (MapsforgeMap file : mapFiles) {
                close.add(menuItem(file.label(), () -> closeMap(file)));
                show.add(menuItem(file.label(), () -> map.show(file)));
            }
            maps.add(show);
            maps.add(close);
        }
        maps.add(themeMenu());
        maps.addSeparator();
        maps.add(overlay);
    }

    private JCheckBoxMenuItem mapItem(BaseMap source) {
        JCheckBoxMenuItem item = new JCheckBoxMenuItem(source.label(), map.showsSource(source));
        item.addActionListener(e -> {
            map.showSource(source, item.isSelected());
            saveMaps();
        });
        return item;
    }

    private static JMenuItem menuItem(String name, Runnable run) {
        JMenuItem item = new JMenuItem(name);
        item.addActionListener(e -> run.run());
        return item;
    }

    private JMenu overlayMenu() {
        JMenu menu = new JMenu("겹친 지도의 진하기");
        ButtonGroup group = new ButtonGroup();
        for (int percent : new int[] {30, 50, 70}) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(percent + "%", percent == 50);
            item.addActionListener(e -> map.setOverlay(percent / 100f));
            group.add(item);
            menu.add(item);
        }
        return menu;
    }

    private static boolean isMapFile(Path path) {
        return path.toString().toLowerCase().endsWith(".map");
    }

    private void chooseMaps() {
        JFileChooser chooser = new JFileChooser(mapFiles.isEmpty() ? folder : mapFiles.get(0).path.getParent().toFile());
        chooser.setFileFilter(new FileNameExtensionFilter("Mapsforge 지도 (*.map)", "map"));
        chooser.setMultiSelectionEnabled(true);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        openMaps(Arrays.stream(chooser.getSelectedFiles()).map(File::toPath).toList());
    }

    /** 지도 파일을 열어 켠다. 파일만 또렷하게 보이도록 인터넷 지도는 끄며, 메뉴에서 다시 켤 수 있다. */
    void openMaps(List<Path> paths) {
        MapsforgeMap last = null;
        List<MapsforgeMap> added = new ArrayList<>();
        for (Path path : paths) {
            Path full = path.toAbsolutePath().normalize();
            MapsforgeMap opened = mapFiles.stream().filter(m -> m.path.equals(full)).findFirst().orElse(null);
            try {
                if (opened == null) {
                    mapFiles.add(opened = new MapsforgeMap(full, theme()));
                    added.add(opened);
                }
            } catch (IOException e) {
                error("지도를 열지 못했습니다.\n" + path, e);
                continue;
            }
            map.showSource(opened, true);
            last = opened;
        }
        if (last == null) return;
        for (MapSource source : MapSource.values()) if (source != MapSource.TRAILS) map.showSource(source, false);
        buildMapMenu();
        saveMaps();
        Gpx gpx = editor.gpx();
        if (gpx.lines().isEmpty() && gpx.waypoints().isEmpty()) map.show(last);
        status.setText(map.isCenterIn(last) ? "지도를 열었습니다: " + last.path
                : "지도를 열었지만 지금 보는 곳은 이 지도의 범위 밖입니다. 지도 → 지도 파일의 지역으로 가기로 옮길 수 있습니다.");
        findThemes(added, true);
    }

    private void closeMap(MapsforgeMap file) {
        mapFiles.remove(file);
        map.forget(file);
        if (allMaps().stream().noneMatch(map::showsSource)) map.showSource(MapSource.OSM, true);
        file.close();
        buildMapMenu();
        saveMaps();
    }

    /** 지난번에 쓰던 테마. 파일이 없어졌거나 읽지 못하면 기본 테마. */
    private MapTheme theme() {
        if (theme != null) return theme;
        String file = settings.get("theme.file", "");
        if (!file.isEmpty()) {
            try {
                theme = MapTheme.load(Path.of(file), settings.get("theme.entry", ""), settings.get("theme.style", ""), Set.copyOf(settings.list("theme.overlays")));
            } catch (IOException | RuntimeException e) {
                // 아래에서 기본 테마를 쓴다.
            }
        }
        if (theme == null) theme = MapTheme.builtIn();
        return theme;
    }

    /**
     * 지도 가까이의 테마를 뒤에서 찾아 메뉴에 올린다. 폴더가 크면 오래 걸린다.
     *
     * @param choose 기본 테마를 쓰고 있으면 지도에 가장 잘 맞는 테마로 바꿀지. 사용자가 고른 테마는 바꾸지 않는다.
     */
    private void findThemes(List<MapsforgeMap> files, boolean choose) {
        if (files.isEmpty()) return;
        List<org.mapsforge.core.model.Tag> tags = files.get(0).tags();
        Set<Path> paths = new HashSet<>();
        Set<Path> folders = new HashSet<>();
        for (MapsforgeMap f : files) if (folders.add(f.path.getParent())) paths.add(f.path);
        MapTheme before = theme;
        new SwingWorker<List<ThemeFile>, Void>() {
            @Override
            protected List<ThemeFile> doInBackground() {
                List<ThemeFile> found = new ArrayList<>();
                for (Path p : paths) found.addAll(ThemeFile.near(p));
                return found;
            }

            @Override
            protected void done() {
                List<ThemeFile> found;
                try {
                    found = get();
                } catch (InterruptedException | java.util.concurrent.ExecutionException e) {
                    return; // 직접 고를 수 있다.
                }
                for (ThemeFile t : found) nearThemes.put(t.file(), t);
                ThemeFile best = ThemeFile.best(found, tags);
                if (choose && best != null && theme == before && theme.file == null) openTheme(best.file());
                else buildMapMenu();
            }
        }.execute();
    }

    private JMenu themeMenu() {
        JMenu menu = new JMenu("지도 파일의 테마");
        menu.add(menuItem("테마 가져오기(.xml, .zip)...", this::chooseTheme));
        // 지도 파일이 없으면 테마가 쓰이지 않으므로 아직 읽지 않는다.
        if (theme == null) return menu;
        menu.addSeparator();
        ButtonGroup themes = new ButtonGroup();
        JRadioButtonMenuItem builtIn = new JRadioButtonMenuItem("기본 테마", theme.file == null);
        builtIn.addActionListener(e -> setTheme(MapTheme.builtIn()));
        themes.add(builtIn);
        menu.add(builtIn);
        for (ThemeFile near : nearThemes.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(near.name(), near.file().equals(theme.file));
            item.setToolTipText(near.file().toString());
            item.addActionListener(e -> openTheme(near.file()));
            themes.add(item);
            menu.add(item);
        }
        if (theme.file == null) return menu;
        if (!nearThemes.containsKey(theme.file)) {
            JRadioButtonMenuItem current = new JRadioButtonMenuItem(theme.label(), true);
            themes.add(current);
            menu.add(current);
        }
        if (!theme.styles().isEmpty()) {
            menu.addSeparator();
            JMenu styles = new JMenu("스타일");
            ButtonGroup group = new ButtonGroup();
            for (MapTheme.Choice c : theme.styles()) {
                JRadioButtonMenuItem item = new JRadioButtonMenuItem(c.title(), c.on());
                item.addActionListener(e -> reloadTheme(c.id(), null));
                group.add(item);
                styles.add(item);
            }
            menu.add(styles);
        }
        if (!theme.overlays().isEmpty()) {
            JMenu overlays = new JMenu("표시할 항목");
            for (MapTheme.Choice c : theme.overlays()) {
                JCheckBoxMenuItem item = new JCheckBoxMenuItem(c.title(), c.on());
                item.addActionListener(e -> {
                    Set<String> on = new HashSet<>();
                    for (MapTheme.Choice o : theme.overlays()) if (o.id().equals(c.id()) ? item.isSelected() : o.on()) on.add(o.id());
                    reloadTheme(theme.style(), on);
                });
                overlays.add(item);
            }
            menu.add(overlays);
        }
        return menu;
    }

    private static boolean isThemeFile(Path path) {
        String name = path.toString().toLowerCase();
        return name.endsWith(".xml") || name.endsWith(".zip");
    }

    private void chooseTheme() {
        JFileChooser chooser = new JFileChooser(theme != null && theme.file != null ? theme.file.getParent().toFile()
                : mapFiles.isEmpty() ? folder : mapFiles.get(0).path.getParent().toFile());
        chooser.setFileFilter(new FileNameExtensionFilter("Mapsforge 테마 (*.xml, *.zip)", "xml", "zip"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) openTheme(chooser.getSelectedFile().toPath());
    }

    void openTheme(Path path) {
        try {
            List<String> entries = MapTheme.entries(path);
            Object entry = entries.get(0);
            if (entries.size() > 1) {
                entry = JOptionPane.showInputDialog(this, "압축 파일에 테마가 여러 개 있습니다. 쓸 테마를 고르세요.", "테마 가져오기",
                        JOptionPane.PLAIN_MESSAGE, null, entries.toArray(), entry);
                if (entry == null) return;
            }
            setTheme(MapTheme.load(path, (String) entry, "", null));
            status.setText(mapFiles.isEmpty() ? "테마를 가져왔습니다. 지도 파일(.map)을 열면 이 테마로 그립니다." : "테마를 바꿨습니다: " + theme.label());
        } catch (IOException e) {
            error("테마를 가져오지 못했습니다.\n" + path, e);
            buildMapMenu();
        }
    }

    private void reloadTheme(String style, Set<String> overlays) {
        try {
            setTheme(MapTheme.load(theme.file, theme.entry, style, overlays));
        } catch (IOException e) {
            error("테마를 다시 읽지 못했습니다.\n" + theme.file, e);
            buildMapMenu();
        }
    }

    /** 열어 둔 지도 파일을 모두 새 테마로 다시 연다. 그리던 옛 타일이 섞이지 않도록 지도를 새로 만든다. */
    private void setTheme(MapTheme next) {
        theme = next;
        org.mapsforge.map.awt.graphics.AwtGraphicFactory.clearResourceMemoryCache();
        for (MapsforgeMap old : List.copyOf(mapFiles)) {
            try {
                MapsforgeMap fresh = new MapsforgeMap(old.path, next);
                mapFiles.set(mapFiles.indexOf(old), fresh);
                if (map.showsSource(old)) map.showSource(fresh, true);
            } catch (IOException e) {
                mapFiles.remove(old);
                error("지도를 다시 열지 못했습니다.\n" + old.path, e);
            }
            map.forget(old);
            old.close();
        }
        settings.set("theme.file", next.file == null ? "" : next.file.toString());
        settings.set("theme.entry", next.entry);
        settings.set("theme.style", next.style());
        settings.set("theme.overlays", String.join("\n", next.overlays().stream().filter(MapTheme.Choice::on).map(MapTheme.Choice::id).toList()));
        buildMapMenu();
        saveMaps();
    }

    private BRouter.Profile routeProfile() {
        for (BRouter.Profile p : BRouter.Profile.values()) if (p.name().equals(settings.get("brouter.profile", ""))) return p;
        return BRouter.Profile.HIKING;
    }

    private void restoreRouting() {
        String server = settings.get("brouter.server", BRouter.PUBLIC);
        map.setRouting(isServer(server) ? server : BRouter.PUBLIC, routeProfile());
    }

    private static boolean isServer(String text) {
        try {
            java.net.URI uri = new java.net.URI(text);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null && uri.getQuery() == null;
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    private JMenu routingMenu() {
        JMenu menu = new JMenu("길 따라 그리기 설정 (BRouter)");
        ButtonGroup group = new ButtonGroup();
        for (BRouter.Profile profile : BRouter.Profile.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(profile.label, profile == routeProfile());
            item.addActionListener(e -> {
                settings.set("brouter.profile", profile.name());
                restoreRouting();
                update();
            });
            group.add(item);
            menu.add(item);
        }
        menu.addSeparator();
        menu.add(menuItem("서버 주소...", () -> {
            String text = (String) JOptionPane.showInputDialog(this, "BRouter 서버 주소입니다. PC에서 직접 돌리는 서버는 보통\nhttp://localhost:17777/brouter 입니다. 비우면 공개 서버를 씁니다.",
                    "BRouter 서버", JOptionPane.PLAIN_MESSAGE, null, null, settings.get("brouter.server", BRouter.PUBLIC));
            if (text == null) return;
            String server = text.isBlank() ? BRouter.PUBLIC : text.strip();
            if (!isServer(server)) {
                JOptionPane.showMessageDialog(this, "http:// 나 https:// 로 시작하는 주소를 적어 주세요.", TITLE, JOptionPane.WARNING_MESSAGE);
                return;
            }
            settings.set("brouter.server", server);
            restoreRouting();
        }));
        return menu;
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
            case ROUTE: return map.isRouting() ? "BRouter에서 길을 찾고 있습니다. Esc로 그만둡니다."
                    : "클릭한 곳까지 길을 따라 이어집니다(" + routeProfile().label + "). Esc나 오른쪽 클릭으로 마칩니다.";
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
    /** 고른 점과 지점에, 고른 점이 없으면 고른 선 전체에 지형 고도를 넣는다. */
    private void elevate() {
        Gpx gpx = editor.gpx();
        Picks picks = editor.hasSelection() ? editor.picked()
                : editor.active() == null || editor.active().size() == 0 ? Picks.NONE : Picks.range(editor.line(), 0, editor.active().size() - 1);
        List<Point> all = Edits.points(gpx, picks);
        if (all.isEmpty()) return;
        List<Point> missing = all.stream().filter(p -> p.ele() == null).toList();
        Boolean onlyMissing = Dialogs.elevation(this, all.size(), missing.size());
        if (onlyMissing == null) return;
        List<Point> points = onlyMissing ? missing : all;
        int zoom = Terrain.zoom(points);

        JProgressBar bar = new JProgressBar();
        JButton cancel = new JButton("취소");
        JPanel form = new JPanel(new BorderLayout(0, 10));
        form.setBorder(BorderFactory.createEmptyBorder(16, 20, 14, 20));
        form.add(new JLabel("지형 자료를 받고 있습니다."), BorderLayout.NORTH);
        form.add(bar);
        JPanel south = new JPanel();
        south.add(cancel);
        form.add(south, BorderLayout.SOUTH);
        // 받는 동안 선이 바뀌지 않도록 다른 일을 막아 둔다.
        JDialog dialog = new JDialog(this, "고도 입히기", true);
        dialog.setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        dialog.add(form);
        dialog.pack();
        dialog.setSize(Math.max(340, dialog.getWidth()), dialog.getHeight());
        dialog.setLocationRelativeTo(this);
        SwingWorker<List<Double>, Void> worker = new SwingWorker<>() {
            @Override
            protected List<Double> doInBackground() throws Exception {
                return Terrain.elevations(points, zoom, terrain, this::setProgress);
            }

            @Override
            protected void done() {
                dialog.dispose();
            }
        };
        worker.addPropertyChangeListener(e -> bar.setValue(worker.getProgress()));
        cancel.addActionListener(e -> worker.cancel(true));
        dialog.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                worker.cancel(true);
            }
        });
        worker.execute();
        dialog.setVisible(true);
        if (worker.isCancelled()) return;
        try {
            editor.applyKeeping(Edits.elevate(gpx, picks, worker.get(), onlyMissing));
            status.setText(String.format("점 %,d개에 지형 고도를 넣었습니다.", points.size())
                    + (zoom < Terrain.ZOOM ? " 지역이 넓어 덜 자세한 자료를 썼습니다." : "") + " Ctrl+Z로 되돌립니다.");
        } catch (ExecutionException e) {
            JOptionPane.showMessageDialog(this, "고도를 넣지 못했습니다. 인터넷 연결을 확인하고 다시 해 보세요.\n\n"
                    + (e.getCause().getMessage() == null ? e.getCause().toString() : e.getCause().getMessage()), TITLE, JOptionPane.WARNING_MESSAGE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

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
    void open(List<Path> all) {
        List<Path> mapPaths = all.stream().filter(MainFrame::isMapFile).toList();
        List<Path> paths = all.stream().filter(p -> !isMapFile(p) && !isThemeFile(p)).toList();
        all.stream().filter(MainFrame::isThemeFile).findFirst().ifPresent(this::openTheme);
        if (!paths.isEmpty()) openGpx(paths);
        if (!mapPaths.isEmpty()) openMaps(mapPaths);
    }

    private void openGpx(List<Path> paths) {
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
                    // 지도나 테마 파일만 놓았으면 편집 중인 내용은 그대로다.
                    if (paths.stream().allMatch(p -> isMapFile(p) || isThemeFile(p)) || confirmDiscard()) open(paths);
                });
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
