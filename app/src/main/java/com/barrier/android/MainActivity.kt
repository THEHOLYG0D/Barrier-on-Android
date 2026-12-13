package com.barrier.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.barrier.android.databinding.ActivityMainBinding
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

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
        when (prefs.getString("orientation", "AUTO")) {
            "PORTRAIT" -> binding.rbPortrait.isChecked = true
            "LANDSCAPE" -> binding.rbLandscape.isChecked = true
            else -> binding.rbAuto.isChecked = true
        }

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
            BarrierService.status.collect { status ->
                binding.tvStatus.text = status
            }
        }

        binding.btnCopyLogs.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Barrier Logs", binding.tvLogs.text))
            Toast.makeText(this, "Logs copied", Toast.LENGTH_SHORT).show()
        }

        lifecycleScope.launch {
            BarrierService.isConnected.collect { connected ->
                binding.btnConnect.text = if (connected) "Disconnect" else "Connect"
            }
        }

        binding.btnCopyLogs.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Barrier Logs", binding.tvLogs.text))
            Toast.makeText(this, "Logs copied", Toast.LENGTH_SHORT).show()
        }

        lifecycleScope.launch {
            BarrierService.logs.collect { list ->
                binding.tvLogs.text = list.joinToString("\n")
            }
        }
    }
}
