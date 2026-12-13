package com.barrier.android

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class BarrierService : Service(), BarrierEventListener {

    companion object {
        const val ACTION_START = "com.barrier.android.START"
        const val ACTION_STOP = "com.barrier.android.STOP"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_NAME = "name"
        const val EXTRA_ORIENTATION = "orientation" // AUTO, PORTRAIT, LANDSCAPE
        const val EXTRA_TLS = "tls"
        const val EXTRA_KEEP_AWAKE = "keep_awake"

        private val _status = MutableStateFlow("Disconnected")
        val status: StateFlow<String> = _status

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected

        private val _logs = MutableStateFlow<List<String>>(emptyList())
        val logs: StateFlow<List<String>> = _logs

        fun appendLog(msg: String) {
            _logs.value = (_logs.value + msg).takeLast(100)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var client: BarrierClient? = null
    private var uinput: UinputBridge? = null
    private var job: Job? = null
    private var prevShowIme: String? = null
    private var screenWidth = 1080
    private var lastX = 0
    private var leftButtonDown = false
    private var edgeStartX: Int? = null
    private var edgeBackTriggered = false
    private var lastClipboardFromBarrier: String? = null
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var persistentWakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAll()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val host = intent.getStringExtra(EXTRA_HOST) ?: return START_NOT_STICKY
                val port = intent.getIntExtra(EXTRA_PORT, 24800)
                val name = intent.getStringExtra(EXTRA_NAME) ?: "Android"
                val orientation = intent.getStringExtra(EXTRA_ORIENTATION) ?: "AUTO"
                val useTls = intent.getBooleanExtra(EXTRA_TLS, false)
                val keepAwake = intent.getBooleanExtra(EXTRA_KEEP_AWAKE, false)

                startForegroundNotification("Connecting to $host:$port...")
                startConnection(host, port, name, orientation, useTls, keepAwake)
            }
        }
        return START_STICKY
    }

    private fun getTargetDimensions(orientationMode: String): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        val minDim = minOf(metrics.widthPixels, metrics.heightPixels)
        val maxDim = maxOf(metrics.widthPixels, metrics.heightPixels)

        return when (orientationMode) {
            "PORTRAIT" -> minDim to maxDim
            "LANDSCAPE" -> maxDim to minDim
            else -> {
                val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                if (isLandscape) maxDim to minDim else minDim to maxDim
            }
        }
    }

    private fun startConnection(host: String, port: Int, name: String, orientation: String, useTls: Boolean, keepAwake: Boolean) {
        stopAll()
        if (keepAwake) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            persistentWakeLock = pm.newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "BarrierAndroid:KeepAwake"
            ).apply { acquire() }
        }
        val (w, h) = getTargetDimensions(orientation)
        screenWidth = w
        appendLog("Screen: ${w}x${h} (mode=$orientation)")

        job = scope.launch(Dispatchers.IO) {
            val bridge = UinputBridge(this@BarrierService)
            if (!bridge.start(w, h)) {
                onLog("ERROR: Failed to start root uinput helper. Is root/KSU granted?")
                onStatusChanged("Root Error", false)
                stopSelf()
                return@launch
            }
            uinput = bridge
            onLog("Root uinput device created (${w}x${h})")

            // Suppress soft keyboard while virtual hardware keyboard is active
            try {
                val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "settings get secure show_ime_with_hard_keyboard"))
                prevShowIme = p.inputStream.bufferedReader().readText().trim().ifEmpty { "1" }
                Runtime.getRuntime().exec(arrayOf("su", "-c", "settings put secure show_ime_with_hard_keyboard 0")).waitFor()
            } catch (_: Exception) {}

            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val listener = ClipboardManager.OnPrimaryClipChangedListener {
                val text = cm.primaryClip?.getItemAt(0)?.text?.toString()
                if (!text.isNullOrEmpty() && text != lastClipboardFromBarrier) {
                    scope.launch(Dispatchers.IO) { client?.sendClipboard(text) }
                }
            }
            clipListener = listener
            scope.launch(Dispatchers.Main) { cm.addPrimaryClipChangedListener(listener) }

            while (isActive) {
                val c = BarrierClient(host, port, name, w, h, useTls, this@BarrierService)
                client = c
                c.start()
                if (!isActive) break
                onStatusChanged("Reconnecting in 3s...", false)
                delay(3000)
            }
        }
    }

    private fun stopAll() {
        persistentWakeLock?.let {
            if (it.isHeld) it.release()
            persistentWakeLock = null
        }
        clipListener?.let {
            (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).removePrimaryClipChangedListener(it)
            clipListener = null
        }
        job?.cancel()
        job = null
        client?.stop()
        client = null
        uinput?.stop()
        uinput = null
        prevShowIme?.let { prev ->
            try {
                Runtime.getRuntime().exec(arrayOf("su", "-c", "settings put secure show_ime_with_hard_keyboard $prev"))
            } catch (_: Exception) {}
            prevShowIme = null
        }
        _isConnected.value = false
        _status.value = "Disconnected"
    }

    override fun onDestroy() {
        stopAll()
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundNotification(text: String) {
        val channelId = "barrier_service"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Barrier Client", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Barrier Android")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pi)
            .build()
        startForeground(1, notif)
    }

    override fun onStatusChanged(status: String, connected: Boolean) {
        _status.value = status
        _isConnected.value = connected
        val nm = getSystemService(NotificationManager::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, "barrier_service")
            .setContentTitle("Barrier Android")
            .setContentText(status)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pi)
            .build()
        nm.notify(1, notif)
    }

    override fun onLog(message: String) = appendLog(message)
    override fun onMouseMove(x: Int, y: Int) {
        lastX = x
        if (leftButtonDown && !edgeBackTriggered) {
            edgeStartX?.let { startX ->
                val draggedInward = if (startX <= 60) (x - startX >= 40) else (startX - x >= 40)
                if (draggedInward) {
                    edgeBackTriggered = true
                    uinput?.keyEvent(158, true)
                    uinput?.keyEvent(158, false)
                }
            }
        }
        uinput?.moveMouse(x, y)
    }
    override fun onMouseButton(button: Int, down: Boolean) {
        when (button) {
            1 -> {
                leftButtonDown = down
                if (down) {
                    edgeBackTriggered = false
                    edgeStartX = if (lastX <= 60 || lastX >= screenWidth - 60) lastX else null
                } else {
                    edgeStartX = null
                    edgeBackTriggered = false
                }
                uinput?.mouseButton(button, down)
            }
            2 -> uinput?.keyEvent(172, down) // Middle click -> Home (scrcpy)
            3 -> uinput?.keyEvent(158, down) // Right click -> Back (scrcpy)
            4 -> uinput?.keyEvent(580, down) // 4th click -> App Switch / Recents (scrcpy)
            5 -> uinput?.keyEvent(139, down) // 5th click -> Menu (scrcpy)
            else -> uinput?.mouseButton(button, down)
        }
    }
    override fun onMouseWheel(xDelta: Int, yDelta: Int) { uinput?.mouseWheel(xDelta, yDelta) }
    override fun onKeyEvent(linuxKeyCode: Int, down: Boolean) { uinput?.keyEvent(linuxKeyCode, down) }
    override fun onScreenEnter(x: Int, y: Int) {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isInteractive) {
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "BarrierAndroid:WakeOnEnter"
            )
            wl.acquire(100)
            wl.release()
        }
        uinput?.moveMouse(x, y)
    }
    override fun onScreenLeave() {}
    override fun onClipboardText(text: String) {
        lastClipboardFromBarrier = text
        scope.launch(Dispatchers.Main) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Barrier", text))
        }
    }
}
