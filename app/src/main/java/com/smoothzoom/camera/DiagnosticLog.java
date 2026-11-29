package com.smoothzoom.camera;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Local, app-private diagnostic log. It records camera state only, never image data. */
final class DiagnosticLog {
    private final File file;
    private final SimpleDateFormat formatter = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);

    DiagnosticLog(Context context) {
        File directory = new File(context.getFilesDir(), "diagnostics");
        if (!directory.exists()) directory.mkdirs();
        file = new File(directory, "camera-session-" + System.currentTimeMillis() + ".log");
        write("Session started; app=" + context.getPackageName()
                + "; android=" + android.os.Build.VERSION.SDK_INT
                + "; device=" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL);
    }

    synchronized void write(String message) {
        String line = formatter.format(new Date()) + "  " + message + "\n";
        try (FileOutputStream output = new FileOutputStream(file, true)) {
            output.write(line.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // Logging must never crash the camera flow.
        }
    }

    File getFile() { return file; }
}
