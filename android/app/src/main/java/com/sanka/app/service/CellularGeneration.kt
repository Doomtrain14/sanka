package com.sanka.app.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/** Tracks the mobile data generation (5G / 4G / 3G / E) for the device status chips. */
object CellularGeneration {
    @Volatile private var displayNetworkType: Int = TelephonyManager.NETWORK_TYPE_UNKNOWN
    @Volatile private var overrideNetworkType: Int = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE
    @Volatile private var started = false

    /** Registers for display-info updates (no phone permission needed on Android 12+). */
    fun start(context: Context) {
        if (started || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        started = true
        runCatching { register(context.applicationContext) }.onFailure { started = false }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun register(context: Context) {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        tm.registerTelephonyCallback(
            context.mainExecutor,
            object : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
                override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) {
                    displayNetworkType = info.networkType
                    overrideNetworkType = info.overrideNetworkType
                }
            }
        )
    }

    /** Server network_type value for a cellular connection, e.g. "cellular_5g". */
    fun networkTypeValue(context: Context): String {
        var type = displayNetworkType
        if (type == TelephonyManager.NETWORK_TYPE_UNKNOWN &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        ) {
            type = runCatching {
                (context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager).dataNetworkType
            }.getOrDefault(TelephonyManager.NETWORK_TYPE_UNKNOWN)
        }
        return classify(type, overrideNetworkType)
    }

    fun classify(networkType: Int, overrideType: Int = TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE): String {
        if (overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA ||
            overrideType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED
        ) return "cellular_5g"
        return when (networkType) {
            TelephonyManager.NETWORK_TYPE_NR -> "cellular_5g"
            TelephonyManager.NETWORK_TYPE_LTE, TelephonyManager.NETWORK_TYPE_IWLAN -> "cellular_lte"
            TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A, TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_EHRPD, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "cellular_3g"
            TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_CDMA, TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_GSM, TelephonyManager.NETWORK_TYPE_IDEN -> "cellular_2g"
            else -> "cellular"
        }
    }
}
