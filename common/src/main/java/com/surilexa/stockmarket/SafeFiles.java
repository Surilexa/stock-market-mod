package com.surilexa.stockmarket;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Saving files so a crash or a full disk can't leave half of one behind, and daily backup copies.
 */
public final class SafeFiles {
    private SafeFiles() {}

    public static void write(Path file, String text) throws IOException {
        Path dir = file.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = dir.resolve(file.getFileName() + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static boolean backupDaily(Path file, Path backups, LocalDate today, int keep) throws IOException {
        if (!Files.exists(file)) return false;
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot < 0 ? name : name.substring(0, dot);
        String ext = dot < 0 ? "" : name.substring(dot);
        Path copy = backups.resolve(base + "-" + today + ext);
        if (Files.exists(copy)) return false;
        Files.createDirectories(backups);
        Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
        List<Path> all = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(backups, base + "-????-??-??" + ext)) {
            files.forEach(all::add);
        }
        all.sort(null);
        for (int i = 0; i < all.size() - keep; i++) Files.deleteIfExists(all.get(i));
        return true;
    }
}
