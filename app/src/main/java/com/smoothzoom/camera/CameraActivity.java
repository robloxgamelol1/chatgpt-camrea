package com.smoothzoom.camera;

import android.Manifest;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CaptureResult;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Range;
import android.view.Gravity;
import android.view.ScaleGestureDetector;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.camera2.interop.Camera2CameraInfo;
import androidx.camera.camera2.interop.Camera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.PendingRecording;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** First prototype: strict dual-rear-camera zoom for the Moto G Stylus 5G (2024). */
public final class CameraActivity extends ComponentActivity {
    private static final int SLIDER_STEPS = 1000;
    private static final int COLOR_BACKGROUND = Color.rgb(9, 11, 13);
    private static final int COLOR_PANEL = Color.rgb(20, 23, 26);
    private static final int COLOR_ACCENT = Color.rgb(185, 245, 108);

    private final Set<String> observedPhysicalIds = new HashSet<>();
    private DiagnosticLog diagnostics;
    private ActivityResultLauncher<String> cameraPermissionLauncher;
    private ActivityResultLauncher<String> microphonePermissionLauncher;
    private PreviewView previewView;
    private TextView stateText;
    private TextView zoomText;
    private TextView lensText;
    private SeekBar zoomSlider;
    private Button photoModeButton;
    private Button videoModeButton;
    private Button shutterButton;
    private Button galleryButton;
    private Button logButton;
    private TextView rangeText;
    private ProcessCameraProvider cameraProvider;
    private Camera camera;
    private ImageCapture imageCapture;
    private VideoCapture<Recorder> videoCapture;
    private Recording recording;
    private DualCameraProfile profile;
    private float minZoom = 0.5f;
    private float maxZoom = 1.0f;
    private float currentZoom = 1.0f;
    private Uri latestMedia;
    private String latestMediaMime;
    private boolean videoMode;
    private boolean ready;
    private boolean verifyTimeoutStarted;
    private ScaleGestureDetector scaleGestureDetector;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(COLOR_BACKGROUND);
        getWindow().setNavigationBarColor(COLOR_BACKGROUND);
        diagnostics = new DiagnosticLog(this);
        cameraPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    if (granted) initializeCamera();
                    else showFailure("Camera permission is needed to start the camera.");
                });
        microphonePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    if (granted) beginVideoRecording(true);
                    else beginVideoRecording(false);
                });

        buildInterface();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            initializeCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void buildInterface() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(COLOR_BACKGROUND);

        FrameLayout previewFrame = new FrameLayout(this);
        previewView = new PreviewView(this);
        previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        previewView.setScaleType(PreviewView.ScaleType.FILL_CENTER);
        previewFrame.addView(previewView, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(18), dp(14), dp(18), dp(14));
        TextView title = label("SMOOTH ZOOM", 12, Color.WHITE, true);
        title.setLetterSpacing(0.14f);
        topBar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        logButton = pillButton("LOG", false);
        logButton.setOnClickListener(view -> shareDiagnosticLog());
        topBar.addView(logButton);
        FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        topParams.setMargins(0, dp(12), 0, 0);
        previewFrame.addView(topBar, topParams);

        LinearLayout statusBlock = new LinearLayout(this);
        statusBlock.setOrientation(LinearLayout.VERTICAL);
        statusBlock.setPadding(dp(18), dp(12), dp(18), dp(12));
        statusBlock.setBackground(rounded(0xB50A0C0E, dp(14)));
        stateText = label("CHECKING BOTH CAMERAS", 13, Color.WHITE, true);
        lensText = label("Waiting for camera…", 11, 0xFFB9C0C4, false);
        statusBlock.addView(stateText);
        LinearLayout.LayoutParams lensParams = new LinearLayout.LayoutParams(-2, -2);
        lensParams.topMargin = dp(5);
        statusBlock.addView(lensText, lensParams);
        FrameLayout.LayoutParams statusParams = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        statusParams.setMargins(dp(16), dp(76), dp(16), 0);
        previewFrame.addView(statusBlock, statusParams);

        root.addView(previewFrame, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(16), dp(20), dp(20));
        panel.setBackground(rounded(COLOR_PANEL, dp(24)));

        LinearLayout modes = new LinearLayout(this);
        modes.setGravity(Gravity.CENTER);
        photoModeButton = modeButton("PHOTO", true);
        videoModeButton = modeButton("VIDEO", false);
        photoModeButton.setOnClickListener(view -> setMode(false));
        videoModeButton.setOnClickListener(view -> setMode(true));
        modes.addView(photoModeButton, new LinearLayout.LayoutParams(0, dp(40), 1));
        LinearLayout.LayoutParams videoParams = new LinearLayout.LayoutParams(0, dp(40), 1);
        videoParams.leftMargin = dp(8);
        modes.addView(videoModeButton, videoParams);
        panel.addView(modes);

        LinearLayout zoomRow = new LinearLayout(this);
        zoomRow.setGravity(Gravity.CENTER_VERTICAL);
        zoomText = label("1.0×", 18, Color.WHITE, true);
        zoomText.setGravity(Gravity.CENTER);
        zoomRow.addView(zoomText, new LinearLayout.LayoutParams(dp(62), dp(44)));
        zoomSlider = new SeekBar(this);
        zoomSlider.setMax(SLIDER_STEPS);
        zoomSlider.setProgressTintList(android.content.res.ColorStateList.valueOf(COLOR_ACCENT));
        zoomSlider.setThumbTintList(android.content.res.ColorStateList.valueOf(COLOR_ACCENT));
        zoomSlider.setProgress(SLIDER_STEPS);
        zoomSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) applyZoom(progressToZoom(progress));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        zoomRow.addView(zoomSlider, new LinearLayout.LayoutParams(0, dp(46), 1));
        panel.addView(zoomRow);

        LinearLayout captureRow = new LinearLayout(this);
        captureRow.setGravity(Gravity.CENTER_VERTICAL);
        galleryButton = pillButton("MEDIA", false);
        galleryButton.setEnabled(false);
        galleryButton.setAlpha(0.45f);
        galleryButton.setOnClickListener(view -> openLatestMedia());
        captureRow.addView(galleryButton, new LinearLayout.LayoutParams(dp(82), dp(44)));
        shutterButton = new Button(this);
        shutterButton.setText("");
        shutterButton.setBackground(shutterBackground(false));
        shutterButton.setEnabled(false);
        shutterButton.setOnClickListener(view -> onShutterPressed());
        LinearLayout.LayoutParams shutterParams = new LinearLayout.LayoutParams(dp(68), dp(68), 1);
        shutterParams.gravity = Gravity.CENTER;
        captureRow.addView(shutterButton, shutterParams);
        rangeText = label("0.5× — 5×", 12, 0xFFAEB5B9, false);
        rangeText.setGravity(Gravity.CENTER);
        captureRow.addView(rangeText, new LinearLayout.LayoutParams(dp(82), dp(44)));
        panel.addView(captureRow);

        TextView hint = label("PINCH OR SLIDE TO ZOOM", 10, 0xFF858E93, true);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = dp(7);
        panel.addView(hint, hintParams);
        LinearLayout.LayoutParams panelParams = new LinearLayout.LayoutParams(-1, -2);
        root.addView(panel, panelParams);

        scaleGestureDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                applyZoom(clamp(currentZoom * detector.getScaleFactor(), minZoom, maxZoom));
                return true;
            }
        });
        previewView.setOnTouchListener((view, event) -> {
            scaleGestureDetector.onTouchEvent(event);
            return true;
        });

        setContentView(root);
    }

    private void initializeCamera() {
        stateText.setText("CHECKING BOTH CAMERAS");
        lensText.setText("Verifying rear wide and main lenses…");
        try {
            android.hardware.camera2.CameraManager manager =
                    (android.hardware.camera2.CameraManager) getSystemService(CAMERA_SERVICE);
            profile = DualCameraProfile.find(manager);
            diagnostics.write("Dual rear logical camera found; logical=" + profile.logicalCameraId
                    + "; wide=" + profile.wideCameraId + " (f=" + profile.wideFocalLength + ")"
                    + "; main=" + profile.mainCameraId + " (f=" + profile.mainFocalLength + ")");
        } catch (Exception exception) {
            diagnostics.write("Dual-camera capability check failed: " + describe(exception));
            showFailure("This phone did not expose both rear lenses to the app. See LOG for details.");
            return;
        }

        ListenableFuture<ProcessCameraProvider> providerFuture = ProcessCameraProvider.getInstance(this);
        providerFuture.addListener(() -> {
            try {
                cameraProvider = providerFuture.get();
                bindCamera();
            } catch (Exception exception) {
                diagnostics.write("Camera provider initialization failed: " + describe(exception));
                showFailure("Could not start the camera. See LOG for details.");
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void bindCamera() {
        CameraSelector selector = new CameraSelector.Builder()
                .addCameraFilter(cameraInfos -> {
                    java.util.ArrayList<CameraInfo> matching = new java.util.ArrayList<>();
                    for (CameraInfo info : cameraInfos) {
                        if (profile.logicalCameraId.equals(Camera2CameraInfo.from(info).getCameraId())) {
                            matching.add(info);
                        }
                    }
                    return matching;
                }).build();

        Preview.Builder previewBuilder = new Preview.Builder();
        Camera2Interop.Extender<Preview> previewInterop = new Camera2Interop.Extender<>(previewBuilder);
        previewInterop.setSessionCaptureCallback(new CameraCaptureSession.CaptureCallback() {
            @Override public void onCaptureCompleted(CameraCaptureSession session,
                    android.hardware.camera2.CaptureRequest request,
                    android.hardware.camera2.TotalCaptureResult result) {
                String physicalId = result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
                if (physicalId != null) runOnUiThread(() -> onActiveLensChanged(physicalId));
            }
        });
        Preview preview = previewBuilder.build();
        preview.setSurfaceProvider(previewView.getSurfaceProvider());
        imageCapture = new ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build();
        Recorder recorder = new Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD,
                        FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))).build();
        videoCapture = VideoCapture.withOutput(recorder);

        try {
            cameraProvider.unbindAll();
            camera = cameraProvider.bindToLifecycle(this, selector, preview, imageCapture, videoCapture);
            Range<Float> zoomRange = camera.getCameraInfo().getZoomState().getValue() == null
                    ? null : new Range<>(camera.getCameraInfo().getZoomState().getValue().getMinZoomRatio(),
                    camera.getCameraInfo().getZoomState().getValue().getMaxZoomRatio());
            if (zoomRange == null || zoomRange.getLower() > 0.75f || zoomRange.getUpper() < 1.0f) {
                throw new IllegalStateException("Logical camera zoom range does not include the ultrawide and main lens transition.");
            }
            minZoom = zoomRange.getLower();
            maxZoom = Math.min(5f, zoomRange.getUpper());
            currentZoom = Math.max(1f, minZoom);
            rangeText.setText(String.format(Locale.US, "%.1f× — %.1f×", minZoom, maxZoom));
            zoomSlider.setProgress(zoomToProgress(currentZoom));
            updateZoomLabel();
            diagnostics.write("CameraX bound to logical camera " + profile.logicalCameraId
                    + "; zoom range=" + minZoom + ".." + maxZoom);
            stateText.setText("VERIFYING LENS HANDOFF");
            lensText.setText("Checking ultrawide → main transition…");
            currentZoom = minZoom;
            com.google.common.util.concurrent.ListenableFuture<Void> wideRequest =
                    camera.getCameraControl().setZoomRatio(minZoom);
            wideRequest.addListener(() -> {
                try {
                    wideRequest.get();
                    currentZoom = minZoom;
                    zoomSlider.setProgress(zoomToProgress(currentZoom));
                    updateZoomLabel();
                    // Give the repeating preview several frames to report the wide sensor,
                    // then move across the logical camera's handoff to the main sensor.
                    previewView.postDelayed(() -> {
                        if (camera == null || isFinishing()) return;
                        float mainProbe = Math.min(maxZoom, Math.max(1.5f, profile.mainFocalLength / profile.wideFocalLength));
                        currentZoom = mainProbe;
                        requestZoomRatio(mainProbe);
                    }, 700);
                } catch (Exception exception) {
                    diagnostics.write("Ultrawide zoom request failed: " + describe(exception));
                    showFailure("Could not activate the ultrawide camera. See LOG for details.");
                }
            }, ContextCompat.getMainExecutor(this));
            startVerificationTimeout();
        } catch (Exception exception) {
            diagnostics.write("Camera binding failed: " + describe(exception));
            showFailure("Both rear cameras could not be started together. See LOG for details.");
        }
    }

    private void onActiveLensChanged(String physicalId) {
        if (physicalId == null) return;
        if (physicalId.equals(lensText.getTag())) return;
        lensText.setTag(physicalId);
        observedPhysicalIds.add(physicalId);
        String label;
        if (physicalId.equals(profile.wideCameraId)) label = "ULTRAWIDE ACTIVE · 0.5×";
        else if (physicalId.equals(profile.mainCameraId)) label = "MAIN CAMERA ACTIVE";
        else label = "REAR LENS ACTIVE";
        lensText.setText(label);
        diagnostics.write("Active physical lens changed: " + physicalId + " at " + currentZoom + "x");

        if (!ready && observedPhysicalIds.contains(profile.wideCameraId)
                && observedPhysicalIds.contains(profile.mainCameraId)) {
            ready = true;
            stateText.setText("DUAL CAMERA READY");
            lensText.setText("Both rear lenses verified · pinch or slide to zoom");
            shutterButton.setEnabled(true);
            shutterButton.setAlpha(1f);
            diagnostics.write("Both wide and main physical cameras verified in the active zoom session.");
            currentZoom = Math.max(1f, minZoom);
            requestZoomRatio(currentZoom);
            zoomSlider.setProgress(zoomToProgress(currentZoom));
            updateZoomLabel();
            return;
        }
    }

    private void startVerificationTimeout() {
        if (verifyTimeoutStarted) return;
        verifyTimeoutStarted = true;
        previewView.postDelayed(() -> {
            if (!ready && !isFinishing()) {
                diagnostics.write("Lens handoff verification timed out; observed physical IDs=" + observedPhysicalIds);
                showFailure("The phone did not confirm a switch between both lenses. See LOG for details.");
            }
        }, 8000);
    }

    private void applyZoom(float requested) {
        if (camera == null || !ready || recording != null) return;
        currentZoom = clamp(requested, minZoom, maxZoom);
        requestZoomRatio(currentZoom);
        zoomSlider.setProgress(zoomToProgress(currentZoom));
        updateZoomLabel();
    }

    private void requestZoomRatio(float ratio) {
        if (camera == null) return;
        com.google.common.util.concurrent.ListenableFuture<Void> request =
                camera.getCameraControl().setZoomRatio(ratio);
        request.addListener(() -> {
            try {
                request.get();
            } catch (Exception exception) {
                diagnostics.write("Zoom request failed at " + ratio + "x: " + describe(exception));
                if (ready) showToast("Zoom change failed. Check LOG for details.");
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private float progressToZoom(int progress) {
        double fraction = Math.max(0, Math.min(SLIDER_STEPS, progress)) / (double) SLIDER_STEPS;
        return (float) (minZoom * Math.pow(maxZoom / minZoom, fraction));
    }

    private int zoomToProgress(float zoom) {
        if (maxZoom <= minZoom) return 0;
        double fraction = Math.log(Math.max(minZoom, zoom) / minZoom) / Math.log(maxZoom / minZoom);
        return (int) Math.round(fraction * SLIDER_STEPS);
    }

    private void updateZoomLabel() {
        zoomText.setText(String.format(Locale.US, "%.1f×", currentZoom));
    }

    private void setMode(boolean video) {
        if (recording != null) return;
        videoMode = video;
        photoModeButton.setBackground(rounded(video ? 0xFF252A2E : COLOR_ACCENT, dp(12)));
        photoModeButton.setTextColor(video ? Color.WHITE : COLOR_BACKGROUND);
        videoModeButton.setBackground(rounded(video ? COLOR_ACCENT : 0xFF252A2E, dp(12)));
        videoModeButton.setTextColor(video ? COLOR_BACKGROUND : Color.WHITE);
        shutterButton.setBackground(shutterBackground(video));
    }

    private void onShutterPressed() {
        if (!ready) return;
        if (videoMode) {
            if (recording != null) recording.stop();
            else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED) beginVideoRecording(true);
            else microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
        } else takePhoto();
    }

    private void takePhoto() {
        if (imageCapture == null) return;
        String name = "SmoothZoom_" + timestamp() + ".jpg";
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/SmoothZoom");
        ImageCapture.OutputFileOptions options = new ImageCapture.OutputFileOptions.Builder(
                getContentResolver(), MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build();
        shutterButton.setEnabled(false);
        imageCapture.takePicture(options, ContextCompat.getMainExecutor(this),
                new ImageCapture.OnImageSavedCallback() {
                    @Override public void onImageSaved(ImageCapture.OutputFileResults result) {
                        latestMedia = result.getSavedUri();
                        latestMediaMime = "image/jpeg";
                        diagnostics.write("Photo saved; lens=" + lensText.getTag() + "; zoom=" + currentZoom + "x");
                        onMediaSaved("Photo saved");
                    }
                    @Override public void onError(ImageCaptureException exception) {
                        diagnostics.write("Photo capture failed: " + describe(exception));
                        shutterButton.setEnabled(ready);
                        showToast("Photo failed. Check LOG for details.");
                    }
                });
    }

    private void beginVideoRecording(boolean withAudio) {
        if (videoCapture == null || recording != null) return;
        String name = "SmoothZoom_" + timestamp() + ".mp4";
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/SmoothZoom");
        MediaStoreOutputOptions options = new MediaStoreOutputOptions.Builder(
                getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(values).build();
        PendingRecording pending = videoCapture.getOutput().prepareRecording(this, options);
        if (withAudio) pending = pending.withAudioEnabled();
        final boolean hasAudio = withAudio;
        recording = pending.start(ContextCompat.getMainExecutor(this), event -> {
            if (event instanceof VideoRecordEvent.Start) {
                diagnostics.write("Video recording started; audio=" + hasAudio + "; zoom=" + currentZoom + "x");
                shutterButton.setBackground(shutterBackground(true));
                stateText.setText("RECORDING");
                zoomSlider.setEnabled(false);
            } else if (event instanceof VideoRecordEvent.Finalize) {
                VideoRecordEvent.Finalize finalized = (VideoRecordEvent.Finalize) event;
                recording = null;
                shutterButton.setBackground(shutterBackground(true));
                shutterButton.setEnabled(ready);
                zoomSlider.setEnabled(ready);
                stateText.setText("DUAL CAMERA READY");
                if (finalized.hasError()) {
                    diagnostics.write("Video finalization failed: " + finalized.getError()
                            + "; cause=" + describe(finalized.getCause()));
                    showToast("Video failed. Check LOG for details.");
                } else {
                    latestMedia = finalized.getOutputResults().getOutputUri();
                    latestMediaMime = "video/mp4";
                    diagnostics.write("Video saved; active lenses=" + observedPhysicalIds + "; audio=" + hasAudio);
                    onMediaSaved("Video saved");
                }
            }
        });
        shutterButton.setBackground(shutterBackground(true));
        shutterButton.setEnabled(true);
        if (!withAudio) showToast("Microphone unavailable; recording silent video.");
    }

    private void onMediaSaved(String message) {
        galleryButton.setEnabled(latestMedia != null);
        galleryButton.setAlpha(1f);
        shutterButton.setEnabled(ready);
        stateText.setText("DUAL CAMERA READY");
        showToast(message);
    }

    private void openLatestMedia() {
        if (latestMedia == null) return;
        Intent intent = new Intent(Intent.ACTION_VIEW).setDataAndType(latestMedia,
                        latestMediaMime == null ? "image/*" : latestMediaMime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(intent); }
        catch (Exception exception) { showToast("No media viewer is available."); }
    }

    private void shareDiagnosticLog() {
        if (diagnostics == null) return;
        Uri uri = androidx.core.content.FileProvider.getUriForFile(this,
                getPackageName() + ".files", diagnostics.getFile());
        Intent intent = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Smooth Zoom camera diagnostic log")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(intent, "Share camera log"));
    }

    private void showFailure(String message) {
        ready = false;
        if (cameraProvider != null) cameraProvider.unbindAll();
        stateText.setText("CAMERA NOT READY");
        lensText.setText(message);
        shutterButton.setEnabled(false);
        shutterButton.setAlpha(0.45f);
        logButton.setText("LOG ↗");
        showToast(message);
    }

    private Button modeButton(String text, boolean selected) {
        Button button = pillButton(text, selected);
        button.setAllCaps(false);
        button.setTextSize(12);
        button.setLetterSpacing(0.08f);
        return button;
    }

    private Button pillButton(String text, boolean selected) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextSize(11);
        button.setAllCaps(false);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setTextColor(selected ? COLOR_BACKGROUND : Color.WHITE);
        button.setBackground(rounded(selected ? COLOR_ACCENT : 0xFF252A2E, dp(14)));
        return button;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        return view;
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private android.graphics.drawable.Drawable shutterBackground(boolean video) {
        GradientDrawable outer = rounded(video ? 0xFFFF6B5D : Color.WHITE, dp(40));
        outer.setStroke(dp(5), Color.argb(160, 255, 255, 255));
        return outer;
    }

    private int dp(float value) { return (int) (value * getResources().getDisplayMetrics().density + 0.5f); }
    private static float clamp(float value, float min, float max) { return Math.max(min, Math.min(max, value)); }
    private static String timestamp() { return new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date()); }
    private static String describe(Throwable error) {
        if (error == null) return "unknown";
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage());
    }
    private void showToast(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }

    @Override protected void onDestroy() {
        if (recording != null) recording.stop();
        if (cameraProvider != null) cameraProvider.unbindAll();
        super.onDestroy();
    }
}
