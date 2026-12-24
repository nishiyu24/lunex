package com.nishiyu.lunex.common.util;

import com.nishiyu.lunex.common.Config;
import net.neoforged.fml.loading.FMLPaths;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;

public class WorkspaceManager {
    private static final long EXPIRATION_DAYS = 30;
    private static final String LIFESPAN_FILE = WorkspaceFiles.LIFESPAN;

    /** ワークスペースのフォルダーが並ぶ場所（ゲームのフォルダーの下。設定 {@code workspaceDirectory}）。場所はここだけで決める（S-1）。 */
    public static Path getBaseDir() {
        return FMLPaths.GAMEDIR.get().resolve(Config.WORKSPACE_DIR.get()).toAbsolutePath().normalize();
    }

    public static void initializeWorkspace(String workspaceId) {
        if (workspaceId == null || workspaceId.isEmpty()) return;
        Path wsPath = getBaseDir().resolve(workspaceId);
        try {
            if (!Files.exists(wsPath)) {
                Files.createDirectories(wsPath);
            }
            updateAccessTime(workspaceId);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static void updateAccessTime(String workspaceId) {
        if (workspaceId == null || workspaceId.isEmpty()) return;
        Path wsPath = getBaseDir().resolve(workspaceId);

        if (Files.exists(wsPath) && Files.isDirectory(wsPath)) {
            Path lifespanFile = wsPath.resolve(LIFESPAN_FILE);
            try {
                if (!Files.exists(lifespanFile)) {
                    Files.createFile(lifespanFile);
                    try {
                        Files.setAttribute(lifespanFile, "dos:hidden", true);
                    } catch (UnsupportedOperationException | IllegalArgumentException ignored) {
                    }
                }
                Files.setLastModifiedTime(lifespanFile, FileTime.from(Instant.now()));
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    public static void cleanOldWorkspaces() {
        Path baseDir = getBaseDir();
        if (!Files.exists(baseDir) || !Files.isDirectory(baseDir)) return;

        Instant threshold = Instant.now().minus(EXPIRATION_DAYS, ChronoUnit.DAYS);

        try {
            Files.list(baseDir).forEach(workspacePath -> {
                if (Files.isDirectory(workspacePath)) {
                    try {
                        Path lifespanFile = workspacePath.resolve(LIFESPAN_FILE);
                        Instant lastAccess;

                        if (Files.exists(lifespanFile)) {
                            lastAccess = Files.getLastModifiedTime(lifespanFile).toInstant();
                        } else {
                            lastAccess = Files.getLastModifiedTime(workspacePath).toInstant();
                        }

                        if (lastAccess.isBefore(threshold)) {
                            deleteDirectoryRecursively(workspacePath);
                            System.out.println("[Lunex] Deleted expired workspace: " + workspacePath.getFileName());
                        }
                    } catch (IOException e) {
                        e.printStackTrace();
                    }
                }
            });
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void deleteDirectoryRecursively(Path path) throws IOException {
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder())
                    .map(Path::toFile)
                    .forEach(File::delete);
        }
    }
}