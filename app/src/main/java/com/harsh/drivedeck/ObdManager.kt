package com.harsh.drivedeck

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID

data class ObdData(
    val rpm: Int?,
    val speedKmh: Int?,
    val coolantC: Int?,
    val loadPct: Int?,
    val volts: Float?,
    val intakeC: Int? = null,
    val throttlePct: Int? = null,
    val fuelPct: Int? = null,
    val protocol: String? = null
)

/**
 * Talks to a cheap Bluetooth ELM327 OBD-II adapter (classic Bluetooth, SPP).
 * Runs on its own thread, reconnects automatically, posts results to the main thread.
 */
class ObdManager(
    private val context: Context,
    private val address: String,
    private val listener: Listener
) {
    interface Listener {
        fun onObdStatus(text: String, connected: Boolean)
        fun onObdData(data: ObdData)
        fun onObdCodes(codes: String) {}
    }
    private var protocol: String? = null

    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile private var socket: BluetoothSocket? = null
    private val main = Handler(Looper.getMainLooper())
    private var timeouts = 0

    private var coolant: Int? = null
    private var volts: Float? = null
    private var intake: Int? = null
    private var throttle: Int? = null
    private var fuel: Int? = null
    @Volatile var codesRequested = false

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "obd").also { it.start() }
    }

    fun stop() {
        running = false
        closeSocket()
        thread?.interrupt()
        thread = null
    }

    private fun status(text: String, connected: Boolean) {
        main.post { if (running) listener.onObdStatus(text, connected) }
    }

    private fun closeSocket() {
        try { socket?.close() } catch (_: Exception) { }
        socket = null
    }

    private fun loop() {
        while (running) {
            try {
                status("OBD: connecting…", false)
                val s = connect()
                socket = s
                val input = s.inputStream
                val out = s.outputStream

                status("OBD: starting adapter…", false)
                cmd(out, input, "ATZ", 4000)
                Thread.sleep(500)
                for (c in listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATSP0")) cmd(out, input, c, 2000)
                // First real request makes the adapter search for the car's protocol (slow).
                val probe = cmd(out, input, "0100", 15000)
                if (probe == null || probe.contains("UNABLE") || probe.contains("ERROR")) {
                    throw IOException("car not responding (is the ignition on?)")
                }
                protocol = cmd(out, input, "ATDP", 2000)?.replace("AUTO,", "")?.trim()
                status("OBD: connected", true)
                timeouts = 0

                var tick = 0
                while (running) {
                    val rpm = pid(out, input, "010C")?.let { if (it.size >= 2) (it[0] * 256 + it[1]) / 4 else null }
                    val speed = pid(out, input, "010D")?.getOrNull(0)
                    val load = pid(out, input, "0104")?.getOrNull(0)?.let { it * 100 / 255 }
                    if (tick % 10 == 0) {
                        pid(out, input, "0105")?.getOrNull(0)?.let { coolant = it - 40 }
                        cmd(out, input, "ATRV", 1500)?.let { raw ->
                            raw.filter { it.isDigit() || it == '.' }.toFloatOrNull()?.let { volts = it }
                        }
                        pid(out, input, "010F")?.getOrNull(0)?.let { intake = it - 40 }
                        pid(out, input, "0111")?.getOrNull(0)?.let { throttle = it * 100 / 255 }
                        pid(out, input, "012F")?.getOrNull(0)?.let { fuel = it * 100 / 255 }
                    }
                    if (codesRequested) {
                        codesRequested = false
                        val raw = cmd(out, input, "03", 5000) ?: ""
                        val codes = parseCodes(raw)
                        main.post { listener.onObdCodes(codes) }
                    }
                    val data = ObdData(rpm, speed, coolant, load, volts, intake, throttle, fuel, protocol)
                    main.post { if (running) listener.onObdData(data) }
                    tick++
                    Thread.sleep(120)
                }
            } catch (e: InterruptedException) {
                break
            } catch (e: SecurityException) {
                status("OBD: Bluetooth permission needed", false)
                closeSocket()
                sleepQuietly(10000)
            } catch (e: Exception) {
                if (!running) break
                status("OBD: ${e.message ?: "not connected"} – retrying", false)
                closeSocket()
                sleepQuietly(8000)
            }
        }
        closeSocket()
    }

    private fun sleepQuietly(ms: Long) {
        try { Thread.sleep(ms) } catch (_: InterruptedException) { }
    }

    @SuppressLint("MissingPermission")
    private fun connect(): BluetoothSocket {
        val bm = context.getSystemService(BluetoothManager::class.java)
        val adapter = bm?.adapter ?: throw IOException("no Bluetooth on this tablet")
        if (!adapter.isEnabled) throw IOException("Bluetooth is off")
        val device = adapter.getRemoteDevice(address)
        try { adapter.cancelDiscovery() } catch (_: SecurityException) { }

        val spp = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        return try {
            device.createRfcommSocketToServiceRecord(spp).also { it.connect() }
        } catch (first: IOException) {
            // Many cheap ELM327 clones only work with the hidden channel-1 socket.
            try {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                (m.invoke(device, 1) as BluetoothSocket).also { it.connect() }
            } catch (e: Exception) {
                throw IOException("can't reach adapter")
            }
        }
    }

    private fun parseCodes(raw: String): String {
        val clean = raw.replace(" ", "").replace("\r", "").replace("\n", "").uppercase(Locale.US)
        if (clean.contains("NODATA") || !clean.contains("43")) return "No fault codes stored"
        val data = clean.substring(clean.indexOf("43") + 2)
        val out = mutableListOf<String>()
        var i = 0
        while (i + 4 <= data.length) {
            val chunk = data.substring(i, i + 4); i += 4
            if (chunk == "0000" || !chunk.all { it.isDigit() || it in 'A'..'F' }) continue
            val first = chunk[0].digitToInt(16)
            val letter = "PCBU"[first shr 2]
            out += "$letter${first and 3}${chunk.substring(1)}"
        }
        return if (out.isEmpty()) "No fault codes stored" else out.joinToString(", ")
    }

    /** Sends a command and reads until the ELM '>' prompt. Returns null on timeout. */
    private fun cmd(out: OutputStream, input: InputStream, command: String, timeoutMs: Long): String? {
        while (input.available() > 0) input.read()
        out.write((command + "\r").toByteArray())
        out.flush()
        val sb = StringBuilder()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (input.available() > 0) {
                val b = input.read()
                if (b < 0) throw IOException("adapter disconnected")
                val ch = b.toChar()
                if (ch == '>') return sb.toString().trim()
                sb.append(ch)
            } else {
                Thread.sleep(8)
            }
        }
        return null
    }

    /** Mode 01 PID request, e.g. "010C". Returns the data bytes, or null if the car doesn't answer. */
    private fun pid(out: OutputStream, input: InputStream, p: String): IntArray? {
        val raw = cmd(out, input, p, 1500)
        if (raw == null) {
            timeouts++
            if (timeouts > 6) throw IOException("adapter stopped answering")
            return null
        }
        timeouts = 0
        val clean = raw.replace(" ", "").replace("\r", "").replace("\n", "").uppercase(Locale.US)
        val key = "4" + p.substring(1) // "010C" -> "410C"
        val i = clean.indexOf(key)
        if (i < 0) return null
        val data = clean.substring(i + key.length)
        val n = minOf(data.length / 2, 4)
        val bytes = IntArray(n)
        for (k in 0 until n) {
            bytes[k] = data.substring(k * 2, k * 2 + 2).toIntOrNull(16) ?: return null
        }
        return bytes
    }
}
