package com.barrier.android

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.barrier.android.databinding.ActivityMainBinding
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val gamePackages = mutableListOf<String>()
    private val configNames = mutableListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = getSharedPreferences("barrier_prefs", Context.MODE_PRIVATE)
        binding.etHost.setText(prefs.getString("host", "192.168.1.100"))
        binding.etPort.setText(prefs.getInt("port", 24800).toString())
        binding.etName.setText(prefs.getString("name", "Android"))
        binding.swTls.isChecked = prefs.getBoolean("tls", false)
        binding.swKeepAwake.isChecked = prefs.getBoolean("keep_awake", false)

        val gameModeOn = prefs.getBoolean("game_mode", false)
        binding.swGameMode.isChecked = gameModeOn
        BarrierService.keymapperEnabled = gameModeOn
        binding.tabLayout.visibility = if (gameModeOn) View.VISIBLE else View.GONE

        binding.swGameMode.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("game_mode", isChecked).apply()
            BarrierService.keymapperEnabled = isChecked
            binding.tabLayout.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (!isChecked) {
                binding.tabLayout.getTabAt(0)?.select()
                binding.layoutConnection.visibility = View.VISIBLE
                binding.layoutGameMapper.visibility = View.GONE
            }
        }

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (!binding.swGameMode.isChecked || e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (kotlin.math.abs(dx) > kotlin.math.abs(dy) && kotlin.math.abs(dx) > 120) {
                    if (dx < 0 && binding.tabLayout.selectedTabPosition == 0) {
                        binding.tabLayout.getTabAt(1)?.select()
                        return true
                    } else if (dx > 0 && binding.tabLayout.selectedTabPosition == 1) {
                        binding.tabLayout.getTabAt(0)?.select()
                        return true
                    }
                }
                return false
            }
        })
        binding.root.setOnTouchListener { _, ev ->
            gestureDetector.onTouchEvent(ev)
            false
        }

        when (prefs.getString("orientation", "AUTO")) {
            "PORTRAIT" -> binding.rbPortrait.isChecked = true
            "LANDSCAPE" -> binding.rbLandscape.isChecked = true
            else -> binding.rbAuto.isChecked = true
        }

        // Tabs
        binding.tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val isConn = tab.position == 0
                binding.layoutConnection.visibility = if (isConn) View.VISIBLE else View.GONE
                binding.layoutGameMapper.visibility = if (isConn) View.GONE else View.VISIBLE
            }
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        // GameMapper setup
        setupGameMapperUI(prefs)

        binding.btnConnect.setOnClickListener {
            if (BarrierService.isConnected.value) {
                startService(Intent(this, BarrierService::class.java).apply {
                    action = BarrierService.ACTION_STOP
                })
            } else {
                val host = binding.etHost.text.toString().trim()
                val port = binding.etPort.text.toString().toIntOrNull() ?: 24800
                val name = binding.etName.text.toString().trim().ifEmpty { "Android" }
                val orientation = when {
                    binding.rbPortrait.isChecked -> "PORTRAIT"
                    binding.rbLandscape.isChecked -> "LANDSCAPE"
                    else -> "AUTO"
                }
                val tls = binding.swTls.isChecked
                val keepAwake = binding.swKeepAwake.isChecked

                prefs.edit()
                    .putString("host", host)
                    .putInt("port", port)
                    .putString("name", name)
                    .putString("orientation", orientation)
                    .putBoolean("tls", tls)
                    .putBoolean("keep_awake", keepAwake)
                    .apply()

                val intent = Intent(this, BarrierService::class.java).apply {
                    action = BarrierService.ACTION_START
                    putExtra(BarrierService.EXTRA_HOST, host)
                    putExtra(BarrierService.EXTRA_PORT, port)
                    putExtra(BarrierService.EXTRA_NAME, name)
                    putExtra(BarrierService.EXTRA_ORIENTATION, orientation)
                    putExtra(BarrierService.EXTRA_TLS, tls)
                    putExtra(BarrierService.EXTRA_KEEP_AWAKE, keepAwake)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
            }
        }

        binding.btnCopyLogs.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Barrier Logs", binding.tvLogs.text))
            Toast.makeText(this, "Logs copied", Toast.LENGTH_SHORT).show()
        }

        lifecycleScope.launch {
            BarrierService.status.collect { binding.tvStatus.text = it }
        }
        lifecycleScope.launch {
            BarrierService.isConnected.collect { connected ->
                binding.btnConnect.text = if (connected) "Disconnect" else "Connect"
            }
        }
        lifecycleScope.launch {
            BarrierService.logs.collect { binding.tvLogs.text = it.joinToString("\n") }
        }
    }

    private fun setupGameMapperUI(prefs: android.content.SharedPreferences) {
        val rootDir = File(getExternalFilesDir("keymaps"), "")
        rootDir.mkdirs()

        fun refreshGames() {
            gamePackages.clear()
            val dirs = rootDir.listFiles()?.filter { it.isDirectory }?.map { it.name } ?: emptyList()
            if (dirs.isEmpty()) {
                File(rootDir, "com.ea.game.nfs14_row").mkdirs()
                gamePackages.add("com.ea.game.nfs14_row")
            } else {
                gamePackages.addAll(dirs.sorted())
            }
            val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, gamePackages)
            binding.spGames.adapter = adapter
            val savedGame = prefs.getString("selected_game", gamePackages.first())
            val idx = gamePackages.indexOf(savedGame).coerceAtLeast(0)
            binding.spGames.setSelection(idx)
        }

        fun refreshConfigs(pkg: String) {
            configNames.clear()
            val gameDir = File(rootDir, pkg).apply { mkdirs() }
            val files = gameDir.listFiles()?.filter { it.extension == "json" }?.map { it.nameWithoutExtension } ?: emptyList()
            if (files.isEmpty()) {
                configNames.add("default")
            } else {
                configNames.addAll(files.sorted())
            }
            val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, configNames)
            binding.spConfigs.adapter = adapter
            val savedCfg = prefs.getString("selected_config", "default")
            val idx = configNames.indexOf(savedCfg).coerceAtLeast(0)
            binding.spConfigs.setSelection(idx)

            binding.llConfigList.removeAllViews()
            for (cName in configNames) {
                val row = android.widget.LinearLayout(this).apply {
                    orientation = android.widget.LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(4, 4, 4, 4)
                }
                val label = android.widget.TextView(this).apply {
                    text = if (cName == savedCfg) "● $cName" else "   $cName"
                    textSize = 14f
                    setPadding(8, 12, 8, 12)
                    layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        showConfigInspector(pkg, cName, File(gameDir, "$cName.json"), prefs) {
                            refreshConfigs(pkg)
                            refreshOverlayIfRunning()
                        }
                    }
                }
                val delBtn = android.widget.Button(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    text = "🗑️"
                    minimumWidth = 0
                    minWidth = 0
                    androidx.appcompat.widget.TooltipCompat.setTooltipText(this, "Delete Config")
                    setOnClickListener {
                        File(gameDir, "$cName.json").delete()
                        if (prefs.getString("selected_config", "") == cName) {
                            prefs.edit().putString("selected_config", "default").apply()
                        }
                        refreshConfigs(pkg)
                        refreshOverlayIfRunning()
                    }
                }
                row.addView(label)
                row.addView(delBtn)
                binding.llConfigList.addView(row)
            }
        }

        refreshGames()

        binding.spGames.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val pkg = gamePackages[pos]
                prefs.edit().putString("selected_game", pkg).apply()
                refreshConfigs(pkg)
                refreshOverlayIfRunning()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        binding.spConfigs.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                val cfg = configNames[pos]
                prefs.edit().putString("selected_config", cfg).apply()
                val pkg = prefs.getString("selected_game", "") ?: ""
                val file = File(File(rootDir, pkg), "$cfg.json")
                if (file.exists()) {
                    val profile = KeymapProfile.parseBlueStacksCfg(file.readText())
                    BarrierService.activeProfile = profile
                }
                refreshOverlayIfRunning()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        androidx.appcompat.widget.TooltipCompat.setTooltipText(binding.btnAddGame, "Add Game")
        androidx.appcompat.widget.TooltipCompat.setTooltipText(binding.btnNewConfig, "Add / Import Config")

        binding.btnAddGame.setOnClickListener {
            val pm = packageManager
            val apps = pm.getInstalledApplications(0)
                .filter { pm.getLaunchIntentForPackage(it.packageName) != null }
                .map { pm.getApplicationLabel(it).toString() to it.packageName }
                .sortedBy { it.first.lowercase() }
            val labels = (listOf("✏️ Enter Package ID manually...") + apps.map { "${it.first}\n(${it.second})" }).toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Select Game / App")
                .setItems(labels) { _, which ->
                    if (which == 0) {
                        val input = EditText(this).apply { hint = "Package name (e.g. com.ea.game.nfs14_row)" }
                        AlertDialog.Builder(this)
                            .setTitle("Enter Package ID")
                            .setView(input)
                            .setPositiveButton("Add") { _, _ ->
                                val pkg = input.text.toString().trim()
                                if (pkg.isNotEmpty()) {
                                    File(rootDir, pkg).mkdirs()
                                    prefs.edit().putString("selected_game", pkg).apply()
                                    refreshGames()
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    } else {
                        val pkg = apps[which - 1].second
                        File(rootDir, pkg).mkdirs()
                        prefs.edit().putString("selected_game", pkg).apply()
                        refreshGames()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        val cfgPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@registerForActivityResult
            try {
                val json = contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: return@registerForActivityResult
                val profile = KeymapProfile.parseBlueStacksCfg(json)
                val pkg = prefs.getString("selected_game", "") ?: ""
                if (profile != null && pkg.isNotEmpty()) {
                    var displayName: String? = null
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) displayName = cursor.getString(idx)
                        }
                    }
                    val rawName = displayName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "imported"
                    val cfgName = rawName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    File(File(rootDir, pkg), "$cfgName.json").writeText(json)
                    prefs.edit().putString("selected_config", cfgName).apply()
                    BarrierService.activeProfile = profile
                    refreshConfigs(pkg)
                    Toast.makeText(this, "Imported '$cfgName' (${profile.controls.size} controls)", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Invalid .cfg file", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Failed to read file: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnNewConfig.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Add Config")
                .setItems(arrayOf("New Blank Config", "Import .cfg File")) { _, which ->
                    if (which == 0) {
                        val input = EditText(this).apply { hint = "Config name (e.g. race_v2)" }
                        AlertDialog.Builder(this)
                            .setTitle("New Config")
                            .setView(input)
                            .setPositiveButton("Create") { _, _ ->
                                val cfg = input.text.toString().trim()
                                val pkg = prefs.getString("selected_game", "") ?: ""
                                if (cfg.isNotEmpty() && pkg.isNotEmpty()) {
                                    File(File(rootDir, pkg), "$cfg.json").writeText("{\"ControlSchemes\":[{\"Name\":\"$cfg\",\"Selected\":true,\"GameControls\":[]}]}")
                                    prefs.edit().putString("selected_config", cfg).apply()
                                    refreshConfigs(pkg)
                                }
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    } else {
                        cfgPicker.launch(arrayOf("*/*"))
                    }
                }
                .show()
        }

        when (prefs.getString("bubble_mode", "OFF")) {
            "ALWAYS" -> binding.rbBubbleAlways.isChecked = true
            "GAME" -> binding.rbBubbleGame.isChecked = true
            else -> binding.rbBubbleOff.isChecked = true
        }

        binding.rgBubbleMode.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                R.id.rbBubbleAlways -> "ALWAYS"
                R.id.rbBubbleGame -> "GAME"
                else -> "OFF"
            }
            prefs.edit().putString("bubble_mode", mode).apply()
            if (mode != "OFF" && !Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant 'Display over other apps' permission", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else if (mode == "OFF" && !binding.swShowKeys.isChecked) {
                stopService(Intent(this, KeymapOverlayService::class.java))
            } else {
                startService(Intent(this, KeymapOverlayService::class.java).apply {
                    action = KeymapOverlayService.ACTION_REFRESH
                })
            }
        }

        binding.swShowKeys.isChecked = prefs.getBoolean("show_keys", false)
        binding.swShowKeys.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("show_keys", isChecked).apply()
            refreshOverlayIfRunning()
        }

        val savedOpacity = prefs.getInt("key_opacity", 50).coerceIn(0, 100)
        binding.sbOpacity.progress = savedOpacity
        binding.tvOpacity.text = "Key Opacity: $savedOpacity%"
        binding.sbOpacity.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.tvOpacity.text = "Key Opacity: $progress%"
                prefs.edit().putInt("key_opacity", progress).apply()
                if (fromUser) refreshOverlayIfRunning()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        binding.btnOpenOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Grant 'Display over other apps' permission", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                val action = if (KeymapOverlayService.isEditorOpenFlow.value) {
                    KeymapOverlayService.ACTION_CLOSE_EDITOR
                } else {
                    KeymapOverlayService.ACTION_OPEN_EDITOR
                }
                startService(Intent(this, KeymapOverlayService::class.java).apply {
                    this.action = action
                })
            }
        }

        lifecycleScope.launch {
            KeymapOverlayService.isEditorOpenFlow.collect { open ->
                binding.btnOpenOverlay.text = if (open) "Close Overlay Editor" else "Open Overlay Editor"
            }
        }
    }

    private fun showConfigInspector(
        pkg: String,
        cfgName: String,
        file: File,
        prefs: android.content.SharedPreferences,
        onUpdated: () -> Unit
    ) {
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 24, 40, 16)
        }
        val nameInput = EditText(this).apply {
            setText(cfgName)
            hint = "Config Name"
        }
        container.addView(nameInput)

        val profile = if (file.exists()) KeymapProfile.parseBlueStacksCfg(file.readText()) else null
        val table = android.widget.TableLayout(this).apply {
            isStretchAllColumns = true
            setPadding(0, 16, 0, 8)
        }
        val header = android.widget.TableRow(this).apply {
            setBackgroundColor(android.graphics.Color.parseColor("#22FFFFFF"))
            setPadding(8, 8, 8, 8)
        }
        header.addView(android.widget.TextView(this).apply { text = "INPUT"; textSize = 12f; setTypeface(null, android.graphics.Typeface.BOLD) })
        header.addView(android.widget.TextView(this).apply { text = "ACTION"; textSize = 12f; setTypeface(null, android.graphics.Typeface.BOLD) })
        table.addView(header)

        if (profile == null || profile.controls.isEmpty()) {
            val emptyRow = android.widget.TableRow(this).apply { setPadding(8, 12, 8, 12) }
            emptyRow.addView(android.widget.TextView(this).apply { text = "—"; textSize = 13f })
            emptyRow.addView(android.widget.TextView(this).apply { text = "No mapped buttons"; textSize = 13f })
            table.addView(emptyRow)
        } else {
            profile.controls.forEachIndexed { idx, c ->
                val row = android.widget.TableRow(this).apply { setPadding(8, 10, 8, 10) }
                val inputTv = android.widget.TextView(this).apply {
                    text = "[${c.keyCombo}] ✎"
                    textSize = 13f
                    setTextColor(android.graphics.Color.parseColor("#38BDF8"))
                    setOnClickListener {
                        val kd = AlertDialog.Builder(this@MainActivity)
                            .setTitle("Press New Key")
                            .setMessage("Press any key on your keyboard...")
                            .setNegativeButton("Cancel", null)
                            .create()
                        kd.setOnKeyListener { _, keyCode, event ->
                            if (event.action == android.view.KeyEvent.ACTION_DOWN && keyCode != android.view.KeyEvent.KEYCODE_BACK) {
                                val newKey = when (keyCode) {
                                    android.view.KeyEvent.KEYCODE_DPAD_UP -> "Up"
                                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> "Down"
                                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> "Left"
                                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> "Right"
                                    android.view.KeyEvent.KEYCODE_SHIFT_LEFT, android.view.KeyEvent.KEYCODE_SHIFT_RIGHT -> "Shift"
                                    android.view.KeyEvent.KEYCODE_CTRL_LEFT, android.view.KeyEvent.KEYCODE_CTRL_RIGHT -> "Ctrl"
                                    android.view.KeyEvent.KEYCODE_SPACE -> "Space"
                                    android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
                                    android.view.KeyEvent.KEYCODE_TAB -> "Tab"
                                    android.view.KeyEvent.KEYCODE_GRAVE -> "Oem3"
                                    in android.view.KeyEvent.KEYCODE_0..android.view.KeyEvent.KEYCODE_9 -> ('0' + (keyCode - android.view.KeyEvent.KEYCODE_0)).toString()
                                    in android.view.KeyEvent.KEYCODE_A..android.view.KeyEvent.KEYCODE_Z -> ('A' + (keyCode - android.view.KeyEvent.KEYCODE_A)).toString()
                                    else -> null
                                }
                                if (newKey != null) {
                                    val rootObj = org.json.JSONObject(file.readText())
                                    val arr = rootObj.getJSONArray("ControlSchemes").getJSONObject(0).getJSONArray("GameControls")
                                    arr.getJSONObject(idx).put("Key", newKey)
                                    file.writeText(rootObj.toString())
                                    text = "[$newKey] ✎"
                                    BarrierService.activeProfile = KeymapProfile.parseBlueStacksCfg(rootObj.toString())
                                    onUpdated()
                                    kd.dismiss()
                                    return@setOnKeyListener true
                                }
                            }
                            false
                        }
                        kd.show()
                    }
                }
                val actionTv = android.widget.TextView(this).apply {
                    textSize = 13f
                    text = when (c) {
                        is GameControl.Tap -> "🎯 Tap (${c.xPct.toInt()}%, ${c.yPct.toInt()}%)"
                        is GameControl.Swipe -> "👆 Swipe (${c.x1Pct.toInt()}%,${c.y1Pct.toInt()}%)→(${c.x2Pct.toInt()}%,${c.y2Pct.toInt()}%)"
                    }
                }
                row.addView(inputTv)
                row.addView(actionTv)
                table.addView(row)
            }
        }
        container.addView(table)

        AlertDialog.Builder(this)
            .setTitle("Config Details")
            .setView(container)
            .setPositiveButton("Save Name") { _, _ ->
                val newName = nameInput.text.toString().trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
                if (newName.isNotEmpty() && newName != cfgName && file.exists()) {
                    val newFile = File(file.parentFile, "$newName.json")
                    file.renameTo(newFile)
                    if (prefs.getString("selected_config", "") == cfgName) {
                        prefs.edit().putString("selected_config", newName).apply()
                    }
                    onUpdated()
                }
            }
            .setNeutralButton("Select") { _, _ ->
                prefs.edit().putString("selected_config", cfgName).apply()
                BarrierService.activeProfile = profile
                onUpdated()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun refreshOverlayIfRunning() {
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, KeymapOverlayService::class.java).apply {
                action = KeymapOverlayService.ACTION_REFRESH
            })
        }
    }
}
