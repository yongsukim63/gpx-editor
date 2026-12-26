package com.example.gpxeditor;

import java.nio.file.Path;
import java.util.Arrays;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public class App {
    public static void main(String[] args) {
        // 일부 그래픽 드라이버에서 Java의 Direct3D 가속이 JVM을 강제 종료시키므로 끈다.
        System.setProperty("sun.java2d.d3d", "false");
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception e) {
                // 기본 모양으로 계속 실행한다.
            }
            MainFrame frame = new MainFrame(Path.of(System.getProperty("user.home"), ".gpx-editor", "tiles"));
            frame.setVisible(true);
            if (args.length > 0) frame.open(Arrays.stream(args).map(Path::of).toList());
        });
    }
}
