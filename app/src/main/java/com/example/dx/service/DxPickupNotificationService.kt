package com.example.dx.service

import android.app.AppOpsManager
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.lang.ref.WeakReference

class DxPickupNotificationService : NotificationListenerService() {

    companion object {
        private const val PREF_NAME = "dx_ui_prefs"
        private const val KEY_ENABLED = "pickup_listener_enabled"
        private const val KEY_LAST_CONNECTED_MS = "pickup_listener_last_connected_ms"
        private const val KEY_LAST_CAPTURE_MS = "pickup_listener_last_capture_ms"

        @Volatile
        var isServiceBound: Boolean = false
            private set

        @Volatile
        var isServiceConnected: Boolean = false
            private set

        @Volatile
        private var liveInstance: WeakReference<DxPickupNotificationService>? = null

        @Volatile
        private var lastToggleRebindMs: Long = 0L

        @Volatile
        private var stateListener: (() -> Unit)? = null

        fun isEffectivelyConnected(): Boolean = isServiceConnected || isServiceBound

        fun setConnectionStateListener(listener: (() -> Unit)?) {
            stateListener = listener
        }

        private fun notifyStateChanged() {
            try {
                stateListener?.invoke()
            } catch (_: Throwable) {
            }
        }

        fun isPermissionGranted(ctx: Context): Boolean {
            return try {
                val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
                val cn = ComponentName(ctx, DxPickupNotificationService::class.java)
                flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString())
            } catch (_: Throwable) {
                false
            }
        }

        fun isUserEnabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

        fun setUserEnabled(ctx: Context, enabled: Boolean) {
            ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
            if (enabled) {
                forceRebindIfGranted(ctx, force = true)
            }
        }

        fun isBatteryOptimizationIgnored(ctx: Context): Boolean {
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
                } else {
                    true
                }
            } catch (_: Throwable) {
                true
            }
        }

        fun requestRebindIfGranted(ctx: Context): Boolean = forceRebindIfGranted(ctx, force = false)

        fun forceRebindIfGranted(ctx: Context, force: Boolean = false): Boolean {
            if (!isPermissionGranted(ctx)) return false
            if (isEffectivelyConnected()) return true

            val appCtx = ctx.applicationContext
            val cn = ComponentName(appCtx, DxPickupNotificationService::class.java)
            var triggered = false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                try {
                    requestRebind(cn)
                    triggered = true
                } catch (_: Throwable) {
                }
            }

            val now = System.currentTimeMillis()
            if (force || (now - lastToggleRebindMs) >= 12_000L) {
                lastToggleRebindMs = now
                try {
                    val pm = appCtx.packageManager
                    pm.setComponentEnabledSetting(
                        cn,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                    pm.setComponentEnabledSetting(
                        cn,
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                        PackageManager.DONT_KILL_APP
                    )
                    triggered = true
                } catch (_: Throwable) {
                }
            }
            return triggered
        }

        fun isSensitiveNotificationsBlocked(ctx: Context): Boolean {
            if (Build.VERSION.SDK_INT < 35) return false
            return try {
                val appOps = ctx.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    appOps.unsafeCheckOpNoThrow(
                        "android:receive_sensitive_notifications",
                        Process.myUid(),
                        ctx.packageName
                    )
                } else {
                    @Suppress("DEPRECATION")
                    appOps.checkOpNoThrow(
                        "android:receive_sensitive_notifications",
                        Process.myUid(),
                        ctx.packageName
                    )
                }
                mode != AppOpsManager.MODE_ALLOWED
            } catch (_: Throwable) {
                false
            }
        }

        fun scanActiveNotificationsNow(): Int {
            val svc = liveInstance?.get() ?: return 0
            if (!isServiceConnected || !isUserEnabled(svc)) return 0
            var count = 0
            try {
                val active = svc.activeNotifications ?: return 0
                for (sbn in active) {
                    if (svc.processStatusBarNotification(sbn)) count++
                }
            } catch (_: Throwable) {
            }
            return count
        }

        internal fun extractCandidateBodies(notification: Notification?): Pair<String, List<String>> {
            val extras = notification?.extras ?: return "" to emptyList()
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                .ifBlank { extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString().orEmpty() }
                .ifBlank { extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty() }

            val bodies = LinkedHashSet<String>()
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { bodies.add(it) }
            extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { bodies.add(it) }
            extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { bodies.add(it) }

            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
                line?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { bodies.add(it) }
            }

            try {
                @Suppress("DEPRECATION")
                val msgParcels = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
                msgParcels?.forEach { p ->
                    val b = p as? Bundle ?: return@forEach
                    val msgText = b.getCharSequence("text")?.toString()?.trim().orEmpty()
                    val sender = b.getCharSequence("sender")?.toString()?.trim().orEmpty()
                    if (msgText.isNotEmpty()) {
                        bodies.add(if (sender.isNotEmpty()) "$sender $msgText" else msgText)
                    }
                }
            } catch (_: Throwable) {
            }

            notification.tickerText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { bodies.add(it) }
            return title to bodies.toList()
        }
    }

    override fun onBind(intent: Intent?): IBinder? {
        val binder = super.onBind(intent)
        if (intent?.action == SERVICE_INTERFACE) {
            isServiceBound = true
            liveInstance = WeakReference(this)
            notifyStateChanged()
        }
        return binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (intent?.action == SERVICE_INTERFACE) {
            isServiceBound = false
            isServiceConnected = false
            notifyStateChanged()
        }
        return super.onUnbind(intent)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        isServiceBound = true
        isServiceConnected = true
        liveInstance = WeakReference(this)
        try {
            getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_LAST_CONNECTED_MS, System.currentTimeMillis())
                .apply()
        } catch (_: Throwable) {
        }
        notifyStateChanged()

        scanActiveNotificationsNow()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isServiceConnected = false
        liveInstance = null
        notifyStateChanged()
        forceRebindIfGranted(this, force = false)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || !isUserEnabled(this)) return
        processStatusBarNotification(sbn)
    }

    private fun processStatusBarNotification(sbn: StatusBarNotification): Boolean {
        val pkg = sbn.packageName ?: return false
        if (pkg == packageName) return false
        val (title, bodies) = extractCandidateBodies(sbn.notification)
        if (bodies.isEmpty()) return false
        var mergedAny = false
        for (body in bodies) {
            val parsed = DxHubBridgeStorage.parsePickupText(body, titleHint = title) ?: continue
            if (DxHubBridgeStorage.mergePickupCode(applicationContext, parsed, source = "notification")) {
                mergedAny = true
            }
        }
        if (mergedAny) {
            try {
                getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_LAST_CAPTURE_MS, System.currentTimeMillis())
                    .apply()
            } catch (_: Throwable) {
            }
        }
        return mergedAny
    }
}
