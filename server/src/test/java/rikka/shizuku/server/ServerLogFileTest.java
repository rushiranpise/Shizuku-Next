package rikka.shizuku.server;

import static org.junit.Assert.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collections;

public class ServerLogFileTest {
    @Rule public final TemporaryFolder android = new TemporaryFolder();

    @Test public void serverFirstUsesDataEvenWithStaleMediaLog() throws IOException {
        File media = new File(android.newFolder("media", "pkg"), "starter.log");
        assertTrue(media.createNewFile());
        new ServerLogFile(android.getRoot(), "pkg").append("server\n");
        File data = new File(android.getRoot(), "data/pkg/files/starter.log");
        assertEquals(Collections.singletonList("server"), Files.readAllLines(data.toPath()));
        assertEquals(0, media.length());
    }

    @Test public void unavailableDataFallsBackAndBothAreRetriedAfterUnlock() throws IOException {
        ServerLogFile log = new ServerLogFile(android.getRoot(), "pkg");
        android.newFile("data");
        File blocked = android.newFile("media");
        assertThrows(IOException.class, () -> log.append("locked\n"));
        assertTrue(blocked.delete());
        log.append("unlocked\n");
        File media = new File(android.getRoot(), "media/pkg/starter.log");
        assertEquals(Collections.singletonList("unlocked"), Files.readAllLines(media.toPath()));
        assertTrue(media.delete());
        assertTrue(media.mkdir());
        assertTrue(new File(android.getRoot(), "data").delete());
        log.append("changed\n");
        File data = new File(android.getRoot(), "data/pkg/files/starter.log");
        assertEquals(Collections.singletonList("changed"), Files.readAllLines(data.toPath()));
    }

    @Test public void failureStackTraceKeepsAttemptOnEveryLine() {
        assertEquals("[123-4] failed\n[123-4] frame\n",
                ServerLogFile.format("[123-4]", "failed\nframe"));
        assertEquals("legacy\n", ServerLogFile.format("", "legacy"));
    }
}
