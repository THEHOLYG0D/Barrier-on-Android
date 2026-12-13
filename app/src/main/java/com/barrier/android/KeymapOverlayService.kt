package com.barrier.android

import android.app.AlertDialog
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

class KeymapOverlayService : Service() {

    companion object {
        const val ACTION_OPEN_EDITOR = "com.barrier.android.OPEN_EDITOR"
        const val ACTION_CLOSE_EDITOR = "com.barrier.android.CLOSE_EDITOR"
        const val ACTION_REFRESH = "com.barrier.android.REFRESH_OVERLAY"
        val isEditorOpenFlow = MutableStateFlow(false)
    }

    private lateinit var wm: WindowManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var pollJob: Job? = null

    private var bubbleView: View? = null
    private var toolbarView: View? = null
    private var trashView: View? = null
    private val nodeViews = mutableListOf<View>()
    private val nodes = mutableListOf<NodeData>()

    private var isEditorOpen = false
    private var editorAlpha = 0.85f
    private var isGameInForeground = true
    private var screenW = 1080
    private var screenH = 2400

    private val availableKeys = arrayOf(
        "Up", "Down", "Left", "Right",
        "Shift", "Ctrl", "Space", "Enter", "Tab",
        "1", "2", "3", "4", "5",
        "W", "A", "S", "D", "R", "F", "Q", "E", "Oem3",
        "Delete Node"
    )

    data class NodeData(
        val type: String,
        var key: String,
        var xPct: Double,
        var yPct: Double,
        var pairId: Int = -1
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        updateScreenDims()
        loadActiveConfig()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_OPEN_EDITOR -> {
                isEditorOpen = true
                isEditorOpenFlow.value = true
                loadActiveConfig()
                renderState()
            }
            ACTION_CLOSE_EDITOR -> {
                isEditorOpen = false
                isEditorOpenFlow.value = false
                renderState()
            }
            ACTION_REFRESH -> {
                loadActiveConfig()
                renderState()
            }
            else -> {
                loadActiveConfig()
                renderState()
            }
        }
        startForegroundPollingIfNeeded()
        return START_STICKY
    }

    private fun updateScreenDims() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        screenW = metrics.widthPixels
        screenH = metrics.heightPixels
    }

    private fun getActiveConfigFile(): File? {
        val prefs = getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE)
        val pkg = prefs.getString("selected_game", null) ?: return null
        val cfg = prefs.getString("selected_config", "default") ?: "default"
        val dir = File(getExternalFilesDir("keymaps"), pkg)
        dir.mkdirs()
        return File(dir, "$cfg.json")
    }

    private fun loadActiveConfig() {
        nodes.clear()
        val file = getActiveConfigFile()
        val json = if (file != null && file.exists()) {
            file.readText()
        } else {
            getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE).getString("keymap_json", null)
        } ?: return

        val profile = KeymapProfile.parseBlueStacksCfg(json) ?: return
        BarrierService.activeProfile = profile
        var pairCounter = 1
        for (c in profile.controls) {
            when (c) {
                is GameControl.Tap -> nodes.add(NodeData("Tap", c.keyCombo, c.xPct, c.yPct))
                is GameControl.Swipe -> {
                    val pid = pairCounter++
                    nodes.add(NodeData("SwipeStart", c.keyCombo, c.x1Pct, c.y1Pct, pid))
                    nodes.add(NodeData("SwipeEnd", c.keyCombo, c.x2Pct, c.y2Pct, pid))
                }
            }
        }
    }

    private fun startForegroundPollingIfNeeded() {
        pollJob?.cancel()
        val prefs = getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE)
        val mode = prefs.getString("bubble_mode", "OFF") ?: "OFF"
        val targetPkg = prefs.getString("selected_game", "") ?: ""

        if (mode != "GAME" || targetPkg.isEmpty()) {
            isGameInForeground = true
            renderState()
            return
        }

        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val fg = try {
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity'"))
                    val out = p.inputStream.bufferedReader().readText()
                    out.contains(targetPkg)
                } catch (_: Exception) {
                    false
                }
                if (fg != isGameInForeground) {
                    isGameInForeground = fg
                    withContext(Dispatchers.Main) { renderState() }
                }
                delay(1500)
            }
        }
    }

    private fun overlayType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun clearAllViews() {
        bubbleView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubbleView = null
        toolbarView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        toolbarView = null
        trashView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        trashView = null
        nodeViews.forEach { try { wm.removeView(it) } catch (_: Exception) {} }
        nodeViews.clear()
    }

    private fun renderState() {
        clearAllViews()
        val prefs = getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE)
        val bubbleMode = prefs.getString("bubble_mode", "OFF") ?: "OFF"
        val showKeys = prefs.getBoolean("show_keys", false)
        val opacityPct = prefs.getInt("key_opacity", 50).coerceIn(0, 100)
        val opacity = opacityPct / 100f

        if (isEditorOpen) {
            showToolbar()
            renderNodes(editable = true, alpha = opacity.coerceAtLeast(0.05f))
            return
        }

        val shouldShowBubble = when (bubbleMode) {
            "ALWAYS" -> true
            "GAME" -> isGameInForeground
            else -> false
        }
        if (shouldShowBubble) {
            showBubble()
        }
        if (showKeys && opacityPct > 0 && (bubbleMode != "GAME" || isGameInForeground)) {
            renderNodes(editable = false, alpha = opacity)
        }
    }

    private fun showBubble() {
        val sizePx = 120
        val iv = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            alpha = 0.5f
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
        iv.animate().alpha(0.1f).setStartDelay(3000).setDuration(500).start()
        val params = WindowManager.LayoutParams(
            sizePx, sizePx, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val prefs = getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE)
            x = prefs.getInt("bubble_x", 30)
            y = prefs.getInt("bubble_y", 200)
        }

        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false
        iv.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY; startX = params.x; startY = params.y; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downX).toInt(); val dy = (ev.rawY - downY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = startX + dx; params.y = startY + dy
                    wm.updateViewLayout(iv, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        isEditorOpen = true
                        isEditorOpenFlow.value = true
                        renderState()
                    } else {
                        getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE)
                            .edit().putInt("bubble_x", params.x).putInt("bubble_y", params.y).apply()
                    }
                    true
                }
                else -> false
            }
        }
        bubbleView = iv
        wm.addView(iv, params)
    }

    private fun showToolbar() {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E6121826"))
                cornerRadius = 28f
                setStroke(2, Color.parseColor("#44FFFFFF"))
            }
            setPadding(16, 10, 16, 10)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun addBtn(label: String, tooltip: String, onClick: () -> Unit) {
            val btn = Button(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#28FFFFFF"))
                    cornerRadius = 18f
                }
                minimumWidth = 0
                minWidth = 0
                setPadding(16, 6, 16, 6)
                setOnClickListener { onClick() }
                androidx.appcompat.widget.TooltipCompat.setTooltipText(this, tooltip)
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = 6 }
            row.addView(btn, lp)
        }

        addBtn("🎯\nTap", "Add Tap Key") {
            updateScreenDims()
            val n = NodeData("Tap", "", 50.0, 50.0)
            nodes.add(n)
            renderState()
            showKeyPicker(n, isNew = true)
        }
        addBtn("👆\nSwipe", "Add Swipe Gesture") {
            updateScreenDims()
            val pid = (nodes.maxOfOrNull { it.pairId } ?: 0) + 1
            val s = NodeData("SwipeStart", "", 45.0, 55.0, pid)
            val e = NodeData("SwipeEnd", "", 45.0, 35.0, pid)
            nodes.add(s)
            nodes.add(e)
            renderState()
            showKeyPicker(s, isNew = true)
        }
        addBtn("🗑️\nClear", "Clear All Nodes") {
            nodes.clear()
            renderState()
        }
        addBtn("💾\nSave", "Save & Close") {
            saveProfile()
            isEditorOpen = false
            isEditorOpenFlow.value = false
            renderState()
        }
        addBtn("✖️\nHide", "Hide Editor") {
            isEditorOpen = false
            isEditorOpenFlow.value = false
            renderState()
        }

        val prefs = getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE)
        val savedPct = prefs.getInt("key_opacity", 50).coerceIn(0, 100)
        val visRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(4, 8, 4, 2)
        }
        val eyeLabel = TextView(this).apply {
            text = "👁️ $savedPct%"
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(4, 4, 12, 4)
            setOnClickListener {
                prefs.edit().putInt("key_opacity", 0).apply()
                isEditorOpen = false
                isEditorOpenFlow.value = false
                renderState()
            }
        }
        val sb = SeekBar(this).apply {
            max = 100
            progress = savedPct
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        prefs.edit().putInt("key_opacity", p).apply()
                        eyeLabel.text = "👁️ $p%"
                        val a = p / 100f
                        nodeViews.forEach { it.alpha = a.coerceAtLeast(0.05f) }
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        visRow.addView(eyeLabel)
        visRow.addView(sb)

        outer.addView(row)
        outer.addView(visRow)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 30
        }
        toolbarView = outer
        var tbDownX = 0f; var tbDownY = 0f; var tbStartX = 0; var tbStartY = 0
        outer.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    tbDownX = ev.rawX; tbDownY = ev.rawY; tbStartX = params.x; tbStartY = params.y; true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = tbStartX + (ev.rawX - tbDownX).toInt()
                    params.y = tbStartY + (ev.rawY - tbDownY).toInt()
                    wm.updateViewLayout(outer, params)
                    true
                }
                else -> false
            }
        }
        wm.addView(outer, params)
    }

    private fun renderNodes(editable: Boolean, alpha: Float) {
        updateScreenDims()
        for (node in nodes.toList()) {
            val sizePx = 104
            val tv = TextView(this).apply {
                text = when (node.type) {
                    "SwipeStart" -> "${node.key}\n▶"
                    "SwipeEnd" -> "${node.key}\n■"
                    else -> node.key
                }
                textSize = 11f
                setTextColor(Color.WHITE)
                this.alpha = alpha
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(
                        when (node.type) {
                            "SwipeStart" -> Color.parseColor("#CC0099CC")
                            "SwipeEnd" -> Color.parseColor("#CCFF6600")
                            else -> Color.parseColor("#CC2563EB")
                        }
                    )
                    setStroke(3, Color.WHITE)
                }
            }

            val flags = if (editable) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }

            val params = WindowManager.LayoutParams(
                sizePx, sizePx, overlayType(), flags, PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = ((node.xPct / 100.0) * screenW).toInt() - sizePx / 2
                y = ((node.yPct / 100.0) * screenH).toInt() - sizePx / 2
            }

            if (editable) {
                var downRawX = 0f; var downRawY = 0f; var startX = 0; var startY = 0; var moved = false
                tv.setOnTouchListener { _, ev ->
                    when (ev.action) {
                        MotionEvent.ACTION_DOWN -> {
                            downRawX = ev.rawX; downRawY = ev.rawY; startX = params.x; startY = params.y; moved = false; true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (ev.rawX - downRawX).toInt(); val dy = (ev.rawY - downRawY).toInt()
                            if (abs(dx) > 8 || abs(dy) > 8) {
                                moved = true
                                showTrashZone()
                            }
                            params.x = startX + dx; params.y = startY + dy
                            node.xPct = ((params.x + sizePx / 2.0) / screenW) * 100.0
                            node.yPct = ((params.y + sizePx / 2.0) / screenH) * 100.0
                            wm.updateViewLayout(tv, params)
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            hideTrashZone()
                            if (!moved) {
                                showKeyPicker(node, isNew = false)
                            } else if (ev.rawY > screenH - 220 && abs(ev.rawX - screenW / 2f) < 180) {
                                if (node.pairId > 0) nodes.removeAll { it.pairId == node.pairId } else nodes.remove(node)
                                renderState()
                            }
                            true
                        }
                        else -> false
                    }
                }
            }

            nodeViews.add(tv)
            wm.addView(tv, params)
        }
    }

    private fun showTrashZone() {
        if (trashView != null) return
        val tv = TextView(this).apply {
            text = "🗑️"
            textSize = 24f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CCDC2626"))
                setStroke(3, Color.WHITE)
            }
        }
        val params = WindowManager.LayoutParams(
            130, 130, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = 50
        }
        trashView = tv
        wm.addView(tv, params)
    }

    private fun hideTrashZone() {
        trashView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        trashView = null
    }

    private fun keyEventToName(keyCode: Int): String? {
        return when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_UP -> "Up"
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> "Down"
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> "Left"
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> "Right"
            android.view.KeyEvent.KEYCODE_SHIFT_LEFT, android.view.KeyEvent.KEYCODE_SHIFT_RIGHT -> "Shift"
            android.view.KeyEvent.KEYCODE_CTRL_LEFT, android.view.KeyEvent.KEYCODE_CTRL_RIGHT -> "Ctrl"
            android.view.KeyEvent.KEYCODE_ALT_LEFT, android.view.KeyEvent.KEYCODE_ALT_RIGHT -> "Alt"
            android.view.KeyEvent.KEYCODE_SPACE -> "Space"
            android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
            android.view.KeyEvent.KEYCODE_TAB -> "Tab"
            android.view.KeyEvent.KEYCODE_GRAVE -> "Oem3"
            in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> ('0' + (keyCode - android.view.KeyEvent.KEYCODE_0)).toString()
            in android.view.KeyEvent.KEYCODE_A..android.view.KeyEvent.KEYCODE_Z -> ('A' + (keyCode - android.view.KeyEvent.KEYCODE_A)).toString()
            else -> null
        }
    }

    private fun showKeyPicker(node: NodeData, isNew: Boolean = false) {
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Press Any Key (${node.type})")
            .setMessage("Press any key on your keyboard to assign it, or Back to cancel.")
            .setNegativeButton("Cancel") { d, _ -> d.cancel() }
            .setOnCancelListener {
                if (isNew && node.key.isEmpty()) {
                    if (node.pairId > 0) nodes.removeAll { it.pairId == node.pairId } else nodes.remove(node)
                    renderState()
                }
            }
            .create()
        dlg.setOnKeyListener { _, keyCode, event ->
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                    dlg.cancel()
                    return@setOnKeyListener true
                }
                val name = keyEventToName(keyCode)
                if (name != null) {
                    if (node.pairId > 0) nodes.filter { it.pairId == node.pairId }.forEach { it.key = name } else node.key = name
                    dlg.dismiss()
                    renderState()
                    return@setOnKeyListener true
                }
            }
            false
        }
        dlg.window?.setType(overlayType())
        dlg.show()
    }

    private fun saveProfile() {
        val controlsArr = JSONArray()
        for (n in nodes) {
            if (n.type == "Tap") {
                controlsArr.put(JSONObject().apply {
                    put("Type", "Tap"); put("Key", n.key); put("X", n.xPct); put("Y", n.yPct)
                })
            } else if (n.type == "SwipeStart") {
                val end = nodes.firstOrNull { it.type == "SwipeEnd" && it.pairId == n.pairId } ?: continue
                controlsArr.put(JSONObject().apply {
                    put("Type", "Swipe"); put("Key", n.key); put("X1", n.xPct); put("Y1", n.yPct)
                    put("X2", end.xPct); put("Y2", end.yPct); put("Speed", 200.0)
                })
            }
        }
        val root = JSONObject().put(
            "ControlSchemes",
            JSONArray().put(
                JSONObject().apply {
                    put("Name", "Visual Overlay")
                    put("Selected", true)
                    put("GameControls", controlsArr)
                }
            )
        )
        val jsonStr = root.toString()
        getActiveConfigFile()?.writeText(jsonStr)
        getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE).edit().putString("keymap_json", jsonStr).apply()

        val profile = KeymapProfile.parseBlueStacksCfg(jsonStr)
        BarrierService.activeProfile = profile
        Toast.makeText(this, "Saved ${profile?.controls?.size ?: 0} controls", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        isEditorOpenFlow.value = false
        pollJob?.cancel()
        scope.cancel()
        clearAllViews()
        super.onDestroy()
    }
}
