package com.example.gpxeditor;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

public class App {
    private static final long LIMIT_MB = 1024;

    public static void main(String[] args) {
        if (restartWithLimit(args)) return;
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

    /**
     * Java는 PC 메모리의 1/4까지 늘려 쓰는데, 큰 지도 파일을 그리다 PC의 메모리가 바닥나면 앱이 강제로 꺼진다.
     * 실행할 때 상한(-Xmx)을 주지 않았으면 1GB로 정해 다시 실행한다. 다시 실행했으면 true.
     */
    private static boolean restartWithLimit(String[] args) {
        if (ManagementFactory.getRuntimeMXBean().getInputArguments().stream().anyMatch(a -> a.startsWith("-Xmx"))) return false;
        if (Runtime.getRuntime().maxMemory() <= LIMIT_MB << 20) return false;
        List<String> command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx" + LIMIT_MB + "m", "-cp", System.getProperty("java.class.path"), App.class.getName()));
        command.addAll(Arrays.asList(args));
        try {
            new ProcessBuilder(command).inheritIO().start();
            return true;
        } catch (IOException e) {
            return false; // 상한 없이 그대로 실행한다.
        }
    }
}
