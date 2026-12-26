package com.example.gpxeditor;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

/** 다음에 켤 때도 쓸 설정. 읽거나 쓰지 못해도 앱은 기본값으로 돌아간다. */
final class Settings {
    private final Path file;
    private final Properties values = new Properties();

    Settings(Path file) {
        this.file = file;
        if (!Files.exists(file)) return;
        try (Reader in = Files.newBufferedReader(file)) {
            values.load(in);
        } catch (IOException | IllegalArgumentException e) {
            values.clear();
        }
    }

    String get(String key, String fallback) {
        return values.getProperty(key, fallback);
    }

    List<String> list(String key) {
        return get(key, "").lines().filter(s -> !s.isBlank()).toList();
    }

    void set(String key, String value) {
        if (value.equals(values.setProperty(key, value))) return;
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (Writer out = Files.newBufferedWriter(file)) {
                values.store(out, null);
            }
        } catch (IOException e) {
            // 이번에 켜 둔 동안에는 그대로 쓰인다.
        }
    }
}
