package com.example.mall;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;


public final class Evidence {

    private Evidence() {
    }

    public static void write(String name, List<String> lines) {
        Path dir = Path.of("docs", "evidence");
        try {
            Files.createDirectories(dir);
            String header = "# " + name + "\n"
                    + "# time=" + Instant.now() + "\n"
                    + "# java=" + System.getProperty("java.version")
                    + " os=" + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                    + " cores=" + Runtime.getRuntime().availableProcessors() + "\n";
            Files.writeString(dir.resolve(name + ".txt"), header + String.join("\n", lines) + "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
