package com.idzam.layarai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Gerakan tangan lewat kamera depan: tangan digerakkan ke atas, layar di-scroll maju; ke bawah, mundur.
 * Gambar kamera hanya diproses di memori HP (tidak disimpan dan tidak dikirim ke mana pun).
 * Pelacakan tangan memakai MediaPipe Hand Landmarker.
 */
object GestureControl {
    @Volatile var lastError: String = ""
    @Volatile private var running = false

    private var thread: HandlerThread? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var landmarker: HandLandmarker? = null
    private var lastProc = 0L
    private var cooldownUntil = 0L
    private val hist = ArrayList<Pair<Long, Float>>()

    fun isAvailable(): Boolean = true
    fun isRunning(): Boolean = running

    /** Mulai membaca kamera depan. [onSwipe] dipanggil dari thread latar: true = tangan naik. */
    @Synchronized
    fun start(ctx: Context, onSwipe: (Boolean) -> Unit): Boolean {
        if (running) return true
        try {
            val app = ctx.applicationContext
            val mgr = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var id: String? = null
            for (cid in mgr.cameraIdList) {
                if (mgr.getCameraCharacteristics(cid).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT) {
                    id = cid
                    break
                }
            }
            if (id == null) {
                lastError = "tidak ada kamera depan"
                return false
            }
            val chars = mgr.getCameraCharacteristics(id)
            val rotation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270
            val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            var size = Size(640, 480)
            val sizes = map?.getOutputSizes(ImageFormat.YUV_420_888)
            if (sizes != null) {
                var best: Size? = null
                for (sz in sizes) {
                    if (sz.width <= 640 && (best == null || sz.width * sz.height > best.width * best.height)) best = sz
                }
                if (best != null) size = best
            }
            landmarker = HandLandmarker.createFromOptions(
                app,
                HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
                    .setNumHands(1)
                    .setRunningMode(RunningMode.IMAGE)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .build()
            )
            val ht = HandlerThread("vulpi-gesture")
            ht.start()
            thread = ht
            val h = Handler(ht.looper)
            val rd = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
            reader = rd
            hist.clear()
            cooldownUntil = 0L
            running = true
            rd.setOnImageAvailableListener({ r -> processFrame(r, rotation, onSwipe) }, h)
            mgr.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(cam: CameraDevice) {
                    camera = cam
                    try {
                        cam.createCaptureSession(listOf(rd.surface), object : CameraCaptureSession.StateCallback() {
                            override fun onConfigured(s: CameraCaptureSession) {
                                session = s
                                try {
                                    val req = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
                                    req.addTarget(rd.surface)
                                    s.setRepeatingRequest(req.build(), null, h)
                                } catch (t: Throwable) {
                                    lastError = (t.message ?: t.javaClass.simpleName).take(120)
                                    stop()
                                }
                            }

                            override fun onConfigureFailed(s: CameraCaptureSession) {
                                lastError = "sesi kamera gagal dibuat"
                                stop()
                            }
                        }, h)
                    } catch (t: Throwable) {
                        lastError = (t.message ?: t.javaClass.simpleName).take(120)
                        stop()
                    }
                }

                override fun onDisconnected(cam: CameraDevice) {
                    lastError = "kamera dipakai aplikasi lain"
                    stop()
                }

                override fun onError(cam: CameraDevice, error: Int) {
                    lastError = "kamera error $error"
                    stop()
                }
            }, h)
            return true
        } catch (t: Throwable) {
            lastError = (t.message ?: t.javaClass.simpleName).take(120)
            stop()
            return false
        }
    }

    @Synchronized
    fun stop() {
        running = false
        try {
            session?.close()
        } catch (_: Throwable) {
        }
        session = null
        try {
            camera?.close()
        } catch (_: Throwable) {
        }
        camera = null
        try {
            reader?.close()
        } catch (_: Throwable) {
        }
        reader = null
        try {
            landmarker?.close()
        } catch (_: Throwable) {
        }
        landmarker = null
        try {
            thread?.quitSafely()
        } catch (_: Throwable) {
        }
        thread = null
        hist.clear()
    }

    private fun processFrame(r: ImageReader, rotation: Int, onSwipe: (Boolean) -> Unit) {
        val img = try {
            r.acquireLatestImage()
        } catch (_: Throwable) {
            null
        } ?: return
        try {
            val now = SystemClock.uptimeMillis()
            if (!running || now - lastProc < 110L) return
            lastProc = now
            val lm = landmarker ?: return
            val bmp = yuvToBitmap(img, rotation)
            val result = try {
                lm.detect(BitmapImageBuilder(bmp).build())
            } finally {
                bmp.recycle()
            }
            val hand = result.landmarks().firstOrNull()
            if (hand == null || hand.size < 10) {
                hist.clear()
                return
            }
            track(now, hand[9].y(), onSwipe)
        } catch (_: Throwable) {
        } finally {
            img.close()
        }
    }

    /** Deteksi gerakan naik atau turun yang cukup jauh dan cukup lurus dalam sekitar 0,7 detik. */
    private fun track(now: Long, y: Float, onSwipe: (Boolean) -> Unit) {
        hist.add(Pair(now, y))
        while (hist.isNotEmpty() && now - hist[0].first > 700L) hist.removeAt(0)
        if (now < cooldownUntil || hist.size < 4) return
        val first = hist[0]
        if (now - first.first < 150L) return
        val dy = y - first.second
        var reversals = 0
        var prev = first.second
        for (i in 1 until hist.size) {
            val d = hist[i].second - prev
            if (d * dy < 0f && abs(d) > 0.015f) reversals++
            prev = hist[i].second
        }
        if (abs(dy) >= 0.30f && reversals <= 1) {
            cooldownUntil = now + 1400L
            hist.clear()
            onSwipe(dy < 0f)
        }
    }

    private fun yuvToBitmap(img: Image, rotation: Int): Bitmap {
        val w = img.width
        val h = img.height
        val yp = img.planes[0]
        val up = img.planes[1]
        val vp = img.planes[2]
        val nv21 = ByteArray(w * h * 3 / 2)
        var pos = 0
        val yb = yp.buffer
        for (row in 0 until h) {
            yb.position(row * yp.rowStride)
            yb.get(nv21, pos, w)
            pos += w
        }
        val ub = up.buffer
        val vb = vp.buffer
        val ps = up.pixelStride
        val rs = up.rowStride
        for (row in 0 until h / 2) {
            for (col in 0 until w / 2) {
                val off = row * rs + col * ps
                nv21[pos++] = vb.get(off)
                nv21[pos++] = ub.get(off)
            }
        }
        val yuv = YuvImage(nv21, ImageFormat.NV21, w, h, null)
        val out = ByteArrayOutputStream()
        yuv.compressToJpeg(Rect(0, 0, w, h), 80, out)
        val bytes = out.toByteArray()
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        val m = Matrix()
        m.postRotate(rotation.toFloat())
        val rot = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (rot !== raw) raw.recycle()
        return rot
    }
}
