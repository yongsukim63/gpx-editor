package com.example.gpxeditor;

import com.example.gpxeditor.Gpx.Dash;
import com.example.gpxeditor.Gpx.Style;
import com.example.gpxeditor.Gpx.Waypoint;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JColorChooser;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.event.AncestorEvent;
import javax.swing.event.AncestorListener;

/** 선 모양과 지점 정보를 묻는 창. 취소하면 null을 돌려준다. */
final class Dialogs {
    private static final int[] PALETTE = {0xD32F2F, 0xE65100, 0xF9A825, 0x2E7D32, 0x00838F, 0x1565C0, 0x7B1FA2, 0xAD1457, 0x5D4037, 0x000000};

    private Dialogs() {}

    static Style style(Component parent, Style style, Color auto, int lines) {
        Integer[] color = {style.color()};
        JComboBox<String> width = new JComboBox<>();
        width.addItem("기본");
        for (int i = 1; i <= Math.max(10, style.width()); i++) width.addItem(i + " 픽셀");
        width.setSelectedIndex(style.width());
        JComboBox<Dash> dash = new JComboBox<>(Dash.values());
        dash.setSelectedItem(style.dash());
        JComponent preview = new JComponent() {
            @Override
            protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(new Color(0xE4E4E0));
                g.fillRect(0, 0, getWidth(), getHeight());
                Style s = new Style(color[0], width.getSelectedIndex(), (Dash) dash.getSelectedItem(), false);
                MapView.strokeLine(g, Symbol.shape(false, 15, getHeight() / 2.0, getWidth() - 15, getHeight() / 2.0), s,
                        color[0] == null ? auto : new Color(color[0]), false);
                g.dispose();
            }
        };
        preview.setPreferredSize(new Dimension(260, 40));
        width.addActionListener(e -> preview.repaint());
        dash.addActionListener(e -> preview.repaint());

        JPanel colors = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
        for (int rgb : PALETTE) {
            JButton button = new JButton(new Swatch(rgb));
            button.setMargin(new Insets(2, 2, 2, 2));
            button.setToolTipText(String.format("#%06X", rgb));
            button.addActionListener(e -> {
                color[0] = rgb;
                preview.repaint();
            });
            colors.add(button);
        }
        JPanel more = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
        JButton other = new JButton("다른 색...");
        other.addActionListener(e -> {
            Color chosen = JColorChooser.showDialog(preview, "선 색", color[0] == null ? auto : new Color(color[0]));
            if (chosen == null) return;
            color[0] = chosen.getRGB() & 0xFFFFFF;
            preview.repaint();
        });
        JButton reset = new JButton("기본 색으로");
        reset.addActionListener(e -> {
            color[0] = null;
            preview.repaint();
        });
        more.add(other);
        more.add(reset);

        JPanel form = new JPanel(new GridBagLayout());
        row(form, 0, "색", colors);
        row(form, 1, "", more);
        row(form, 2, "굵기", width);
        row(form, 3, "선 종류", dash);
        row(form, 4, "미리 보기", preview);
        if (lines > 1) row(form, 5, "", new JLabel("고른 선 " + lines + "개에 모두 적용합니다."));
        if (!ask(parent, form, "선 모양")) return null;
        return new Style(color[0], width.getSelectedIndex(), (Dash) dash.getSelectedItem(), style.hidden());
    }

    static Waypoint waypoint(Component parent, Waypoint w, String title) {
        JTextField name = new JTextField(w.name(), 24);
        JTextArea desc = new JTextArea(w.desc(), 4, 24);
        desc.setLineWrap(true);
        desc.setFont(name.getFont());
        List<String> syms = new ArrayList<>(List.of(""));
        for (Symbol s : Symbol.values()) syms.add(s.sym);
        // 이 앱이 모르는 아이콘이나 같은 종류의 다른 이름은 고르지 않는 한 그대로 둔다.
        if (!syms.contains(w.sym())) syms.add(w.sym());
        JComboBox<String> sym = new JComboBox<>(syms.toArray(new String[0]));
        sym.setSelectedItem(w.sym());
        sym.setMaximumRowCount(syms.size());
        sym.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                String text = (String) value;
                Symbol symbol = Symbol.of(text);
                boolean known = symbol != null && symbol.sym.equals(text);
                super.getListCellRendererComponent(list, text.isEmpty() ? "점" : known ? symbol.label : "파일에 적힌 것: " + text, index, selected, focus);
                setIcon(new SymbolIcon(symbol));
                return this;
            }
        });
        JPanel form = new JPanel(new GridBagLayout());
        row(form, 0, "이름", name);
        row(form, 1, "아이콘", sym);
        row(form, 2, "설명", new JScrollPane(desc));
        name.addAncestorListener(new AncestorListener() {
            @Override
            public void ancestorAdded(AncestorEvent e) {
                name.requestFocusInWindow();
            }

            @Override
            public void ancestorRemoved(AncestorEvent e) { }

            @Override
            public void ancestorMoved(AncestorEvent e) { }
        });
        if (!ask(parent, form, title)) return null;
        return new Waypoint(name.getText().strip(), desc.getText().strip(), (String) sym.getSelectedItem(), w.point());
    }

    /** 고도가 없는 점만 채우면 true, 모두 바꾸면 false, 그만두면 null. */
    static Boolean elevation(Component parent, int points, int missing) {
        JRadioButton fill = new JRadioButton(String.format("고도가 없는 점만 채우기 (%,d개)", missing), missing > 0);
        JRadioButton replace = new JRadioButton(String.format("모두 지형 고도로 바꾸기 (%,d개)", points), missing == 0);
        fill.setEnabled(missing > 0);
        ButtonGroup group = new ButtonGroup();
        JPanel form = new JPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        for (JRadioButton b : new JRadioButton[] {fill, replace}) {
            group.add(b);
            form.add(b);
        }
        form.add(new JLabel("<html><br>점이 있는 지역의 지형 자료를 인터넷에서 받습니다.<br>자료 간격이 30m쯤이라 뾰족한 봉우리는 실제보다 낮게 나옵니다.<br>자료: "
                + Terrain.CREDIT + "</html>"));
        return ask(parent, form, "고도 입히기") ? fill.isSelected() : null;
    }

    private static boolean ask(Component parent, JPanel form, String title) {
        String[] options = {"확인", "취소"};
        return JOptionPane.showOptionDialog(parent, form, title, JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]) == 0;
    }

    private static void row(JPanel form, int y, String label, JComponent field) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridy = y;
        c.insets = new Insets(4, 4, 4, 8);
        c.anchor = GridBagConstraints.NORTHWEST;
        form.add(new JLabel(label), c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(field, c);
    }

    private record Swatch(int rgb) implements Icon {
        @Override
        public int getIconWidth() { return 16; }

        @Override
        public int getIconHeight() { return 16; }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            g.setColor(new Color(rgb));
            g.fillRect(x, y, 16, 16);
        }
    }

    private record SymbolIcon(Symbol symbol) implements Icon {
        @Override
        public int getIconWidth() { return 26; }

        @Override
        public int getIconHeight() { return 26; }

        @Override
        public void paintIcon(Component c, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Symbol.paint(g, symbol, x + 13, y + 13);
            g.dispose();
        }
    }
}
