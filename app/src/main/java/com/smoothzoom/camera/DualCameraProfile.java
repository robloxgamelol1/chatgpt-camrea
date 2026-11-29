package com.smoothzoom.camera;

import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureResult;
import android.os.Build;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Camera2 capability check used to refuse single-lens fallbacks. */
final class DualCameraProfile {
    final String logicalCameraId;
    final String wideCameraId;
    final String mainCameraId;
    final float wideFocalLength;
    final float mainFocalLength;

    private DualCameraProfile(String logicalCameraId, String wideCameraId,
                              String mainCameraId, float wideFocalLength,
                              float mainFocalLength) {
        this.logicalCameraId = logicalCameraId;
        this.wideCameraId = wideCameraId;
        this.mainCameraId = mainCameraId;
        this.wideFocalLength = wideFocalLength;
        this.mainFocalLength = mainFocalLength;
    }

    static DualCameraProfile find(CameraManager manager) throws CameraAccessException {
        if (Build.VERSION.SDK_INT < 29) {
            throw new IllegalStateException("Android 10 or newer is required to verify active lenses.");
        }

        List<DualCameraProfile> candidates = new ArrayList<>();
        for (String cameraId : manager.getCameraIdList()) {
            CameraCharacteristics logical = manager.getCameraCharacteristics(cameraId);
            Integer facing = logical.get(CameraCharacteristics.LENS_FACING);
            int[] capabilities = logical.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK
                    || capabilities == null || !contains(capabilities,
                    CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)) {
                continue;
            }

            List<PhysicalLens> lenses = new ArrayList<>();
            Set<String> physicalIds = logical.getPhysicalCameraIds();
            for (String physicalId : physicalIds) {
                CameraCharacteristics physical = manager.getCameraCharacteristics(physicalId);
                Integer physicalFacing = physical.get(CameraCharacteristics.LENS_FACING);
                float[] focalLengths = physical.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                if (physicalFacing != null && physicalFacing == CameraCharacteristics.LENS_FACING_BACK
                        && focalLengths != null && focalLengths.length > 0) {
                    lenses.add(new PhysicalLens(physicalId, min(focalLengths)));
                }
            }
            lenses.sort(Comparator.comparingDouble(lens -> lens.focalLength));
            if (lenses.size() < 2) continue;

            PhysicalLens wide = lenses.get(0);
            PhysicalLens main = lenses.get(lenses.size() - 1);
            if (main.focalLength / wide.focalLength < 1.6f) continue;

            List<CaptureResult.Key<?>> resultKeys = logical.get(CameraCharacteristics.REQUEST_AVAILABLE_RESULT_KEYS);
            if (resultKeys == null || !resultKeys.contains(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID)) {
                continue;
            }
            candidates.add(new DualCameraProfile(cameraId, wide.id, main.id,
                    wide.focalLength, main.focalLength));
        }

        if (candidates.isEmpty()) {
            throw new IllegalStateException("No rear logical camera exposes both a wide and main lens with active-lens reporting.");
        }
        return candidates.get(0);
    }

    private static boolean contains(int[] values, int wanted) {
        for (int value : values) if (value == wanted) return true;
        return false;
    }

    private static float min(float[] values) {
        float result = values[0];
        for (float value : values) result = Math.min(result, value);
        return result;
    }

    private static final class PhysicalLens {
        final String id;
        final float focalLength;
        PhysicalLens(String id, float focalLength) {
            this.id = id;
            this.focalLength = focalLength;
        }
    }
}
