package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Line;
import com.example.gpxeditor.Gpx.Point;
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
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JOptionPane;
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
    private final JToggleButton draw = new JToggleButton("경로 그리기");
    private final JToggleButton waypoint = new JToggleButton("지점 추가");
    /** 읽어 온 문서의 파일 이름. 여러 파일을 열었을 때 선이 어느 파일에서 왔는지 보여 준다. */
    private final Map<Document, String> sources = new WeakHashMap<>();
    private boolean showSources;
    private Gpx listed;
    private boolean updating;
    /** 저장할 파일. 아직 없으면 null. */
    private Path file;
    private File folder;

    MainFrame(Path cache) {
        super(TITLE);
        map = new MapView(editor, cache);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new ItemRenderer());
        // 목록에 딸린 복사/붙이기 단축키가 메뉴의 단축키를 가로채지 않게 한다.
        list.setTransferHandler(null);
        list.addListSelectionListener(e -> {
            int i = list.getSelectedIndex();
            if (!updating && i >= 0 && i < editor.gpx().lines().size() && i != editor.line()) editor.select(i, -1, -1);
        });
        list.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) showItem(list.getSelectedIndex());
            }
        });
        buildMenus();
        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT, map, new ElevationView(editor));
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
        Action open = action("열기...", "ctrl O", always, this::chooseOpen);
        Action save = action("저장", "ctrl S", editor::isDirty, this::save);
        Action undo = action("되돌리기", "ctrl Z", editor::canUndo, editor::undo);
        Action redo = action("다시 실행", "ctrl Y", editor::canRedo, editor::redo);
        Action delete = action("고른 점 삭제", "DELETE", editor::hasPoints, editor::deletePoints);
        Action all = action("전체 보기", "ctrl 0", always, map::showAll);

        JMenu fileMenu = new JMenu("파일");
        fileMenu.add(action("새로 만들기", "ctrl N", always, () -> {
            if (confirmDiscard()) load(Gpx.EMPTY, null);
        }));
        fileMenu.add(open);
        Action add = action("GPX 더하기...", "ctrl shift O", always, () -> append(chooseOpenFiles()));
        fileMenu.add(add);
        fileMenu.addSeparator();
        fileMenu.add(save);
        fileMenu.add(action("다른 이름으로 저장...", "ctrl shift S", always, this::saveAs));
        fileMenu.add(action("고른 선만 저장...", "ctrl E", () -> editor.active() != null && editor.active().size() > 0, this::exportLine));

        JMenu edit = new JMenu("편집");
        edit.add(undo);
        edit.add(redo);
        edit.addSeparator();
        Action cut = action("잘라 내기", "ctrl X", editor::hasPoints, () -> {
            editor.cut();
            showCopied();
        });
        Action copy = action("복사", "ctrl C", () -> editor.active() != null && editor.active().size() > 0, () -> {
            editor.copy();
            showCopied();
        });
        Action paste = action("새 선으로 붙이기", "ctrl V", () -> editor.clip() != null, editor::pasteAsNewLine);
        Action pasteEnd = action("고른 선 끝에 붙이기", "ctrl shift V", () -> editor.clip() != null && editor.active() != null, () -> editor.pasteInto(-1));
        for (Action a : List.of(cut, copy, paste, pasteEnd)) edit.add(a);
        edit.addSeparator();
        edit.add(delete);
        edit.add(action("고른 점 삭제하고 앞뒤 잇기", "shift DELETE", () -> editor.hasPoints() && editor.isMiddle(), editor::deleteAndConnect));
        edit.add(action("고른 범위만 남기기", null, () -> editor.hasPoints() && editor.to() > editor.from(), editor::cropToSelection));
        edit.addSeparator();
        edit.add(action("새 선 그리기", null, always, () -> {
            editor.select(-1, -1, -1);
            map.setMode(MapView.Mode.DRAW);
        }));
        edit.add(action("이름 바꾸기...", "F2", () -> list.getSelectedIndex() >= 0, this::rename));
        edit.add(action("방향 뒤집기", null, hasLine, () -> replaceLine(Edits.reverse(editor.active()))));
        edit.add(action("점 줄이기...", null, hasLine, this::simplify));
        edit.add(action("목록의 다음 선과 잇기", null, () -> editor.active() != null && editor.line() + 1 < editor.gpx().lines().size(),
                () -> editor.apply(Edits.joinNext(editor.gpx(), editor.line()), editor.line(), -1, -1)));
        edit.add(action("선 또는 지점 삭제", null, () -> list.getSelectedIndex() >= 0, () -> {
            int i = list.getSelectedIndex(), lines = editor.gpx().lines().size();
            if (i < lines) editor.deleteLine();
            else map.deleteWaypoint(i - lines);
        }));

        JMenu view = new JMenu("보기");
        ButtonGroup group = new ButtonGroup();
        for (MapSource source : MapSource.values()) {
            JRadioButtonMenuItem item = new JRadioButtonMenuItem(source.label, source == MapSource.OSM);
            item.addActionListener(e -> map.setSource(source));
            group.add(item);
            view.add(item);
        }
        view.addSeparator();
        view.add(all);
        view.add(action("확대", "PAGE_UP", always, () -> map.zoomBy(1, map.getWidth() / 2.0, map.getHeight() / 2.0)));
        view.add(action("축소", "PAGE_DOWN", always, () -> map.zoomBy(-1, map.getWidth() / 2.0, map.getHeight() / 2.0)));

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
        tools.add(all);
        tools.addSeparator();
        draw.addActionListener(e -> map.setMode(draw.isSelected() ? MapView.Mode.DRAW : MapView.Mode.SELECT));
        waypoint.addActionListener(e -> map.setMode(waypoint.isSelected() ? MapView.Mode.WAYPOINT : MapView.Mode.SELECT));
        tools.add(draw);
        tools.add(waypoint);
        for (Component c : tools.getComponents()) c.setFocusable(false);
        add(tools, BorderLayout.NORTH);

        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ESCAPE"), "select");
        getRootPane().getActionMap().put("select", action("선택", null, always, () -> map.setMode(MapView.Mode.SELECT)));
    }

    // ---- 화면 맞추기 ----

    private void update() {
        updating = true;
        Gpx gpx = editor.gpx();
        if (listed != gpx) {
            int selected = list.getSelectedIndex() - (listed == null ? 0 : listed.lines().size());
            listed = gpx;
            Set<String> names = new HashSet<>();
            for (Line line : gpx.lines()) names.addAll(sourcesOf(line));
            showSources = names.size() > 1;
            items.clear();
            gpx.lines().forEach(items::addElement);
            gpx.waypoints().forEach(items::addElement);
            if (editor.line() < 0 && selected >= 0 && selected < gpx.waypoints().size()) list.setSelectedIndex(gpx.lines().size() + selected);
        }
        boolean waypointSelected = list.getSelectedIndex() >= gpx.lines().size();
        if (editor.line() >= 0 && !waypointSelected) list.setSelectedIndex(editor.line());
        else if (!waypointSelected) list.clearSelection();
        updating = false;
        draw.setSelected(map.mode() == MapView.Mode.DRAW);
        waypoint.setSelected(map.mode() == MapView.Mode.WAYPOINT);
        updates.forEach(Runnable::run);
        setTitle((editor.isDirty() ? "* " : "") + (file == null ? "제목 없음" : file.getFileName()) + " - " + TITLE);
        status.setText(statusText());
    }

    private void showCopied() {
        status.setText(String.format("점 %,d개를 복사했습니다. Ctrl+V: 새 선으로 붙이기, Ctrl+Shift+V: 고른 선 끝에 붙이기", editor.clip().size()));
    }

    private Set<String> sourcesOf(Line line) {
        Set<Document> documents = new HashSet<>();
        for (Point p : line.points()) if (p.xml() != null) documents.add(p.xml().getOwnerDocument());
        Set<String> names = new HashSet<>();
        for (Document d : documents) if (sources.containsKey(d)) names.add(sources.get(d));
        return names;
    }

    private String statusText() {
        if (map.mode() == MapView.Mode.DRAW) return "지도를 클릭하면 점이 이어집니다. Esc나 오른쪽 클릭으로 마칩니다.";
        if (map.mode() == MapView.Mode.WAYPOINT) return "지점을 넣을 곳을 클릭하세요. Esc로 취소합니다.";
        Line line = editor.active();
        if (line == null) return "GPX 파일을 열거나 창에 끌어다 놓으세요. '경로 그리기'로 새로 만들 수도 있습니다.";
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
                setText("━ " + (line.name().isEmpty() ? "(이름 없음)" : line.name()) + String.format("  %.2f km", line.meters() / 1000) + sourceText(line));
                if (!selected) setForeground(MapView.COLORS[index % MapView.COLORS.length]);
            } else if (value instanceof Waypoint w) {
                setText("● " + (w.name().isEmpty() ? "(이름 없음)" : w.name()));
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
        int i = list.getSelectedIndex(), lines = editor.gpx().lines().size();
        if (i >= lines) {
            map.renameWaypoint(i - lines);
            return;
        }
        String name = (String) JOptionPane.showInputDialog(this, "선 이름", "이름 바꾸기", JOptionPane.PLAIN_MESSAGE, null, null, editor.active().name());
        if (name != null) replaceLine(Edits.rename(editor.active(), name.strip()));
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
        list.clearSelection();
        map.setMode(MapView.Mode.SELECT);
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
