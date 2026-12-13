package com.barrier.android

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

class UinputBridge(private val context: Context) {
    private var process: Process? = null
    private var writer: BufferedWriter? = null

    fun start(width: Int, height: Int): Boolean {
        stop()
        return try {
            val binPath = File(context.applicationInfo.nativeLibraryDir, "libuinput_helper.so").absolutePath
            val pb = ProcessBuilder("su", "-c", "$binPath $width $height")
            pb.redirectErrorStream(true)
            process = pb.start()
            writer = BufferedWriter(OutputStreamWriter(process!!.outputStream))
            val reader = BufferedReader(InputStreamReader(process!!.inputStream))
            val line = reader.readLine()
            Log.i("UinputBridge", "Helper output: $line")
            line == "READY"
        } catch (e: Exception) {
            Log.e("UinputBridge", "Failed to start uinput helper", e)
            stop()
            false
        }
    }

    fun moveMouse(x: Int, y: Int) {
        send("M $x $y")
    }

    fun mouseButton(button: Int, down: Boolean) {
        send("B $button ${if (down) 1 else 0}")
    }

    fun mouseWheel(xDelta: Int, yDelta: Int) {
        send("W $xDelta $yDelta")
    }

    fun keyEvent(linuxKeyCode: Int, down: Boolean) {
        send("K $linuxKeyCode ${if (down) 1 else 0}")
    }

    fun touch(slot: Int, x: Int, y: Int, down: Boolean) {
        send("T $slot $x $y ${if (down) 1 else 0}")
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 120) {
        send("S $x1 $y1 $x2 $y2 $durationMs")
    }

    private fun send(cmd: String) {
        try {
            writer?.apply {
                write(cmd)
                newLine()
                flush()
            }
        } catch (_: Exception) {}
    }

    fun stop() {
        try {
            send("Q")
            writer?.close()
            process?.destroy()
        } catch (_: Exception) {}
        writer = null
        process = null
    }
}
