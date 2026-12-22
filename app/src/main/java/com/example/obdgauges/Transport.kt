package com.example.obdgauges

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** A byte pipe to an ELM327-compatible adapter. [request] sends one AT/OBD command and returns the reply text (without the '>' prompt). */
interface ObdTransport {
    suspend fun open()
    suspend fun request(cmd: String, timeoutMs: Long = 2500): String
    fun close()
}

/** Classic Bluetooth (SPP/RFCOMM) adapters such as most ELM327 clones. */
@SuppressLint("MissingPermission") // permissions are requested in MainActivity
class ClassicTransport(private val device: BluetoothDevice) : ObdTransport {
    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override suspend fun open() = withContext(Dispatchers.IO) {
        val s = device.createRfcommSocketToServiceRecord(SPP_UUID)
        s.connect()
        socket = s
        input = s.inputStream
        output = s.outputStream
    }

    override suspend fun request(cmd: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        val out = output ?: throw IOException("Not connected")
        val inp = input ?: throw IOException("Not connected")
        out.write((cmd + "\r").toByteArray())
        out.flush()
        val sb = StringBuilder()
        val buf = ByteArray(256)
        val deadline = System.currentTimeMillis() + timeoutMs
        // read whatever has arrived in one go and stop at the '>' prompt; check again every 2 ms
        read@ while (System.currentTimeMillis() < deadline) {
            val n = inp.available()
            if (n > 0) {
                val got = inp.read(buf, 0, minOf(n, buf.size))
                for (i in 0 until got) {
                    val c = buf[i].toInt().toChar()
                    if (c == '>') break@read
                    sb.append(c)
                }
            } else {
                Thread.sleep(2)
            }
        }
        sb.toString().trim()
    }

    override fun close() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }

    companion object {
        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

/**
 * Bluetooth LE (4.0) adapters: Vgate vLinker / iCar Pro BLE, and similar.
 * These expose a serial-over-GATT service. The notify and write characteristics are found automatically,
 * which covers the common layouts (FFF0: FFF1/FFF2, 18F0: 2AF0/2AF1, FFE0: FFE1).
 */
@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class BleTransport(private val context: Context, private val device: BluetoothDevice) : ObdTransport {
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val ready = CompletableDeferred<Unit>()
    private val rx = StringBuilder()
    @Volatile private var pending: CompletableDeferred<String>? = null
    @Volatile private var writeAck: CompletableDeferred<Unit>? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                // shortest Bluetooth LE connection interval (about 7.5-15 ms instead of 30-50 ms): faster replies
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                val e = IOException("Adapter disconnected")
                ready.completeExceptionally(e)
                pending?.completeExceptionally(e)
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val (notify, write) = pickCharacteristics(g)
            if (notify == null || write == null) {
                ready.completeExceptionally(IOException("No serial characteristic found on this device"))
                return
            }
            writeChar = write
            g.setCharacteristicNotification(notify, true)
            val cccd = notify.getDescriptor(CCCD)
            if (cccd == null) {
                ready.complete(Unit)
            } else {
                val indicate = notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY == 0
                cccd.value = if (indicate) BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
                else BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(cccd)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            ready.complete(Unit)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            writeAck?.complete(Unit)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val text = String(c.value ?: return, Charsets.ISO_8859_1)
            synchronized(rx) {
                rx.append(text)
                val i = rx.indexOf(">")
                if (i >= 0) {
                    val reply = rx.substring(0, i)
                    rx.setLength(0)
                    pending?.complete(reply.trim())
                }
            }
        }
    }

    private fun pickCharacteristics(g: BluetoothGatt): Pair<BluetoothGattCharacteristic?, BluetoothGattCharacteristic?> {
        val notifyMask = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
        val writeMask = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        for (svc in g.services) {
            val id = svc.uuid.toString()
            if (id.startsWith("00001800") || id.startsWith("00001801")) continue
            val chars = svc.characteristics
            // one characteristic that does both (FFE1 style)
            chars.firstOrNull { it.properties and notifyMask != 0 && it.properties and writeMask != 0 }
                ?.let { return it to it }
            val n = chars.firstOrNull { it.properties and notifyMask != 0 }
            val w = chars.firstOrNull { it.properties and writeMask != 0 }
            if (n != null && w != null) return n to w
        }
        return null to null
    }

    override suspend fun open() {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        try {
            withTimeout(12_000) { ready.await() }
        } catch (e: Exception) {
            close()
            throw if (e is IOException) e else IOException("Couldn't reach the adapter (is it powered and in range?)")
        }
    }

    override suspend fun request(cmd: String, timeoutMs: Long): String {
        val d = CompletableDeferred<String>()
        synchronized(rx) {
            rx.setLength(0)
            pending = d
        }
        write((cmd + "\r").toByteArray())
        return withTimeoutOrNull(timeoutMs) { d.await() }
            ?: synchronized(rx) { pending = null; rx.toString().trim() }
    }

    private suspend fun write(bytes: ByteArray) {
        val g = gatt ?: throw IOException("Not connected")
        val c = writeChar ?: throw IOException("Not connected")
        val noResponse = c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        c.writeType = if (noResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        for (chunk in bytes.toList().chunked(20)) {
            val ack = CompletableDeferred<Unit>()
            writeAck = ack
            c.value = chunk.toByteArray()
            if (!g.writeCharacteristic(c)) throw IOException("Write failed")
            if (noResponse) delay(4) else withTimeoutOrNull(1000) { ack.await() }
        }
    }

    override fun close() {
        try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {}
        gatt = null
    }

    companion object {
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

/**
 * Wi-Fi adapters (Vgate iCar Wi-Fi, ELM327 Wi-Fi clones, OBDLink MX Wi-Fi): the adapter is a small Wi-Fi
 * hotspot and answers on a TCP port, usually 192.168.0.10:35000. Connect the phone to the adapter's Wi-Fi first.
 * That network has no internet, so the socket is opened on the Wi-Fi network itself (Android would otherwise
 * send it over mobile data).
 */
class WifiTransport(private val context: Context, private val host: String, private val port: Int) : ObdTransport {
    private var socket: java.net.Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override suspend fun open() = withContext(Dispatchers.IO) {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val wifi = cm?.allNetworks?.firstOrNull { n ->
            cm.getNetworkCapabilities(n)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
        } ?: throw IOException("Not on the adapter's Wi-Fi")
        val s = wifi.socketFactory.createSocket()
        s.tcpNoDelay = true
        s.connect(java.net.InetSocketAddress(host, port), 4000)
        socket = s
        input = s.getInputStream()
        output = s.getOutputStream()
    }

    override suspend fun request(cmd: String, timeoutMs: Long): String = withContext(Dispatchers.IO) {
        val out = output ?: throw IOException("Not connected")
        val inp = input ?: throw IOException("Not connected")
        out.write((cmd + "\r").toByteArray())
        out.flush()
        val sb = StringBuilder()
        val buf = ByteArray(256)
        val deadline = System.currentTimeMillis() + timeoutMs
        // same as Bluetooth: read what has arrived and stop at the '>' prompt
        read@ while (System.currentTimeMillis() < deadline) {
            val n = inp.available()
            if (n > 0) {
                val got = inp.read(buf, 0, minOf(n, buf.size))
                if (got < 0) throw IOException("Adapter closed the connection")
                for (i in 0 until got) {
                    val c = buf[i].toInt().toChar()
                    if (c == '>') break@read
                    sb.append(c)
                }
            } else {
                Thread.sleep(2)
            }
        }
        sb.toString().trim()
    }

    override fun close() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }
}
