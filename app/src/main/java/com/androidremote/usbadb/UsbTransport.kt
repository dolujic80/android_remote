package com.androidremote.usbadb

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import java.io.IOException
import java.net.SocketTimeoutException

/** ADB over a USB cable: bulk endpoints of the other phone's ADB interface (this phone is the host). */
class UsbTransport private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val inEndpoint: UsbEndpoint,
    private val outEndpoint: UsbEndpoint,
) : AdbTransport {

    @Volatile private var closed = false

    override fun write(data: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            if (closed) throw IOException("USB connection closed")
            val n = connection.bulkTransfer(outEndpoint, data, offset, length - offset, WRITE_TIMEOUT_MS)
            if (n < 0) throw IOException("USB write failed")
            offset += n
        }
    }

    override fun readFully(buffer: ByteArray, length: Int, timeoutMs: Int) {
        val end = System.currentTimeMillis() + timeoutMs
        var got = 0
        while (got < length) {
            if (closed) throw IOException("USB connection closed")
            val left = end - System.currentTimeMillis()
            if (left <= 0) throw SocketTimeoutException("USB read timed out")
            // A -1 here is either "nothing yet" or a real error; short slices let us notice a close.
            val n = connection.bulkTransfer(inEndpoint, buffer, got, length - got, left.coerceAtMost(500).toInt())
            if (n > 0) got += n
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try { connection.releaseInterface(usbInterface) } catch (_: Exception) {}
        connection.close()
    }

    companion object {
        private const val WRITE_TIMEOUT_MS = 5_000

        /** The ADB interface (class 0xFF, subclass 0x42, protocol 1) of [device], if it has one. */
        fun findInterface(device: UsbDevice): UsbInterface? {
            for (i in 0 until device.interfaceCount) {
                val intf = device.getInterface(i)
                if (intf.interfaceClass == 0xFF && intf.interfaceSubclass == 0x42 && intf.interfaceProtocol == 1) {
                    return intf
                }
            }
            return null
        }

        fun open(manager: UsbManager, device: UsbDevice): UsbTransport {
            val intf = findInterface(device) ?: throw IOException("This USB device has no ADB interface")
            var inEp: UsbEndpoint? = null
            var outEp: UsbEndpoint? = null
            for (i in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(i)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep else outEp = ep
            }
            if (inEp == null || outEp == null) throw IOException("ADB interface is missing its endpoints")
            val connection = manager.openDevice(device) ?: throw IOException("Couldn't open the USB device")
            if (!connection.claimInterface(intf, true)) {
                connection.close()
                throw IOException("Couldn't claim the ADB interface")
            }
            return UsbTransport(connection, intf, inEp, outEp)
        }
    }
}
