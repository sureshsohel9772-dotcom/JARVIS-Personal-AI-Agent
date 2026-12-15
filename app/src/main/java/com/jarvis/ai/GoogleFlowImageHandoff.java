package com.jarvis.ai;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Publishes a verified project image into the Android Pictures collection so
 * Google Flow's system image picker can select that exact scene image.
 * The original project artifact is never moved or modified.
 */
public final class GoogleFlowImageHandoff {
    private final Context context;

    public GoogleFlowImageHandoff(Context context) {
        if (context == null) throw new IllegalArgumentException("Context is required.");
        this.context = context.getApplicationContext();
    }

    public Uri publishSceneImage(File source, int sceneNumber) throws IOException {
        if (source == null || !source.isFile() || !source.canRead() || source.length() <= 0L) {
            throw new IOException("Verified scene image is not readable.");
        }
        if (sceneNumber < 1) throw new IOException("Scene number must be positive.");

        String lower = source.getName().toLowerCase(Locale.ROOT);
        String extension = lower.endsWith(".jpg") || lower.endsWith(".jpeg") ? ".jpg"
            : (lower.endsWith(".webp") ? ".webp" : ".png");
        String mime = ".jpg".equals(extension) ? "image/jpeg"
            : (".webp".equals(extension) ? "image/webp" : "image/png");
        String displayName = String.format(Locale.US, "JARVIS_Flow_Scene_%04d%s", sceneNumber, extension);

        ContentResolver resolver = context.getContentResolver();
        // Make Resume idempotent: remove any previous handoff copy for this scene
        // before publishing the current verified source image.
        try (android.database.Cursor existing = resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media._ID},
                MediaStore.Images.Media.DISPLAY_NAME + " = ?",
                new String[]{displayName},
                null)) {
            if (existing != null) {
                while (existing.moveToNext()) {
                    long id = existing.getLong(0);
                    if (id > 0L) {
                        resolver.delete(android.content.ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), null, null);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Insertion below remains authoritative; a stale duplicate is not selected by JARVIS.
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Images.Media.MIME_TYPE, mime);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/JARVIS");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        } else {
            File pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            File folder = new File(pictures, "JARVIS");
            if (!folder.exists() && !folder.mkdirs()) throw new IOException("Cannot create Pictures/JARVIS.");
            values.put(MediaStore.Images.Media.DATA, new File(folder, displayName).getAbsolutePath());
        }

        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Android did not create a picker-visible image.");
        boolean complete = false;
        try (FileInputStream input = new FileInputStream(source);
             OutputStream output = resolver.openOutputStream(uri, "w")) {
            if (output == null) throw new IOException("Cannot open the picker image destination.");
            byte[] buffer = new byte[32 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            output.flush();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.Images.Media.IS_PENDING, 0);
                resolver.update(uri, ready, null, null);
            }
            complete = true;
            return uri;
        } finally {
            if (!complete) {
                try { resolver.delete(uri, null, null); } catch (RuntimeException ignored) { }
            }
        }
    }
}
