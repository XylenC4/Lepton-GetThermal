package com.lepton_getthermal.dev

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : TauriActivity() {
  private var usbBridge: UsbBridge? = null

  override fun onCreate(savedInstanceState: Bundle?) {
    enableEdgeToEdge()
    super.onCreate(savedInstanceState)
    // Keep the web UI clear of the status and navigation bars.
    ViewCompat.setOnApplyWindowInsetsListener(findViewById<View>(android.R.id.content)) { v, insets ->
      val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
      v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
      WindowInsetsCompat.CONSUMED
    }
    usbBridge = UsbBridge(this).also { it.start() }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    // USB_DEVICE_ATTACHED while running: connect right away.
    usbBridge?.scan()
  }

  override fun onResume() {
    super.onResume()
    usbBridge?.scan()
  }

  override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
    super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    if (requestCode == UsbBridge.CAMERA_REQUEST) {
      usbBridge?.onCameraPermissionResult(grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
  }

  override fun onDestroy() {
    usbBridge?.stop()
    usbBridge = null
    super.onDestroy()
  }
}
