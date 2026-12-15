package eu.privatregnskap.app.capture

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import dagger.hilt.android.AndroidEntryPoint
import eu.privatregnskap.app.MainActivity
import eu.privatregnskap.app.data.repository.Screenshot
import eu.privatregnskap.app.ui.aiimport.MAX_SCREENSHOTS
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlin.math.abs

/**
 * Reads the screen while another app - the bank - is in front.
 *
 * A small floating button sits over the other app. Each tap takes one frame
 * of the screen, with the button itself hidden for that moment, and keeps it
 * in memory. "Ferdig" ends the session and brings Privatregnskap back to the
 * import screen with the frames ready to read.
 *
 * Android asks the user before every session, and shows that the screen is
 * being recorded for as long as it lasts. A bank app that blocks screenshots
 * gives black frames; those are refused with a message instead of being sent.
 */
@AndroidEntryPoint
class ScreenCaptureService : Service() {

    @Inject lateinit var hub: ScreenCaptureHub

    private val main = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    private var workerHandler: Handler? = null

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private val frameLock = Any()
    private var latest: Image? = null

    private var overlay: View? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var countView: TextView? = null
    private var busy = false
    private var ended = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DONE -> { end(review = true); return START_NOT_STICKY }
            ACTION_CANCEL -> { end(review = false); return START_NOT_STICKY }
        }
        if (projection != null) return START_NOT_STICKY

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Must be in the foreground before the projection is taken
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            } else 0
        )

        val manager = getSystemService(MediaProjectionManager::class.java)
        val p = runCatching { manager.getMediaProjection(resultCode, data) }.getOrNull()
        if (p == null) {
            end(review = false)
            return START_NOT_STICKY
        }
        projection = p
        // Android stops the projection itself when the user ends it from the
        // status bar, or locks the phone; keep what was taken
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { end(review = true) }
            }
        }, main)

        worker = HandlerThread("screen-capture").also { it.start() }
        workerHandler = Handler(worker!!.looper)
        startDisplay(p)
        showOverlay()
        hub.started()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        end(review = hub.count.value > 0, openApp = false)
        super.onDestroy()
    }

    // ─── Screen ──────────────────────────────────────────────────────────────

    private fun startDisplay(p: MediaProjection) {
        val windowManager = getSystemService(WindowManager::class.java)
        val width: Int
        val height: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            width = bounds.width()
            height = bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            width = metrics.widthPixels
            height = metrics.heightPixels
        }
        val dpi = resources.displayMetrics.densityDpi

        val r = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        // Keep only the newest frame. A reader left full stops receiving, and
        // the frame taken would then be one from long ago.
        r.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            synchronized(frameLock) {
                latest?.close()
                latest = image
            }
        }, workerHandler)
        reader = r
        display = p.createVirtualDisplay(
            "privatregnskap-skjerm", width, height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, null
        )
    }

    private fun capture() {
        if (busy || ended) return
        if (hub.count.value >= MAX_SCREENSHOTS) {
            toast("Maks $MAX_SCREENSHOTS skjermbilder. Trykk Ferdig.")
            return
        }
        busy = true
        // Hide the button, and wait for a frame without it
        overlay?.visibility = View.INVISIBLE
        main.postDelayed({
            workerHandler?.post {
                val bitmap = synchronized(frameLock) { latest?.let { toBitmap(it) } }
                val shot = bitmap?.let { b ->
                    if (isBlank(b)) {
                        b.recycle()
                        null
                    } else {
                        val out = ByteArrayOutputStream()
                        b.compress(Bitmap.CompressFormat.JPEG, 85, out)
                        b.recycle()
                        out.toByteArray()
                    }
                }
                main.post {
                    overlay?.visibility = View.VISIBLE
                    busy = false
                    when {
                        bitmap == null -> toast("Fikk ikke tak i skjermen. Prøv igjen.")
                        shot == null -> toast("Skjermen ble svart. Denne appen sperrer trolig skjermbilder.")
                        else -> {
                            val n = hub.count.value + 1
                            hub.add(Screenshot("skjerm-$n.jpeg", "image/jpeg", shot), MAX_SCREENSHOTS)
                            updateCount()
                        }
                    }
                }
            }
        }, CAPTURE_DELAY_MS)
    }

    private fun toBitmap(image: Image): Bitmap? = runCatching {
        val plane = image.planes[0]
        val buffer = plane.buffer.also { it.rewind() }
        val pixelStride = plane.pixelStride
        val rowPadding = plane.rowStride - pixelStride * image.width
        val padded = Bitmap.createBitmap(
            image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888
        )
        padded.copyPixelsFromBuffer(buffer)
        if (rowPadding == 0) padded
        else Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { padded.recycle() }
    }.getOrNull()

    /** A protected window comes out as one flat colour, usually black. */
    private fun isBlank(bitmap: Bitmap): Boolean {
        val first = bitmap.getPixel(0, 0)
        val stepX = maxOf(1, bitmap.width / 12)
        val stepY = maxOf(1, bitmap.height / 24)
        var y = 0
        while (y < bitmap.height) {
            var x = 0
            while (x < bitmap.width) {
                if (bitmap.getPixel(x, y) != first) return false
                x += stepX
            }
            y += stepY
        }
        return true
    }

    // ─── Floating button ─────────────────────────────────────────────────────

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        val windowManager = getSystemService(WindowManager::class.java)
        fun dp(value: Int) = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
        ).toInt()

        fun pill(text: String, colour: Int) = TextView(this).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(colour)
            }
        }

        val read = pill("Les skjerm", 0xEE1565C0.toInt())
        val count = pill("0", 0xCC333333.toInt())
        val done = pill("Ferdig", 0xEE2E7D32.toInt())
        countView = count

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            val gap = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            addView(read)
            addView(count, LinearLayout.LayoutParams(gap))
            addView(done, LinearLayout.LayoutParams(gap))
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(8)
            y = resources.displayMetrics.heightPixels / 3
        }
        overlayParams = params

        // Every part of the button can be dragged; a tap that did not move is a click
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        fun draggable(view: View, onClick: () -> Unit) {
            var downX = 0f
            var downY = 0f
            var startX = 0
            var startY = 0
            var dragging = false
            view.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX; downY = event.rawY
                        startX = params.x; startY = params.y
                        dragging = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
                        if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                        if (dragging) {
                            // Anchored at the right edge, so x grows to the left
                            params.x = startX - dx.toInt()
                            params.y = startY + dy.toInt()
                            runCatching { windowManager.updateViewLayout(root, params) }
                        }
                    }
                    MotionEvent.ACTION_UP -> if (!dragging) onClick()
                }
                true
            }
        }
        draggable(read) { capture() }
        draggable(count) { capture() }
        draggable(done) { end(review = true) }

        runCatching { windowManager.addView(root, params) }.onSuccess { overlay = root }.onFailure {
            toast("Appen har ikke lov til å vise knappen over andre apper.")
            end(review = false)
        }
    }

    private fun updateCount() {
        countView?.text = hub.count.value.toString()
    }

    // ─── End ─────────────────────────────────────────────────────────────────

    private fun end(review: Boolean, openApp: Boolean = true) {
        if (ended) return
        ended = true

        overlay?.let { view -> runCatching { getSystemService(WindowManager::class.java).removeView(view) } }
        overlay = null
        display?.release()
        display = null
        reader?.close()
        reader = null
        synchronized(frameLock) {
            latest?.close()
            latest = null
        }
        projection?.let { p -> runCatching { p.stop() } }
        projection = null
        worker?.quitSafely()
        worker = null

        val keep = review && hub.count.value > 0
        if (!keep) hub.takeAll()
        hub.stopped(review = keep)

        if (keep && openApp) {
            // Back to the import screen, where the frames are waiting
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                )
            }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ─── Notification ────────────────────────────────────────────────────────

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Lesing av skjermen", NotificationManager.IMPORTANCE_LOW)
            )
        }
        fun action(action: String, code: Int) = PendingIntent.getService(
            this, code,
            Intent(this, ScreenCaptureService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Privatregnskap leser skjermen")
            .setContentText("Trykk «Les skjerm» på knappen når riktig bilde vises.")
            .setOngoing(true)
            .addAction(0, "Ferdig", action(ACTION_DONE, 1))
            .addAction(0, "Avbryt", action(ACTION_CANCEL, 2))
            .build()
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val EXTRA_RESULT_CODE = "result_code"
        private const val EXTRA_DATA = "data"
        private const val ACTION_DONE = "eu.privatregnskap.app.capture.DONE"
        private const val ACTION_CANCEL = "eu.privatregnskap.app.capture.CANCEL"
        private const val CHANNEL_ID = "screen_capture"
        private const val NOTIFICATION_ID = 1003
        private const val CAPTURE_DELAY_MS = 350L

        /** Starts a session with the consent the user just gave. */
        fun start(context: Context, resultCode: Int, data: Intent) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ScreenCaptureService::class.java)
                    .putExtra(EXTRA_RESULT_CODE, resultCode)
                    .putExtra(EXTRA_DATA, data)
            )
        }
    }
}
