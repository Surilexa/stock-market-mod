package com.surilexa.stockmarket;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class SafeFilesTest {
    @TempDir
    Path dir;

    @Test
    void writingReplacesTheFileAndLeavesNothingElse() throws Exception {
        Path file = dir.resolve("a/accounts.json");
        SafeFiles.write(file, "one");
        SafeFiles.write(file, "two");
        assertEquals("two", Files.readString(file));
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertEquals(List.of("accounts.json"), files.map(p -> p.getFileName().toString()).toList());
        }
    }

    @Test
    void oneBackupADayAndOnlyTheNewestAreKept() throws Exception {
        Path file = dir.resolve("accounts.json");
        Path backups = dir.resolve("backups");
        Files.writeString(dir.resolve("pods.json"), "pods");
        LocalDate day = LocalDate.of(2026, 12, 1);
        for (int i = 0; i < 10; i++) {
            Files.writeString(file, "day " + i);
            assertTrue(SafeFiles.backupDaily(file, backups, day.plusDays(i), 7));
            Files.writeString(file, "later on day " + i);
            assertFalse(SafeFiles.backupDaily(file, backups, day.plusDays(i), 7), "only once a day");
        }
        SafeFiles.backupDaily(dir.resolve("pods.json"), backups, day, 7);
        try (Stream<Path> files = Files.list(backups)) {
            List<String> names = files.map(p -> p.getFileName().toString()).sorted().toList();
            assertEquals(8, names.size(), names.toString());
            assertEquals("accounts-2026-12-04.json", names.get(0));
            assertEquals("pods-2026-12-01.json", names.get(7));
        }
        assertEquals("day 9", Files.readString(backups.resolve("accounts-2026-12-10.json")));
        assertFalse(SafeFiles.backupDaily(dir.resolve("missing.json"), backups, day, 7));
    }
}
