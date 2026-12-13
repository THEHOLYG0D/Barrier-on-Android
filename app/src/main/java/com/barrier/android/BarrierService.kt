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

        @Volatile var keymapperEnabled: Boolean = false
        @Volatile var activeProfile: KeymapProfile? = null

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
    private var screenHeight = 2400
    private var lastX = 0
    private var lastY = 0
    private val activeTapSlots = mutableMapOf<String, Int>()
    private var aimMode = false
    private var aimPanX = 0
    private var aimPanY = 0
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
        screenHeight = h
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
    private fun pctToPanelCoords(xPct: Double, yPct: Double): Pair<Int, Int> {
        val minDim = minOf(screenWidth, screenHeight)
        val maxDim = maxOf(screenWidth, screenHeight)
        return if (screenWidth > screenHeight) {
            val px = ((1.0 - yPct / 100.0) * minDim).toInt().coerceIn(0, minDim - 1)
            val py = ((xPct / 100.0) * maxDim).toInt().coerceIn(0, maxDim - 1)
            px to py
        } else {
            val px = ((xPct / 100.0) * minDim).toInt().coerceIn(0, minDim - 1)
            val py = ((yPct / 100.0) * maxDim).toInt().coerceIn(0, maxDim - 1)
            px to py
        }
    }

    override fun onMouseMove(x: Int, y: Int) {
        if (aimMode) {
            val dx = x - lastX
            val dy = y - lastY
            lastX = x
            lastY = y
            if (dx != 0 || dy != 0) {
                val (cx, cy) = pctToPanelCoords(65.0, 50.0)
                if (screenWidth > screenHeight) {
                    aimPanX -= dy
                    aimPanY += dx
                } else {
                    aimPanX += dx
                    aimPanY += dy
                }
                if (kotlin.math.abs(aimPanX - cx) > 200 || kotlin.math.abs(aimPanY - cy) > 200) {
                    uinput?.touch(8, aimPanX, aimPanY, false)
                    aimPanX = cx
                    aimPanY = cy
                    uinput?.touch(8, aimPanX, aimPanY, true)
                } else {
                    uinput?.touch(8, aimPanX, aimPanY, true)
                }
            }
            return
        }
        lastX = x
        lastY = y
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
                if (aimMode) {
                    val (fx, fy) = pctToPanelCoords(85.0, 75.0)
                    uinput?.touch(7, fx, fy, down)
                    return
                }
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

    override fun onRawKeyEvent(keyId: Int, mask: Int, down: Boolean, isRepeat: Boolean): Boolean {
        if (!keymapperEnabled) return false
        if (keyId == 0xEFBE && down && !isRepeat) { // F1 toggles FPS Aim Mode
            aimMode = !aimMode
            if (aimMode) {
                val (cx, cy) = pctToPanelCoords(65.0, 50.0)
                aimPanX = cx
                aimPanY = cy
                uinput?.touch(8, aimPanX, aimPanY, true)
                appendLog("FPS Aim Mode: ON (F1 to exit)")
            } else {
                uinput?.touch(8, aimPanX, aimPanY, false)
                appendLog("FPS Aim Mode: OFF")
            }
            return true
        }
        val profile = activeProfile ?: return false
        val match = profile.controls.firstOrNull { KeymapProfile.matches(it.keyCombo, keyId, mask) } ?: return false

        when (match) {
            is GameControl.Tap -> {
                if (isRepeat) return true
                val (tx, ty) = pctToPanelCoords(match.xPct, match.yPct)
                if (down) {
                    if (!activeTapSlots.containsKey(match.keyCombo)) {
                        val used = activeTapSlots.values.toSet()
                        val freeSlot = (0..6).firstOrNull { it !in used } ?: return true
                        activeTapSlots[match.keyCombo] = freeSlot
                        uinput?.touch(freeSlot, tx, ty, true)
                    }
                } else {
                    val slot = activeTapSlots.remove(match.keyCombo)
                    if (slot != null) {
                        uinput?.touch(slot, tx, ty, false)
                    }
                }
                return true
            }
            is GameControl.Swipe -> {
                if (down && !isRepeat) {
                    val (x1, y1) = pctToPanelCoords(match.x1Pct, match.y1Pct)
                    val (x2, y2) = pctToPanelCoords(match.x2Pct, match.y2Pct)
                    val dur = (12000.0 / match.speed.coerceAtLeast(50.0)).toInt().coerceIn(50, 400)
                    uinput?.swipe(x1, y1, x2, y2, dur)
                }
                return true
            }
        }
    }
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
