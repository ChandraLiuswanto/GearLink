package local.gearlink;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Size;
import android.view.Surface;
import android.view.TextureView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

final class Scanner {
    interface Result { void code(String text); void failed(String message); }

    static final String HINT = "Point at the QR code on the Y-Connect module";
    static final String NOT_YCONNECT = "That QR code isn't a Y-Connect code.";
    static final String UNAVAILABLE = "Camera unavailable. Paste the QR text instead.";

    private final Activity activity;
    private final Components ui;
    private final Result result;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean decoding = new AtomicBoolean();
    private Dialog dialog;
    private TextView status;

    // Camera setup and image copying share this monitor with UI teardown. Decode does not.
    private volatile boolean closed;
    private HandlerThread thread;
    private Handler scan;
    private boolean opening;
    private Surface preview;
    private ImageReader reader;
    private CameraDevice device;
    private CameraCaptureSession session;

    Scanner(Activity activity, Components ui, Result result) {
        this.activity = activity;
        this.ui = ui;
        this.result = result;
    }

    Dialog show() {
        dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout content = ui.column();
        content.setBackgroundColor(Palette.BG);
        TextureView texture = new TextureView(activity);
        content.addView(texture, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        status = ui.text(content, HINT, 16, Palette.TEXT);
        ui.button(content, "Cancel", Components.Kind.NEUTRAL, this::cancel);
        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                start(surface);
            }

            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                close();
                return true;
            }

            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {}
            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });
        dialog.setContentView(content);
        dialog.setOnCancelListener(ignored -> close());
        dialog.setOnDismissListener(ignored -> close());
        dialog.show();
        return dialog;
    }

    private synchronized void start(SurfaceTexture surface) {
        if (closed || thread != null) return;
        thread = new HandlerThread("GearLink scan");
        thread.start();
        scan = new Handler(thread.getLooper());
        scan.post(() -> open(surface));
    }

    private synchronized void open(SurfaceTexture surface) {
        if (closed) return;
        try {
            CameraManager manager = activity.getSystemService(CameraManager.class);
            String[] ids = manager == null ? new String[0] : manager.getCameraIdList();
            if (ids.length == 0) {
                fail();
                return;
            }
            String id = ids[0];
            for (String candidate : ids) {
                Integer facing = manager.getCameraCharacteristics(candidate).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    id = candidate;
                    break;
                }
            }
            StreamConfigurationMap map = manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size size = map == null ? null : chooseSize(map.getOutputSizes(ImageFormat.YUV_420_888));
            if (size == null) {
                fail();
                return;
            }
            surface.setDefaultBufferSize(size.getWidth(), size.getHeight());
            preview = new Surface(surface);
            reader = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::frame, scan);
            manager.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) { configure(camera); }
                @Override public void onDisconnected(CameraDevice camera) { cameraFailed(camera); }
                @Override public void onError(CameraDevice camera, int error) { cameraFailed(camera); }
            }, scan);
            opening = true;
        } catch (CameraAccessException | SecurityException | IllegalArgumentException | IllegalStateException e) {
            fail();
        }
    }

    private static Size chooseSize(Size[] sizes) {
        if (sizes == null) return null;
        Size smallest = null;
        Size largestFit = null;
        for (Size size : sizes) {
            if (smallest == null || area(size) < area(smallest)) smallest = size;
            if (size.getWidth() <= 1280 && size.getHeight() <= 720
                    && (largestFit == null || area(size) > area(largestFit))) largestFit = size;
        }
        return largestFit != null ? largestFit : smallest;
    }

    private static long area(Size size) {
        return (long) size.getWidth() * size.getHeight();
    }

    private synchronized void configure(CameraDevice camera) {
        opening = false;
        if (closed) {
            release(camera::close);
            thread.quitSafely();
            return;
        }
        device = camera;
        try {
            device.createCaptureSession(Arrays.asList(preview, reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession configured) { repeat(configured); }

                @Override public void onConfigureFailed(CameraCaptureSession failed) {
                    release(failed::close);
                    fail();
                }
            }, scan);
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException e) {
            fail();
        }
    }

    private synchronized void repeat(CameraCaptureSession configured) {
        if (closed) {
            release(configured::close);
            return;
        }
        session = configured;
        try {
            CaptureRequest.Builder request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            request.addTarget(preview);
            request.addTarget(reader.getSurface());
            request.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            session.setRepeatingRequest(request.build(), null, scan);
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException e) {
            fail();
        }
    }

    private synchronized void cameraFailed(CameraDevice camera) {
        // The first callback can be an error, so the device may not have been adopted by configure().
        opening = false;
        if (camera != device) release(camera::close);
        if (closed) thread.quitSafely();
        else fail();
    }

    private void frame(ImageReader source) {
        boolean acquired = false;
        try {
            byte[] y;
            int width, height, rowStride;
            synchronized (this) {
                if (closed) return;
                try (Image image = source.acquireLatestImage()) {
                    if (image == null || !decoding.compareAndSet(false, true)) return;
                    acquired = true;
                    width = image.getWidth();
                    height = image.getHeight();
                    Image.Plane plane = image.getPlanes()[0];
                    rowStride = plane.getRowStride();
                    ByteBuffer pixels = plane.getBuffer();
                    y = new byte[pixels.remaining()];
                    pixels.get(y);
                }
            }
            String text = QrDecode.decode(y, width, height, rowStride);
            if (text == null) return;
            if (BikeLogin.code(text) != null) {
                main.post(() -> {
                    if (closed) return;
                    try {
                        result.code(text);
                    } finally {
                        cancel();
                    }
                });
            } else {
                main.post(() -> {
                    if (!closed) status.setText(NOT_YCONNECT);
                });
            }
        } catch (IllegalStateException e) {
            fail();
        } finally {
            if (acquired) decoding.set(false);
        }
    }

    private void fail() {
        main.post(() -> {
            if (closed) return;
            try {
                result.failed(UNAVAILABLE);
            } finally {
                cancel();
            }
        });
    }

    private synchronized void close() {
        if (closed) return;
        closed = true;
        if (session != null) release(session::close);
        if (device != null) release(device::close);
        if (reader != null) release(reader::close);
        if (preview != null) release(preview::release);
        // If openCamera hasn't delivered the device yet, its callback closes it and stops the thread.
        if (thread != null && !opening) thread.quitSafely();
    }

    private static void release(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException ignored) {
            // Continue closing the other resources if the camera has already gone away.
        }
    }

    void cancel() {
        close();
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
    }
}
