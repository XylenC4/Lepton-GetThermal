package com.lepton_getthermal.dev

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Finds the PureThermal (1e4e:0100) through UsbManager, asks for permission,
 * opens it and hands the file descriptor to Rust (libusb_wrap_sys_device).
 * The connection stays open here; Rust only borrows the fd.
 */
class UsbBridge(private val activity: Activity) {
  companion object {
    private const val TAG = "LeptonUsb"
    private const val VID = 0x1e4e
    private const val PID = 0x0100
    private const val POLL_MS = 1500L
    const val CAMERA_REQUEST = 4711
    private const val ACTION_PERMISSION = "com.lepton_getthermal.dev.USB_PERMISSION"

    init {
      System.loadLibrary("lepton_getthermal_lib")
    }

    private const val RELEASE_POLL_MS = 250L

    @JvmStatic external fun nativeSetUsbFd(fd: Int)
    @JvmStatic external fun nativeIsUsbFdInUse(fd: Int): Boolean
  }

  private val usb = activity.getSystemService(Context.USB_SERVICE) as UsbManager
  private val handler = Handler(Looper.getMainLooper())
  private var device: UsbDevice? = null
  private var connection: UsbDeviceConnection? = null
  private var permissionPending = false
  private var cameraPermissionAsked = false
  private var running = false

  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      when (intent.action) {
        ACTION_PERMISSION -> {
          permissionPending = false
          val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
          Log.i(TAG, "permission granted=$granted")
          scan()
        }
        UsbManager.ACTION_USB_DEVICE_DETACHED -> scan()
      }
    }
  }

  private val poll = object : Runnable {
    override fun run() {
      scan()
      if (running) handler.postDelayed(this, POLL_MS)
    }
  }

  fun start() {
    if (running) return
    running = true
    val filter = IntentFilter().apply {
      addAction(ACTION_PERMISSION)
      addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
    }
    if (Build.VERSION.SDK_INT >= 33) {
      activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      @Suppress("UnspecifiedRegisterReceiverFlag")
      activity.registerReceiver(receiver, filter)
    }
    handler.post(poll)
  }

  fun stop() {
    running = false
    handler.removeCallbacks(poll)
    try { activity.unregisterReceiver(receiver) } catch (_: Exception) {}
    close()
  }

  /** Result of the CAMERA permission dialog. */
  fun onCameraPermissionResult(granted: Boolean) {
    Log.i(TAG, "CAMERA permission granted=$granted")
    if (!granted) cameraPermissionAsked = false // ask again next time the camera is seen
    scan()
  }

  /** Re-check now (e.g. after the USB_DEVICE_ATTACHED intent). */
  fun scan() {
    val dev = usb.deviceList.values.firstOrNull { it.vendorId == VID && it.productId == PID }
    if (dev == null) {
      if (device != null) Log.i(TAG, "camera unplugged")
      close()
      return
    }
    if (connection != null && dev.deviceName == device?.deviceName) return
    if (connection != null) close()

    if (!usb.hasPermission(dev)) {
      // Android 9+ only grants USB access to a UVC device if the app holds CAMERA.
      if (activity.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
        if (!cameraPermissionAsked) {
          cameraPermissionAsked = true
          Log.i(TAG, "requesting CAMERA permission (needed for USB video devices)")
          activity.requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA_REQUEST)
        }
        return
      }
      if (!permissionPending) {
        permissionPending = true
        Log.i(TAG, "requesting permission for ${dev.deviceName}")
        val intent = Intent(ACTION_PERMISSION).setPackage(activity.packageName)
        val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        usb.requestPermission(dev, PendingIntent.getBroadcast(activity, 0, intent, flags))
      }
      return
    }

    val conn = usb.openDevice(dev)
    if (conn == null) {
      Log.w(TAG, "openDevice failed")
      return
    }
    // Take the interfaces from the kernel's UVC driver; libusb claims them again on the same fd.
    for (i in 0 until dev.interfaceCount) {
      val ok = conn.claimInterface(dev.getInterface(i), true)
      Log.i(TAG, "claim interface ${dev.getInterface(i).id}: $ok")
    }
    device = dev
    connection = conn
    Log.i(TAG, "opened ${dev.deviceName}, fd=${conn.fileDescriptor}")
    nativeSetUsbFd(conn.fileDescriptor)
  }

  private fun close() {
    val conn = connection ?: run { device = null; return }
    val fd = conn.fileDescriptor
    // Revoke first: from now on Rust can't start using this fd.
    nativeSetUsbFd(-1)
    connection = null
    device = null
    closeWhenReleased(conn, fd, System.currentTimeMillis())
  }

  /** Close the connection only once Rust has dropped every UsbStream on its fd. */
  private fun closeWhenReleased(conn: UsbDeviceConnection, fd: Int, since: Long) {
    if (nativeIsUsbFdInUse(fd)) {
      handler.postDelayed({ closeWhenReleased(conn, fd, since) }, RELEASE_POLL_MS)
      return
    }
    conn.close()
    Log.i(TAG, "closed fd=$fd after ${System.currentTimeMillis() - since} ms")
  }
}
