package com.bb.morsetx;

import android.content.Context;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Drives the phone's torch using Camera2 CameraManager.setTorchMode().
 *
 * Key design decisions for precise timing:
 *  - Runs on a dedicated HandlerThread (not the UI thread) so sleep() is uninterrupted.
 *  - Uses SystemClock.elapsedRealtime() + spin-wait for sub-ms accuracy at the end
 *    of each pulse — Thread.sleep() alone has ~2–5ms jitter on most Android devices.
 *  - Each ON/OFF transition is a direct setTorchMode() call — no queuing.
 */
public class TorchController {

    private static final String TAG = "TorchController";

    // Accuracy trick: sleep until N ms before deadline, then busy-wait the remainder.
    // Keeps jitter to ~0.5ms without burning CPU the whole time.
    private static final int BUSY_WAIT_THRESHOLD_MS = 3;

    private final CameraManager cameraManager;
    private String cameraId;
    private boolean torchSupported = false;

    private HandlerThread workerThread;
    private Handler workerHandler;

    private final AtomicBoolean stopFlag = new AtomicBoolean(false);
    private volatile boolean currentTorchState = false;

    // Callbacks (called on worker thread — post to UI thread yourself)
    public interface TorchCallback {
        void onTorchStateChanged(boolean on);
        void onCharStart(char c, String morse);
        void onProgress(int percent);
        void onComplete();
        void onError(String message);
    }

    private TorchCallback callback;

    public TorchController(Context context) {
        cameraManager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        initCamera();
        startWorkerThread();
    }

    private void initCamera() {
        try {
            for (String id : cameraManager.getCameraIdList()) {
                CameraCharacteristics chars = cameraManager.getCameraCharacteristics(id);
                Boolean hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                Integer facing = chars.get(CameraCharacteristics.LENS_FACING);
                if (hasFlash != null && hasFlash
                        && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    torchSupported = true;
                    Log.d(TAG, "Found rear camera with flash: " + id);
                    break;
                }
            }
            if (!torchSupported) {
                Log.e(TAG, "No rear camera with flash found");
            }
        } catch (CameraAccessException e) {
            Log.e(TAG, "Camera access error: " + e.getMessage());
        }
    }

    private void startWorkerThread() {
        workerThread = new HandlerThread("TorchWorker");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
    }

    public void setCallback(TorchCallback cb) {
        this.callback = cb;
    }

    public boolean isTorchSupported() {
        return torchSupported;
    }

    /** Start transmitting a list of pulses (encoded message). Non-blocking — runs on worker thread. */
    public void transmit(final List<TorchPulse> pulses) {
        stopFlag.set(false);
        workerHandler.post(() -> runTransmission(pulses));
    }

    /** Signal the worker to stop after the current pulse finishes. */
    public void stop() {
        stopFlag.set(true);
        // Force torch off immediately even mid-pulse
        setTorchRaw(false);
    }

    private void runTransmission(List<TorchPulse> pulses) {
        int total = pulses.size();
        int done = 0;

        for (TorchPulse pulse : pulses) {
            if (stopFlag.get()) break;

            switch (pulse.type) {
                case CHAR_START:
                    if (callback != null) {
                        callback.onCharStart(pulse.sourceChar, pulse.sourceMorse);
                    }
                    break;

                case ON:
                    setTorchRaw(true);
                    precisionSleep(pulse.durationMs);
                    setTorchRaw(false);
                    break;

                case OFF:
                    // Torch is already off — just wait
                    precisionSleep(pulse.durationMs);
                    break;
            }

            done++;
            if (callback != null) {
                int pct = (int) ((done / (float) total) * 100);
                callback.onProgress(pct);
            }
        }

        // Ensure torch is definitely off
        setTorchRaw(false);

        if (callback != null) {
            if (!stopFlag.get()) {
                callback.onComplete();
            }
        }
    }

    /**
     * Precise sleep: coarse Thread.sleep() + busy-wait for the last few ms.
     * Reduces jitter from ~5ms down to ~0.5ms on most devices.
     */
    private void precisionSleep(int ms) {
        if (ms <= 0) return;
        long deadline = SystemClock.elapsedRealtime() + ms;
        long sleepUntil = deadline - BUSY_WAIT_THRESHOLD_MS;
        long now = SystemClock.elapsedRealtime();
        if (sleepUntil > now) {
            try {
                Thread.sleep(sleepUntil - now);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        // Busy-wait the last few ms
        while (SystemClock.elapsedRealtime() < deadline) {
            if (stopFlag.get()) break;
            // tight spin
        }
    }

    private void setTorchRaw(boolean on) {
        if (!torchSupported || cameraId == null) return;
        if (currentTorchState == on) return; // avoid redundant calls (HAL debounce)
        try {
            cameraManager.setTorchMode(cameraId, on);
            currentTorchState = on;
            if (callback != null) {
                callback.onTorchStateChanged(on);
            }
        } catch (CameraAccessException e) {
            Log.e(TAG, "setTorchMode failed: " + e.getMessage());
            if (callback != null) {
                callback.onError("Torch error: " + e.getMessage());
            }
        }
    }

    public void release() {
        stop();
        if (workerThread != null) {
            workerThread.quitSafely();
            workerThread = null;
        }
    }
}
