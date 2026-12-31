package tw.aliang.kaiche

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log

/** Starts/stops when the phone connects to/disconnects from the car's Bluetooth. */
class BtReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        // the test emulator has no car: it sends the same event with the address as text (only when switched on there)
        if (i.action == TEST_BT) {
            if (TestHooks.prop("testbt") != "1") return
            handle(ctx, if (i.getBooleanExtra("connected", true)) BluetoothDevice.ACTION_ACL_CONNECTED else BluetoothDevice.ACTION_ACL_DISCONNECTED, i.getStringExtra("addr") ?: return)
            return
        }
        val dev: BluetoothDevice? = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        handle(ctx, i.action ?: return, dev?.address ?: return)
    }

    private fun handle(ctx: Context, action: String, addr: String) {
        val prefs = Prefs(ctx)
        Log.i(DataRepo.TAG, "bluetooth $action $addr chosen=${addr in prefs.btDevices}")
        if (addr !in prefs.btDevices) return
        when (action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> if (prefs.autoBt && !DriveState.running) {
                Log.i(DataRepo.TAG, "car bluetooth connected")
                // Showing the floating window first lets Android allow a start from the background.
                if (Settings.canDrawOverlays(ctx)) try { TempOverlay.flash(ctx) } catch (e: Exception) { }
                DriveService.start(ctx)
            }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> if (prefs.btStop && DriveState.running) DriveService.stop(ctx)
        }
    }

    companion object { const val TEST_BT = "tw.aliang.kaiche.TEST_BT" }
}

class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        if (i.action == DriveService.ACTION_STOP) DriveService.stop(ctx)
    }
}

/** A tiny visible window for a couple of seconds while the service starts. */
object TempOverlay {
    fun flash(ctx: Context) {
        val wm = ctx.getSystemService(android.view.WindowManager::class.java)
        val v = android.widget.TextView(ctx).apply {
            text = ctx.getString(R.string.app_name) + " 啟動中"; setTextColor(android.graphics.Color.WHITE); textSize = 14f
            setPadding(30, 20, 30, 20); setBackgroundColor(android.graphics.Color.parseColor("#E6141920"))
        }
        val p = android.view.WindowManager.LayoutParams(-2, -2, android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            android.graphics.PixelFormat.TRANSLUCENT)
        p.gravity = android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
        wm.addView(v, p)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ try { wm.removeView(v) } catch (e: Exception) { } }, 3000)
    }
}
