package me.glaremasters.guilds.database;

import com.google.gson.Gson;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Utility methods for JSON persistence files.
 */
public final class JsonFileUtils {

    private JsonFileUtils() {
        throw new UnsupportedOperationException("This is a utility class and cannot be instantiated");
    }

    public static <T> T readJson(File file, Gson gson, Class<T> type) throws IOException {
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return gson.fromJson(reader, type);
        }
    }

    public static <T> T readJson(File file, Gson gson, Class<T> type, String description) throws IOException {
        try {
            return readJson(file, gson, type);
        } catch (IOException ex) {
            throw new IOException("Failed to read " + description + " JSON file: " + file.getAbsolutePath(), ex);
        } catch (RuntimeException ex) {
            throw new IOException("Failed to parse " + description + " JSON file: " + file.getAbsolutePath(), ex);
        }
    }

    public static <T> T readJson(File file, Gson gson, Type type) throws IOException {
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            return gson.fromJson(reader, type);
        }
    }

    public static <T> T readJson(File file, Gson gson, Type type, String description) throws IOException {
        try {
            return readJson(file, gson, type);
        } catch (IOException ex) {
            throw new IOException("Failed to read " + description + " JSON file: " + file.getAbsolutePath(), ex);
        } catch (RuntimeException ex) {
            throw new IOException("Failed to parse " + description + " JSON file: " + file.getAbsolutePath(), ex);
        }
    }

    public static void writeAtomically(File file, String data) throws IOException {
        Path target = file.toPath();
        Path parent = target.getParent();

        if (parent != null) {
            Files.createDirectories(parent);
        }

        Path tempFile = parent == null
                ? Files.createTempFile(target.getFileName().toString(), ".tmp")
                : Files.createTempFile(parent, target.getFileName().toString(), ".tmp");

        try {
            Files.write(tempFile, data.getBytes(StandardCharsets.UTF_8));
            moveReplacing(tempFile, target);
        } catch (IOException | RuntimeException ex) {
            try {
                Files.deleteIfExists(tempFile);
            } catch (IOException | RuntimeException deleteEx) {
                ex.addSuppressed(deleteEx);
            }
            throw ex;
        }
    }

    /**
     * Finds a record using the canonical {@code <id>.json} path, with the historical basename
     * search as a fallback for existing files that use another extension.
     */
    public static File findDataFile(File dataFolder, String id) {
        Path folder = dataFolder.toPath().toAbsolutePath().normalize();
        Path canonicalPath = folder.resolve(id + ".json").normalize();
        if (folder.equals(canonicalPath.getParent())) {
            File canonicalFile = canonicalPath.toFile();
            if (canonicalFile.exists()) return canonicalFile;
        }

        File[] files = dataFolder.listFiles();
        if (files == null) return null;
        for (File file : files) {
            if (com.google.common.io.Files.getNameWithoutExtension(file.getName()).equals(id)) return file;
        }
        return null;
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
