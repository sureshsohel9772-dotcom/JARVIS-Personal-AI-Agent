package com.jarvis.ai;

import android.content.Context;
import com.jarvis.ai.TaskModels.TaskRecord;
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
 * Durable atomic JSON persistence for TaskEngine state, FIFO queue, and task history.
 */
public class TaskStateStore {

    private static final String TASKS_DIR_NAME = "jarvis_tasks";
    private static final String STATE_FILE_NAME = "task_engine_state.json";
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

                File dest = new File(stateDir, STATE_FILE_NAME);
                File tmp = new File(stateDir, STATE_FILE_NAME + ".tmp");
                try (FileOutputStream out = new FileOutputStream(tmp)) {
                    out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                    out.getFD().sync();
                }
                if (dest.exists()) {
                    dest.delete();
                }
                if (!tmp.renameTo(dest)) {
                    tmp.delete();
                }
            } catch (IOException | JSONException ignored) {
            }
        }
    }

    public PersistedState load() {
        synchronized (ioLock) {
            File file = new File(stateDir, STATE_FILE_NAME);
            if (!file.exists()) {
                return new PersistedState(null, new ArrayList<>(), new ArrayList<>());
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
                return new PersistedState(null, new ArrayList<>(), new ArrayList<>());
            }
        }
    }

    private static String readUtf8(File file) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        try (InputStream in = new FileInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }
}
