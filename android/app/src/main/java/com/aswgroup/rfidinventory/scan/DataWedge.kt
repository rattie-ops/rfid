package com.aswgroup.rfidinventory.scan

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Barcode scanner through Zebra DataWedge with Intent output (not keystrokes).
 *
 * The app creates its own DataWedge profile "ASW-RFID" (barcode on, keystroke off, intent on), so the scanned code
 * reaches the app wherever the cursor is. Screens no longer need to put the cursor in a box when they open, and the
 * on-screen keyboard only appears when the user taps a box. Other apps (Chrome…) keep their own profile.
 */
object DataWedge {
    private const val TAG = "DataWedge"
    const val PROFILE = "ASW-RFID"
    const val SCAN_ACTION = "com.aswgroup.rfidinventory.SCAN"
    private const val DW_ACTION = "com.symbol.datawedge.api.ACTION"

    /** Creates/updates the app profile. Safe to call on every start. */
    fun configure(context: Context) {
        runCatching {
            val app = Bundle().apply {
                putString("PACKAGE_NAME", context.packageName)
                putStringArray("ACTIVITY_LIST", arrayOf("*"))
            }
            val barcode = Bundle().apply {
                putString("PLUGIN_NAME", "BARCODE")
                putString("RESET_CONFIG", "false")
                putBundle("PARAM_LIST", Bundle().apply {
                    putString("scanner_selection", "auto")
                    putString("scanner_input_enabled", "true")
                })
            }
            val intentOut = Bundle().apply {
                putString("PLUGIN_NAME", "INTENT")
                putString("RESET_CONFIG", "true")
                putBundle("PARAM_LIST", Bundle().apply {
                    putString("intent_output_enabled", "true")
                    putString("intent_action", SCAN_ACTION)
                    putString("intent_category", "android.intent.category.DEFAULT")
                    putString("intent_delivery", "2")   // broadcast
                })
            }
            val keystroke = Bundle().apply {
                putString("PLUGIN_NAME", "KEYSTROKE")
                putString("RESET_CONFIG", "true")
                putBundle("PARAM_LIST", Bundle().apply { putString("keystroke_output_enabled", "false") })
            }
            val config = Bundle().apply {
                putString("PROFILE_NAME", PROFILE)
                putString("PROFILE_ENABLED", "true")
                putString("CONFIG_MODE", "CREATE_IF_NOT_EXIST")
                putParcelableArray("APP_LIST", arrayOf(app))
                putParcelableArrayList("PLUGIN_CONFIG", arrayListOf(barcode, intentOut, keystroke))
            }
            context.sendBroadcast(Intent(DW_ACTION).putExtra("com.symbol.datawedge.api.SET_CONFIG", config))
        }.onFailure { Log.w(TAG, "SET_CONFIG", it) }
    }

    /** Listens to scans while the screen is visible; returns the receiver to pass to [stop]. */
    fun start(context: Context, onScan: (String) -> Unit): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val code = intent?.getStringExtra("com.symbol.datawedge.data_string")?.trim().orEmpty()
                if (code.isNotEmpty()) onScan(code)
            }
        }
        // DataWedge is another app, so the receiver must be exported (Android 13+).
        ContextCompat.registerReceiver(context, receiver, IntentFilter(SCAN_ACTION).apply { addCategory(Intent.CATEGORY_DEFAULT) },
            ContextCompat.RECEIVER_EXPORTED)
        return receiver
    }

    fun stop(context: Context, receiver: BroadcastReceiver?) {
        if (receiver != null) runCatching { context.unregisterReceiver(receiver) }
    }
}
