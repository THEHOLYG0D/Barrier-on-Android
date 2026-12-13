package com.barrier.android

import android.util.Log
import kotlinx.coroutines.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

interface BarrierEventListener {
    fun onStatusChanged(status: String, connected: Boolean)
    fun onLog(message: String)
    fun onMouseMove(x: Int, y: Int)
    fun onMouseButton(button: Int, down: Boolean)
    fun onMouseWheel(xDelta: Int, yDelta: Int)
    fun onKeyEvent(linuxKeyCode: Int, down: Boolean)
    fun onRawKeyEvent(keyId: Int, mask: Int, down: Boolean, isRepeat: Boolean): Boolean = false
    fun onScreenEnter(x: Int, y: Int)
    fun onScreenLeave()
    fun onClipboardText(text: String)
}

class BarrierClient(
    private val host: String,
    private val port: Int,
    private val screenName: String,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val useTls: Boolean,
    private val listener: BarrierEventListener
) {
    private var socket: Socket? = null
    private var running = false
    private var lastNumLock: Boolean? = null

    suspend fun start() = withContext(Dispatchers.IO) {
        running = true
        try {
            listener.onStatusChanged("Connecting to $host:$port...", false)
            listener.onLog("Connecting to $host:$port (TLS=$useTls, ${screenWidth}x${screenHeight})")

            val rawSocket = Socket()
            rawSocket.tcpNoDelay = true
            rawSocket.connect(InetSocketAddress(host, port), 5000)

            socket = if (useTls) {
                val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
                    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
                })
                val sslContext = SSLContext.getInstance("TLS")
                sslContext.init(null, trustAll, SecureRandom())
                val sslSocket = sslContext.socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket
                sslSocket.startHandshake()
                sslSocket
            } else {
                rawSocket
            }

            val input = DataInputStream(socket!!.getInputStream())
            val output = DataOutputStream(socket!!.getOutputStream())

            // 1. Read server hello: "Barrier" + major(2) + minor(2)
            val hello = readPacket(input)
            val helloStr = String(hello, 0, minOf(7, hello.size), Charsets.US_ASCII)
            if (helloStr != "Barrier") {
                throw IllegalStateException("Unexpected server hello: $helloStr")
            }
            val major = ((hello[7].toInt() and 0xFF) shl 8) or (hello[8].toInt() and 0xFF)
            val minor = ((hello[9].toInt() and 0xFF) shl 8) or (hello[10].toInt() and 0xFF)
            listener.onLog("Server Barrier v$major.$minor")

            // 2. Send client hello: "Barrier" + major(2) + minor(2) + nameLen(4) + name
            val nameBytes = screenName.toByteArray(Charsets.UTF_8)
            val clientHello = ByteBuffer.allocate(7 + 2 + 2 + 4 + nameBytes.size)
                .order(ByteOrder.BIG_ENDIAN)
                .put("Barrier".toByteArray(Charsets.US_ASCII))
                .putShort(major.toShort())
                .putShort(minor.toShort())
                .putInt(nameBytes.size)
                .put(nameBytes)
                .array()
            writePacket(output, clientHello)

            listener.onStatusChanged("Connected ($screenName)", true)
            listener.onLog("Handshake sent as '$screenName'")

            // 3. Message loop
            while (running && !socket!!.isClosed) {
                val pkt = readPacket(input)
                if (pkt.size < 4) continue
                val cmd = String(pkt, 0, 4, Charsets.US_ASCII)
                val buf = ByteBuffer.wrap(pkt, 4, pkt.size - 4).order(ByteOrder.BIG_ENDIAN)

                when (cmd) {
                    "QINF" -> {
                        val dinf = ByteBuffer.allocate(4 + 14)
                            .order(ByteOrder.BIG_ENDIAN)
                            .put("DINF".toByteArray(Charsets.US_ASCII))
                            .putShort(0) // x
                            .putShort(0) // y
                            .putShort(screenWidth.toShort())
                            .putShort(screenHeight.toShort())
                            .putShort(0) // warpSize
                            .putShort(0) // mx
                            .putShort(0) // my
                            .array()
                        writePacket(output, dinf)
                        listener.onLog("Sent DINF (${screenWidth}x${screenHeight})")
                    }
                    "CIAK" -> listener.onLog("Server acknowledged screen info")
                    "CALV" -> {
                        writePacket(output, "CALV".toByteArray(Charsets.US_ASCII))
                    }
                    "CINN" -> {
                        val x = buf.short.toInt()
                        val y = buf.short.toInt()
                        listener.onScreenEnter(x, y)
                    }
                    "COUT" -> listener.onScreenLeave()
                    "DMMV" -> {
                        val x = buf.short.toInt()
                        val y = buf.short.toInt()
                        listener.onMouseMove(x, y)
                    }
                    "DMDN" -> {
                        val btn = buf.get().toInt() and 0xFF
                        listener.onMouseButton(btn, true)
                    }
                    "DMUP" -> {
                        val btn = buf.get().toInt() and 0xFF
                        listener.onMouseButton(btn, false)
                    }
                    "DMWM" -> {
                        val xDelta = buf.short.toInt()
                        val yDelta = buf.short.toInt()
                        listener.onMouseWheel(xDelta, yDelta)
                    }
                    "DKDN" -> {
                        val keyId = buf.short.toInt() and 0xFFFF
                        val mask = buf.short.toInt() and 0xFFFF
                        val button = if (buf.remaining() >= 2) buf.short.toInt() and 0xFFFF else 0
                        handleKey(keyId, mask, button, down = true, isRepeat = false)
                    }
                    "DKUP" -> {
                        val keyId = buf.short.toInt() and 0xFFFF
                        val mask = buf.short.toInt() and 0xFFFF
                        val button = if (buf.remaining() >= 2) buf.short.toInt() and 0xFFFF else 0
                        handleKey(keyId, mask, button, down = false, isRepeat = false)
                    }
                    "DKRP" -> {
                        val keyId = buf.short.toInt() and 0xFFFF
                        val mask = buf.short.toInt() and 0xFFFF
                        /* val count = */ buf.short
                        val button = if (buf.remaining() >= 2) buf.short.toInt() and 0xFFFF else 0
                        handleKey(keyId, mask, button, down = true, isRepeat = true)
                    }
                    "CBYE" -> {
                        listener.onLog("Server closed connection")
                        break
                    }
                    "DCLP" -> {
                        // id(1) + seq(4) + mark(1) + totalLen(4) + numFormats(4) + format(4) + dataLen(4) + data
                        if (pkt.size >= 4 + 22) {
                            val id = buf.get().toInt() and 0xFF
                            /* val seq = */ buf.int
                            val mark = buf.get().toInt() and 0xFF
                            if (id == 0 && (mark == 0 || mark == 2)) {
                                /* val totalLen = */ buf.int
                                val numFormats = buf.int
                                if (numFormats >= 1 && buf.remaining() >= 8) {
                                    val fmt = buf.int
                                    val dataLen = buf.int
                                    if (fmt == 0 && dataLen > 0 && buf.remaining() >= dataLen) {
                                        val bytes = ByteArray(dataLen)
                                        buf.get(bytes)
                                        listener.onClipboardText(String(bytes, Charsets.UTF_8))
                                    }
                                }
                            }
                        }
                    }
                    "EUNK" -> listener.onLog("Error: Unknown screen name '$screenName' on server")
                    "EBUS" -> listener.onLog("Error: Screen '$screenName' is already in use")
                    "EBAD" -> listener.onLog("Error: Protocol error")
                }
            }
        } catch (e: EOFException) {
            listener.onLog("Disconnected (EOF)")
        } catch (e: Exception) {
            if (running) {
                Log.e("BarrierClient", "Connection error", e)
                listener.onLog("Error: ${e.message}")
            }
        } finally {
            stop()
            listener.onStatusChanged("Disconnected", false)
        }
    }

    private fun handleKey(keyId: Int, mask: Int, button: Int, down: Boolean, isRepeat: Boolean) {
        if (listener.onRawKeyEvent(keyId, mask, down, isRepeat)) {
            return
        }
        // Sync NumLock state with PC (Barrier KeyModifierNumLock = 0x0010)
        val pcNumLock = (mask and 0x0010) != 0
        if (keyId != 0xEF7F && lastNumLock != pcNumLock) {
            lastNumLock = pcNumLock
            listener.onKeyEvent(69, true)  // KEY_NUMLOCK down
            listener.onKeyEvent(69, false) // KEY_NUMLOCK up
        } else if (keyId == 0xEF7F && down && !isRepeat) {
            lastNumLock = !(lastNumLock ?: false)
        }

        // Scrcpy-style Alt shortcuts (Barrier KeyModifierAlt = 0x0004)
        val altHeld = (mask and 0x0004) != 0
        if (altHeld) {
            val shortcutCode = when (keyId) {
                'h'.code, 'H'.code -> 172 // KEY_HOMEPAGE (Home)
                'b'.code, 'B'.code -> 158 // KEY_BACK (Back)
                's'.code, 'S'.code -> 580 // KEY_APPSELECT (Recents)
                'm'.code, 'M'.code -> 139 // KEY_MENU (Menu)
                'p'.code, 'P'.code -> 116 // KEY_POWER (Power)
                0xEF52 -> 115             // Alt+Up -> KEY_VOLUMEUP
                0xEF54 -> 114             // Alt+Down -> KEY_VOLUMEDOWN
                else -> 0
            }
            if (shortcutCode > 0) {
                listener.onKeyEvent(shortcutCode, down)
                return
            }
        }

        val linuxCode = KeyMap.barrierToLinuxKey(keyId, button)
        if (linuxCode > 0) {
            listener.onKeyEvent(linuxCode, down)
        }
    }

    fun sendClipboard(text: String) {
        val out = socket?.let { if (!it.isClosed) DataOutputStream(it.getOutputStream()) else null } ?: return
        val data = text.toByteArray(Charsets.UTF_8)
        val totalLen = 4 + 4 + 4 + data.size
        val pkt = ByteBuffer.allocate(4 + 1 + 4 + 1 + 4 + totalLen)
            .order(ByteOrder.BIG_ENDIAN)
            .put("DCLP".toByteArray(Charsets.US_ASCII))
            .put(0.toByte()) // clipboard id
            .putInt(0)       // seqNum
            .put(0.toByte()) // mark: full
            .putInt(totalLen)
            .putInt(1)       // numFormats
            .putInt(0)       // format: text
            .putInt(data.size)
            .put(data)
            .array()
        try {
            writePacket(out, pkt)
        } catch (_: Exception) {}
    }

    fun stop() {
        running = false
        try {
            socket?.close()
        } catch (_: Exception) {}
        socket = null
    }

    private fun readPacket(input: DataInputStream): ByteArray {
        val len = input.readInt()
        if (len < 0 || len > 16 * 1024 * 1024) {
            throw IllegalStateException("Invalid packet length: $len")
        }
        val data = ByteArray(len)
        input.readFully(data)
        return data
    }

    private fun writePacket(output: DataOutputStream, data: ByteArray) {
        synchronized(output) {
            output.writeInt(data.size)
            output.write(data)
            output.flush()
        }
    }
}
