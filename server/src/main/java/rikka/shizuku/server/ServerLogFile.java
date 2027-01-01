package rikka.shizuku.server;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

/** Matches open_manager_log in starter.cpp even before either file exists. */
final class ServerLogFile {
    private final File[] candidates;
    private int preferred;

    ServerLogFile(File android, String pkg) {
        candidates = new File[] {
                new File(android, "data/" + pkg + "/files/starter.log"),
                new File(android, "media/" + pkg + "/starter.log")
        };
    }

    void append(String line) throws IOException {
        for (int i = 0; i < candidates.length; i++) {
            int index = (preferred + i) % candidates.length;
            File target = candidates[index];
            try {
                File parent = target.getParentFile();
                if (!parent.isDirectory()) parent.mkdirs();
                try (FileWriter writer = new FileWriter(target, true)) {
                    writer.write(line);
                }
                preferred = index;
                return;
            } catch (IOException | SecurityException failure) {
                // Existence does not imply write access. Retry both on the next
                // event if storage is still locked or its mount has changed.
                if (i == candidates.length - 1) throw failure;
            }
        }
    }

    static String format(String attempt, String message) {
        if (attempt.isEmpty()) return message + "\n";
        String prefix = attempt + " ";
        return prefix + message.replace("\n", "\n" + prefix) + "\n";
    }
}
