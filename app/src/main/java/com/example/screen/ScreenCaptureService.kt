package com.example.screen

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ScreenCaptureState(
    val isConsentGranted: Boolean = false,
    val isSharingActive: Boolean = false,
    val lastCapturedBitmap: Bitmap? = null,
    val lastCaptureTimestamp: Long = 0L,
    val statusMessage: String = "Screen capture inactive"
)

class ScreenCaptureController(private val context: Context) {
    private val _state = MutableStateFlow(ScreenCaptureState())
    val state: StateFlow<ScreenCaptureState> = _state.asStateFlow()

    fun createConsentIntent(): Intent {
        val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return mgr.createScreenCaptureIntent()
    }

    fun onConsentResult(resultCode: Int, data: Intent?) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            _state.value = _state.value.copy(
                isConsentGranted = false,
                isSharingActive = false,
                statusMessage = "Screen capture permission denied"
            )
            return
        }
        val serviceIntent = Intent(context, MayraScreenCaptureService::class.java).apply {
            action = MayraScreenCaptureService.ACTION_START
            putExtra(MayraScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(MayraScreenCaptureService.EXTRA_RESULT_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }

    fun requestSingleFrameCapture() {
        val intent = Intent(context, MayraScreenCaptureService::class.java).apply {
            action = MayraScreenCaptureService.ACTION_CAPTURE_FRAME
        }
        runCatching { context.startService(intent) }
    }

    fun stopSharing() {
        val intent = Intent(context, MayraScreenCaptureService::class.java).apply {
            action = MayraScreenCaptureService.ACTION_STOP
        }
        runCatching { context.startService(intent) }
        _state.value = _state.value.copy(
            isSharingActive = false,
            isConsentGranted = false,
            statusMessage = "Screen sharing stopped"
        )
    }

    internal fun updateActiveState(active: Boolean, message: String) {
        _state.value = _state.value.copy(
            isConsentGranted = active,
            isSharingActive = active,
            statusMessage = message
        )
    }

    internal fun updateCapturedBitmap(bitmap: Bitmap) {
        _state.value = _state.value.copy(
            lastCapturedBitmap = bitmap,
            lastCaptureTimestamp = System.currentTimeMillis(),
            statusMessage = "Captured screen frame (${bitmap.width}x${bitmap.height})"
        )
    }
}

class MayraScreenCaptureService : Service() {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentWidth = 720
    private var currentHeight = 1280
    private var currentDensity = 320

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            cleanupProjection()
            ScreenCaptureBridge.controller?.updateActiveState(false, "Screen sharing stopped by system")
            stopSelf()
        }

        override fun onCapturedContentResize(width: Int, height: Int) {
            if (width > 0 && height > 0) {
                currentWidth = width
                currentHeight = height
                recreateVirtualDisplay()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                cleanupProjection()
                ScreenCaptureBridge.controller?.updateActiveState(false, "Screen sharing stopped")
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CAPTURE_FRAME -> {
                captureLatestFrame()
                return START_STICKY
            }
            ACTION_START -> {
                startForegroundWithNotification()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && data != null) {
                    startProjection(resultCode, data)
                } else {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification() {
        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startProjection(resultCode: Int, data: Intent) {
        cleanupProjection()
        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mgr.getMediaProjection(resultCode, data) ?: run {
            stopSelf()
            return
        }
        mediaProjection = projection
        projection.registerCallback(projectionCallback, mainHandler)

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            currentWidth = (bounds.width() / 2).coerceAtLeast(360)
            currentHeight = (bounds.height() / 2).coerceAtLeast(640)
            currentDensity = resources.displayMetrics.densityDpi
        } else {
            currentWidth = (resources.displayMetrics.widthPixels / 2).coerceAtLeast(360)
            currentHeight = (resources.displayMetrics.heightPixels / 2).coerceAtLeast(640)
            currentDensity = resources.displayMetrics.densityDpi
        }

        recreateVirtualDisplay()
        ScreenCaptureBridge.controller?.updateActiveState(true, "Screen sharing active")
        mainHandler.postDelayed({ captureLatestFrame() }, 350L)
    }

    private fun recreateVirtualDisplay() {
        virtualDisplay?.release()
        imageReader?.close()

        val reader = ImageReader.newInstance(currentWidth, currentHeight, PixelFormat.RGBA_8888, 2)
        imageReader = reader
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "MayraScreenCapture",
            currentWidth,
            currentHeight,
            currentDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            mainHandler
        )
    }

    private fun captureLatestFrame() {
        val reader = imageReader ?: return
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            val plane = image.planes.firstOrNull() ?: return
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * currentWidth
            val paddedWidth = currentWidth + rowPadding / pixelStride
            val rawBitmap = Bitmap.createBitmap(paddedWidth, currentHeight, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)
            val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, currentWidth, currentHeight)
            if (cropped != rawBitmap) rawBitmap.recycle()
            ScreenCaptureBridge.controller?.updateCapturedBitmap(cropped)
        } finally {
            image.close()
        }
    }

    private fun cleanupProjection() {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.screen_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MayraScreenCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MAYRA Screen Understanding")
            .setContentText("Screen sharing is active with OTP/password redaction")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.stop_sharing), stopIntent)
            .build()
    }

    override fun onDestroy() {
        cleanupProjection()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "mayra_screen_capture_channel"
        const val NOTIFICATION_ID = 2002
        const val ACTION_START = "com.example.screen.START"
        const val ACTION_STOP = "com.example.screen.STOP"
        const val ACTION_CAPTURE_FRAME = "com.example.screen.CAPTURE_FRAME"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }
}

object ScreenCaptureBridge {
    @Volatile
    var controller: ScreenCaptureController? = null
}
