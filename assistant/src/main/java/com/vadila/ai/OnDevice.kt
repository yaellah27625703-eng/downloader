package com.vadila.ai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** The phone's connection state. (The app no longer runs AI models on the phone: everything runs on internet servers.) */
object OnDevice {
    private lateinit var app: Context

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    /**
     * True when the phone has a network that can reach the internet. It does not wait for Android's own
     * "validated" check, which fails on some networks that work fine and used to make the app think it was offline.
     */
    fun online(): Boolean {
        if (!::app.isInitialized) return true
        return try {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (e: Exception) {
            true
        }
    }
}
