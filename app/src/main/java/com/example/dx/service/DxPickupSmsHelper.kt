package com.example.dx.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

object DxPickupSmsHelper {
    private const val PREF_NAME = "dx_ui_prefs"
    private const val KEY_SMS_ENABLED = "pickup_sms_enabled"
    private const val KEY_LAST_SMS_ID = "pickup_last_sms_id"
    private const val KEY_LAST_SCAN_MS = "pickup_last_sms_scan_ms"
    private const val KEY_LAST_HIT_COUNT = "pickup_last_sms_hit_count"

    @Volatile
    private var lastAutoScanWallMs: Long = 0L

    fun hasReadSmsPermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ctx.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasReceiveSmsPermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ctx.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasAnySmsPermission(ctx: Context): Boolean =
        hasReadSmsPermission(ctx) || hasReceiveSmsPermission(ctx)

    fun isUserEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SMS_ENABLED, true)

    fun setUserEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SMS_ENABLED, enabled).apply()
    }

    fun lastScanTimestampMs(ctx: Context): Long =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getLong(KEY_LAST_SCAN_MS, 0L)

    fun lastHitCount(ctx: Context): Int =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).getInt(KEY_LAST_HIT_COUNT, 0)

    fun scanRecentSmsInbox(ctx: Context, lookbackDays: Int = 5, force: Boolean = false): Int {
        if (!isUserEnabled(ctx) || !hasReadSmsPermission(ctx)) return 0
        val now = System.currentTimeMillis()
        if (!force && (now - lastAutoScanWallMs) < 25_000L) return 0
        lastAutoScanWallMs = now

        val prefs = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val lastSeenId = if (force) 0L else prefs.getLong(KEY_LAST_SMS_ID, 0L)
        val sinceMs = now - lookbackDays.coerceIn(1, 14) * 86_400_000L

        var maxIdSeen = lastSeenId
        var added = 0
        try {
            val uri = Uri.parse("content://sms/inbox")
            val projection = arrayOf("_id", "address", "body", "date")
            val selection = if (lastSeenId > 0L) "_id > ? AND date >= ?" else "date >= ?"
            val selectionArgs = if (lastSeenId > 0L) {
                arrayOf(lastSeenId.toString(), sinceMs.toString())
            } else {
                arrayOf(sinceMs.toString())
            }
            ctx.contentResolver.query(uri, projection, selection, selectionArgs, "date DESC LIMIT 80")?.use { c ->
                val idxId = c.getColumnIndex("_id")
                val idxAddr = c.getColumnIndex("address")
                val idxBody = c.getColumnIndex("body")
                while (c.moveToNext()) {
                    val id = if (idxId >= 0) c.getLong(idxId) else 0L
                    if (id > maxIdSeen) maxIdSeen = id
                    val addr = if (idxAddr >= 0) c.getString(idxAddr).orEmpty() else ""
                    val body = if (idxBody >= 0) c.getString(idxBody).orEmpty() else ""
                    if (body.isBlank()) continue
                    val parsed = DxHubBridgeStorage.parsePickupText(body, titleHint = addr) ?: continue
                    if (DxHubBridgeStorage.mergePickupCode(ctx.applicationContext, parsed, source = "sms")) {
                        added++
                    }
                }
            }
            prefs.edit()
                .putLong(KEY_LAST_SMS_ID, maxIdSeen)
                .putLong(KEY_LAST_SCAN_MS, now)
                .putInt(KEY_LAST_HIT_COUNT, added)
                .apply()
        } catch (_: Throwable) {
        }
        return added
    }
}
