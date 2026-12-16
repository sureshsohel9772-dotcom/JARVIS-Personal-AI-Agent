package com.jarvis.ai;

import android.content.Context;
import com.jarvis.ai.TaskModels.TaskRecord;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Durable atomic JSON persistence for TaskEngine state, FIFO queue, and task history,
 * backed by verified redundant .bak backup copies so state survives crashes, restarts, and updates.
 */
public class TaskStateStore {

    private static final String TASKS_DIR_NAME = "jarvis_tasks";
    private static final String STATE_FILE_NAME = "task_engine_state.json";
    private static final String BACKUP_SUFFIX = ".bak";
    private static final String TEMP_SUFFIX = ".tmp";
    private static final int MAX_HISTORY_TASKS = 20;

    private final File stateDir;
    private final Object ioLock = new Object();

    public static final class PersistedState {
        public final TaskRecord activeTask;
        public final List<TaskRecord> queuedTasks;
        public final List<TaskRecord> historyTasks;

        public PersistedState(
            TaskRecord activeTask,
            List<TaskRecord> queuedTasks,
            List<TaskRecord> historyTasks
        ) {
            this.activeTask = activeTask;
            this.queuedTasks = queuedTasks != null ? queuedTasks : new ArrayList<>();
            this.historyTasks = historyTasks != null ? historyTasks : new ArrayList<>();
        }
    }

    public TaskStateStore(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("Context is required.");
        }
        this.stateDir = new File(context.getApplicationContext().getFilesDir(), TASKS_DIR_NAME);
    }

    public TaskStateStore(File stateDir) {
        if (stateDir == null) {
            throw new IllegalArgumentException("State directory is required.");
        }
        this.stateDir = stateDir;
    }

    public void save(TaskRecord activeTask, List<TaskRecord> queuedTasks, List<TaskRecord> historyTasks) {
        synchronized (ioLock) {
            if (!stateDir.exists() && !stateDir.mkdirs()) {
                return;
            }
            JSONObject root = new JSONObject();
            try {
                if (activeTask != null) {
                    root.put("activeTask", activeTask.toJson());
                } else {
                    root.put("activeTask", JSONObject.NULL);
                }

                JSONArray qArr = new JSONArray();
                if (queuedTasks != null) {
                    for (TaskRecord task : queuedTasks) {
                        if (task != null) {
                            qArr.put(task.toJson());
                        }
                    }
                }
                root.put("queuedTasks", qArr);

                JSONArray hArr = new JSONArray();
                if (historyTasks != null) {
                    int start = Math.max(0, historyTasks.size() - MAX_HISTORY_TASKS);
                    for (int i = start; i < historyTasks.size(); i++) {
                        TaskRecord task = historyTasks.get(i);
                        if (task != null) {
                            hArr.put(task.toJson());
                        }
                    }
                }
                root.put("historyTasks", hArr);

                String serialized = root.toString(2);
                byte[] expectedBytes = serialized.getBytes(StandardCharsets.UTF_8);
                String expectedSha = ProjectRepository.computeSha256Hex(expectedBytes);

                File dest = new File(stateDir, STATE_FILE_NAME);
                File tmp = new File(stateDir, STATE_FILE_NAME + TEMP_SUFFIX);
                File bak = new File(stateDir, STATE_FILE_NAME + BACKUP_SUFFIX);

                writeBytesSynced(tmp, expectedBytes);
                if (!tmp.exists() || tmp.length() != expectedBytes.length
                    || !expectedSha.equalsIgnoreCase(ProjectRepository.computeSha256Hex(tmp))) {
                    deleteQuietly(tmp);
                    return;
                }

                // Back up previous verified state BEFORE replacing dest
                boolean hadValidDest = dest.exists() && parseValidState(dest) != null;
                if (hadValidDest) {
                    writeBackupCopy(dest, bak);
                }

                if (!replaceSafe(tmp, dest, bak)) {
                    deleteQuietly(tmp);
                    return;
                }

                if (!dest.exists() || dest.length() != expectedBytes.length
                    || !expectedSha.equalsIgnoreCase(ProjectRepository.computeSha256Hex(dest))) {
                    if (hadValidDest && bak.exists()) {
                        copyFileSynced(bak, dest);
                    }
                    return;
                }

                writeBackupCopy(dest, bak);
            } catch (IOException | JSONException | SecurityException ignored) {
                deleteQuietly(new File(stateDir, STATE_FILE_NAME + TEMP_SUFFIX));
            }
        }
    }

    public PersistedState load() {
        synchronized (ioLock) {
            cleanupOrphanTemps();
            File file = new File(stateDir, STATE_FILE_NAME);
            File bak = new File(stateDir, STATE_FILE_NAME + BACKUP_SUFFIX);

            if (file.exists()) {
                PersistedState primary = parseValidState(file);
                if (primary != null) {
                    return primary;
                }
            }
            if (bak.exists()) {
                PersistedState backup = parseValidState(bak);
                if (backup != null) {
                    try {
                        copyFileSynced(bak, file);
                    } catch (IOException ignored) {
                    }
                    return backup;
                }
            }
            return new PersistedState(null, new ArrayList<>(), new ArrayList<>());
        }
    }

    private PersistedState parseValidState(File file) {
        if (file == null || !file.exists() || !file.isFile() || file.length() <= 0L) {
            return null;
        }
        try {
            String raw = readUtf8(file);
            JSONObject root = new JSONObject(raw);
            TaskRecord active = root.isNull("activeTask")
                ? null
                : TaskRecord.fromJson(root.optJSONObject("activeTask"));

            List<TaskRecord> queued = new ArrayList<>();
            JSONArray qArr = root.optJSONArray("queuedTasks");
            if (qArr != null) {
                for (int i = 0; i < qArr.length(); i++) {
                    TaskRecord t = TaskRecord.fromJson(qArr.optJSONObject(i));
                    if (t != null) {
                        queued.add(t);
                    }
                }
            }

            List<TaskRecord> history = new ArrayList<>();
            JSONArray hArr = root.optJSONArray("historyTasks");
            if (hArr != null) {
                for (int i = 0; i < hArr.length(); i++) {
                    TaskRecord t = TaskRecord.fromJson(hArr.optJSONObject(i));
                    if (t != null) {
                        history.add(t);
                    }
                }
            }

            return new PersistedState(active, queued, history);
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    private void cleanupOrphanTemps() {
        if (!stateDir.exists() || !stateDir.isDirectory()) {
            return;
        }
        File[] files = stateDir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.getName().endsWith(TEMP_SUFFIX) || f.getName().endsWith(".old")) {
                f.delete();
            }
        }
    }

    private static void writeBackupCopy(File src, File bak) throws IOException {
        if (!src.exists() || src.length() <= 0L) {
            return;
        }
        String srcSha = ProjectRepository.computeSha256Hex(src);
        File bakTmp = new File(bak.getParentFile(), bak.getName() + TEMP_SUFFIX);
        deleteQuietly(bakTmp);
        copyFileSynced(src, bakTmp);
        if (!srcSha.equalsIgnoreCase(ProjectRepository.computeSha256Hex(bakTmp))) {
            deleteQuietly(bakTmp);
            throw new IOException("Task state backup SHA-256 mismatch.");
        }
        if (!bakTmp.renameTo(bak)) {
            File oldBak = new File(bak.getParentFile(), bak.getName() + ".old");
            deleteQuietly(oldBak);
            if (bak.exists() && bak.renameTo(oldBak)) {
                if (bakTmp.renameTo(bak)) {
                    deleteQuietly(oldBak);
                    return;
                }
                oldBak.renameTo(bak);
            }
            deleteQuietly(bakTmp);
        }
    }

    private static boolean replaceSafe(File tmp, File dest, File bak) {
        if (tmp.renameTo(dest)) {
            return true;
        }
        if (!dest.exists()) {
            return false;
        }
        File swapOld = new File(dest.getParentFile(), dest.getName() + ".old");
        deleteQuietly(swapOld);
        if (dest.renameTo(swapOld)) {
            if (tmp.renameTo(dest)) {
                deleteQuietly(swapOld);
                return true;
            }
            swapOld.renameTo(dest);
            return false;
        }
        if (bak != null && bak.exists() && bak.length() > 0L) {
            if (dest.delete() && tmp.renameTo(dest)) {
                return true;
            }
        }
        return false;
    }

    private static void writeBytesSynced(File dest, byte[] bytes) throws IOException {
        try (FileOutputStream out = new FileOutputStream(dest)) {
            out.write(bytes);
            out.getFD().sync();
        }
    }

    private static void copyFileSynced(File src, File dst) throws IOException {
        byte[] buffer = new byte[4096];
        try (InputStream in = new BufferedInputStream(new FileInputStream(src));
             FileOutputStream out = new FileOutputStream(dst)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.getFD().sync();
        }
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            file.delete();
        }
    }
}
