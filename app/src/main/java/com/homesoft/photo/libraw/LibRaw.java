/*
 * Adapted from AndroidLibRaw (https://github.com/dburckh/AndroidLibRaw)
 * Wrapping LibRaw (https://github.com/LibRaw/LibRaw).
 * Licensed under the GNU Lesser General Public License v2.1 (LGPL-2.1).
 *
 * Modification for SonyPhotoTransfer:
 * - Replaced static `System.loadLibrary("androidraw")` block with `loadFromDirectory()`
 *   for optional on-demand loading of verified read-only native extension libraries.
 */
package com.homesoft.photo.libraw;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.system.ErrnoException;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Adapted JNI bridge for `com.github.dburckh:AndroidLibRaw:2.0.7`.
 * Native libraries are loaded on demand via {@link #loadFromDirectory(File, List)}
 * from verified read-only codec files rather than statically from APK jniLibs.
 */
@SuppressWarnings("unused")
public class LibRaw implements AutoCloseable {
    private static volatile boolean sLibrariesLoaded = false;

    public static boolean isNativeLoaded() {
        return sLibrariesLoaded;
    }

    public static synchronized void loadFromDirectory(
            @NonNull File dir,
            @NonNull List<String> orderedLibs
    ) {
        if (sLibrariesLoaded) return;
        for (String name : orderedLibs) {
            System.load(new File(dir, name).getAbsolutePath());
        }
        sLibrariesLoaded = true;
    }

    public static final int ROTATE_0 = 0;
    public static final int ROTATE_180 = 3;
    public static final int ROTATE_270 = 5;
    public static final int ROTATE_90 = 6;
    public static final int ROTATE_DEFAULT = -1;
    public static final int USE_CAMERA_MATRIX_NEVER = 0;
    public static final int USE_CAMERA_MATRIX_DEFAULT = 1;
    public static final int USE_CAMERA_MATRIX_ALWAYS = 3;

    public static final int COLORSPACE_RAW = 0;
    public static final int COLORSPACE_SRGB = 1;
    public static final int COLORSPACE_ADOBE = 2;
    public static final int COLORSPACE_WIDE_GAMUT = 3;
    public static final int COLORSPACE_PRO_PHOTO = 4;
    public static final int COLORSPACE_XYZ = 5;
    public static final int COLORSPACE_ACES = 6;
    public static final int COLORSPACE_DCI_P3 = 7;
    public static final int COLORSPACE_REC_2020 = 8;

    long mNativeContext;

    public static int toDegrees(final int orientation) {
        switch (orientation) {
            case ROTATE_0:
                break;
            case ROTATE_270:
                return 270;
            case ROTATE_90:
                return 90;
            case ROTATE_180:
                return 180;
        }
        return 0;
    }

    public LibRaw() {
        this(0);
    }

    public LibRaw(int flags) {
        if (!sLibrariesLoaded) {
            throw new IllegalStateException("LibRaw native pack not loaded");
        }
        mNativeContext = init(flags);
    }

    @Override
    public void close() {
        if (mNativeContext != 0) {
            recycle();
            mNativeContext = 0;
        }
    }

    public boolean isClosed() {
        return mNativeContext == 0;
    }

    public Bitmap decodeBitmap(String file, BitmapFactory.Options options) throws ErrnoException {
        int result = open(file);
        if (result != 0) {
            throw new ErrnoException("open", result);
        }
        return decodeBitmap(options);
    }

    public static Bitmap decodeBitmap(long buffer, int size, BitmapFactory.Options options) throws ErrnoException {
        try (final LibRaw libRaw = new LibRaw()) {
            int result = libRaw.openBufferPtr(buffer, size);
            if (result != 0) {
                throw new ErrnoException("openBufferPtr", result);
            }
            return libRaw.decodeBitmap(options);
        }
    }

    public Bitmap decodeBitmap(int fd, BitmapFactory.Options options) throws ErrnoException {
        int result = openFd(fd);
        if (result != 0) {
            throw new ErrnoException("openFd", result);
        }
        return decodeBitmap(options);
    }

    public Bitmap decodeBitmap(BitmapFactory.Options options) throws ErrnoException {
        setQuality(3);
        setHalfSize(options != null && options.inSampleSize >= 2);
        final int rc = dcrawProcess();
        if (rc != 0) {
            throw new ErrnoException("dcrawProcess", rc);
        }
        final Bitmap.Config config = options == null ? Bitmap.Config.ARGB_8888 : options.inPreferredConfig;
        return getBitmap(config);
    }

    public Map<Integer, int[]> getAvailableWhiteBalanceCoefficients() {
        final HashMap<Integer, int[]> map = new HashMap<>();
        final int[][] noTempCoefficients = getWhiteBalanceCoefficients();
        for (int i = 0; i < noTempCoefficients.length; i++) {
            final int[] row = noTempCoefficients[i];
            if (!(row[0] == 0 && row[1] == 0 && row[2] == 0 && row[3] == 0)) {
                map.put(i, row);
            }
        }
        return map;
    }

    public Map<Float, float[]> getAvailableWhiteBalanceCoefficientsWithTemps() {
        final float[][] tempCoefficients = getWhiteBalanceCoefficientsWithTemps();
        final HashMap<Float, float[]> wbList = new HashMap<>();
        for (final float[] row : tempCoefficients) {
            if (row[0] != 0) {
                wbList.put(row[0], Arrays.copyOfRange(row, 1, row.length));
            }
        }
        return wbList;
    }

    public native long init(int flags);
    public native void recycle();
    public native int open(String file);
    public native int openBufferPtr(long ptr, int size);
    public native int openBuffer(byte[] buffer, int size);
    public native int openFd(int fd);

    public native int dcrawProcess();
    public native int dcrawProcessForced(@NonNull ByteBuffer colorCurve);

    public native void clearCancelFlag();
    public native void setCancelFlag();

    public native int getColors();
    public native int getWidth();
    public native int getHeight();
    public native int getLeftMargin();
    public native int getRightMargin();
    public native int getOrientation();

    public native float[] getCameraMul();

    @NonNull
    public native float[][] getWhiteBalanceCoefficientsWithTemps();
    @NonNull
    public native int[][] getWhiteBalanceCoefficients();

    public native Bitmap getMutableBitmap(Bitmap.Config bitmapConfig) throws IllegalArgumentException;

    public native void setCropBox(int left, int top, int width, int height);
    public native void setAutoScale(boolean autoScale);
    public native void setAutoBrightness(boolean autoBrightness);
    public native void setAutoWhiteBalance(boolean autoWhiteBalance);
    public native void setBrightness(float brightness);
    public native void setCameraWhiteBalance(boolean cameraWhiteBalance);
    public native void setCaptureScaleMul(boolean capture);
    public native void setGamma(double g1, double g2);
    public native void setHalfSize(boolean halfSize);
    public native void setHighlightMode(int highlightMode);
    public native void setOrientation(int orientation);
    public native int getOutputColorSpace();
    public native void setOutputColorSpace(int colorSpace);
    public native void setOutputBps(int outputBps);
    public native void setFbddNoiseReduction(int mode);
    public native void setQuality(int quality);
    public native void setUserBlack(int userBlack);
    public native void setUseCameraMatrix(int useCameraMatrix);
    public native void setUserMul(float r, float g1, float b, float g2);
    public native void setAutomaticMaximumCalculation(float automaticMaximumCalculation);
    public native void setExposureCorrectionBeforeDemosaic(boolean enabled, float shift, float preservation);

    public static native String getCameraList();

    public native ByteBuffer getColorCurve();

    @RequiresApi(26)
    private native boolean drawHardwareBuffer(HardwareBuffer hardwareBuffer);

    @RequiresApi(26)
    @Nullable
    public HardwareBuffer getHardwareBuffer(int format) {
        if (format != HardwareBuffer.RGB_888 && format != HardwareBuffer.RGBA_FP16) {
            throw new IllegalArgumentException("Unsupported format: " + format);
        }
        final HardwareBuffer hardwareBuffer = HardwareBuffer.create(
                getWidth(),
                getHeight(),
                format,
                1,
                HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | HardwareBuffer.USAGE_CPU_WRITE_RARELY
        );
        if (drawHardwareBuffer(hardwareBuffer)) {
            return hardwareBuffer;
        } else {
            hardwareBuffer.close();
            return null;
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    @Nullable
    public static ColorSpace getColorSpace(int colorSpaceId) {
        return switch (colorSpaceId) {
            case COLORSPACE_SRGB -> ColorSpace.get(ColorSpace.Named.SRGB);
            case COLORSPACE_ADOBE -> ColorSpace.get(ColorSpace.Named.ADOBE_RGB);
            case COLORSPACE_PRO_PHOTO -> ColorSpace.get(ColorSpace.Named.PRO_PHOTO_RGB);
            case COLORSPACE_DCI_P3 -> ColorSpace.get(ColorSpace.Named.DISPLAY_P3);
            case COLORSPACE_REC_2020 -> ColorSpace.get(ColorSpace.Named.BT2020);
            default -> null;
        };
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    @Nullable
    public Bitmap getHardwareBitmap(int format) {
        final HardwareBuffer hardwareBuffer = getHardwareBuffer(format);
        if (hardwareBuffer == null) {
            return null;
        }
        final ColorSpace colorSpace = getColorSpace(getOutputColorSpace());
        final Bitmap bitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace);
        hardwareBuffer.close();
        return bitmap;
    }

    public Bitmap getBitmap(Bitmap.Config bitmapConfig) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            switch (bitmapConfig) {
                case ARGB_8888 -> {
                    return getHardwareBitmap(HardwareBuffer.RGB_888);
                }
                case RGBA_F16 -> {
                    return getHardwareBitmap(HardwareBuffer.RGBA_FP16);
                }
                default -> throw new IllegalArgumentException("Bitmap.Config must be ARGB_8888 or RGBA_F16");
            }
        } else {
            return getMutableBitmap(bitmapConfig);
        }
    }

    @Override
    protected void finalize() throws Throwable {
        super.finalize();
        if (mNativeContext != 0) {
            Log.w("LibRaw", "Failed to call close()");
            close();
        }
    }
}
