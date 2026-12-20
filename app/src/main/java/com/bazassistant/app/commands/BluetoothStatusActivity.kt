package com.bazassistant.app.commands

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle

/**
 * Requests BLUETOOTH_CONNECT only when the user explicitly asks for BT_STATUS.
 * No Bluetooth setting or connection is changed by this screen.
 */
class BluetoothStatusActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST_BT_CONNECT)
        } else {
            showStatus()
        }
    }

    @Deprecated("Deprecated in Android API")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_BT_CONNECT) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            showStatus()
        } else {
            showMessage("Разрешение Bluetooth не выдано. Статус подключённых устройств недоступен.")
        }
    }

    private fun showStatus() {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = manager.adapter
        if (adapter == null) {
            showMessage("На этом устройстве нет Bluetooth-адаптера.")
            return
        }
        try {
            if (!adapter.isEnabled) {
                showMessage("Bluetooth выключен. БАЗ не включал его автоматически.")
                return
            }
            val profiles = mutableListOf(
                BluetoothProfile.A2DP to "Аудиоустройства A2DP",
                BluetoothProfile.HEADSET to "Гарнитуры"
            )
            if (Build.VERSION.SDK_INT >= 33) {
                profiles += BluetoothProfile.LE_AUDIO to "Bluetooth LE Audio"
            }
            val connected = profiles.mapNotNull { (profile, label) ->
                val state = adapter.getProfileConnectionState(profile)
                if (state == BluetoothProfile.STATE_CONNECTED) "$label: подключено" else null
            }
            val message = if (connected.isEmpty()) {
                "Bluetooth включён, активных аудиоподключений не обнаружено."
            } else {
                connected.joinToString("\n")
            }
            showMessage(message)
        } catch (_: SecurityException) {
            showMessage("Android не разрешил прочитать состояние Bluetooth.")
        } catch (_: Exception) {
            showMessage("Не удалось получить состояние Bluetooth.")
        }
    }

    private fun showMessage(message: String) {
        AlertDialog.Builder(this)
            .setTitle("BAZ · Bluetooth")
            .setMessage(message)
            .setPositiveButton("ОК") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private companion object {
        const val REQUEST_BT_CONNECT = 7104
    }
}
