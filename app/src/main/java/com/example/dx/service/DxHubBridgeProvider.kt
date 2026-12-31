package com.example.dx.service

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.File

class DxHubBridgeProvider : ContentProvider() {

    companion object {
        const val AUTHORITY = "${com.example.dx.infra.DxConstants.MODULE_PACKAGE}.hub_bridge"
        const val METHOD_ACK = "ack"
        const val METHOD_READ_PENDING = "read_pending"
        const val METHOD_STATUS = "status"
        const val METHOD_SCAN_SMS = "scan_sms"
        const val METHOD_V2_STATUS = "v2_status"
        const val METHOD_V2_REPORT_TRIP = "v2_report_trip"
        const val PATH_V2_ACTIVE_ZIP = "v2_active.zip"
        const val KEY_JSON = "json"
        const val KEY_SEQ = "seq"
    }

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val ctx = context ?: return Bundle.EMPTY
        val out = Bundle()
        when (method) {
            METHOD_READ_PENDING -> {

                DxPickupNotificationService.requestRebindIfGranted(ctx)
                DxPickupNotificationService.scanActiveNotificationsNow()
                DxPickupSmsHelper.scanRecentSmsInbox(ctx, lookbackDays = 5, force = false)

                val (seq, json) = DxHubBridgeStorage.readPendingSyncQueue(ctx)
                out.putLong(KEY_SEQ, seq)
                out.putString(KEY_JSON, json)
            }
            METHOD_SCAN_SMS -> {
                DxPickupNotificationService.requestRebindIfGranted(ctx)
                val notifAdded = DxPickupNotificationService.scanActiveNotificationsNow()
                val smsAdded = DxPickupSmsHelper.scanRecentSmsInbox(ctx, lookbackDays = 7, force = true)
                val (seq, json) = DxHubBridgeStorage.readPendingSyncQueue(ctx)
                out.putInt("added", smsAdded + notifAdded)
                out.putInt("smsAdded", smsAdded)
                out.putInt("notifAdded", notifAdded)
                out.putLong(KEY_SEQ, seq)
                out.putString(KEY_JSON, json)
            }
            METHOD_STATUS -> {
                DxPickupNotificationService.requestRebindIfGranted(ctx)
                out.putBoolean("smsGranted", DxPickupSmsHelper.hasReadSmsPermission(ctx))
                out.putBoolean("smsReceiveGranted", DxPickupSmsHelper.hasReceiveSmsPermission(ctx))
                out.putBoolean("smsEnabled", DxPickupSmsHelper.isUserEnabled(ctx))
                out.putBoolean("notifGranted", DxPickupNotificationService.isPermissionGranted(ctx))
                out.putBoolean("notifConnected", DxPickupNotificationService.isEffectivelyConnected())
                out.putBoolean("notifEnabled", DxPickupNotificationService.isUserEnabled(ctx))
                out.putBoolean("sensitiveBlocked", DxPickupNotificationService.isSensitiveNotificationsBlocked(ctx))
                out.putInt("pendingCount", DxHubBridgeStorage.countPendingPickups(ctx))
            }
            METHOD_ACK -> {
                val ackSeq = extras?.getLong(KEY_SEQ, 0L) ?: arg?.toLongOrNull() ?: 0L
                DxHubBridgeStorage.ackPendingSyncQueue(ctx, ackSeq)
                out.putBoolean("ok", true)
            }
            METHOD_V2_STATUS -> {
                val st = DxHubBridgeStorage.readV2PackState(ctx)
                out.putBoolean("installed", st.installed)
                out.putBoolean("enabled", st.enabled)
                out.putString("packId", st.packId)
                out.putString("packName", st.packName)
                out.putString("packVersion", st.packVersion)
                out.putString("takeoverMode", st.takeoverMode)
                out.putString("sha256", st.sha256)
                out.putLong("sizeBytes", st.sizeBytes)
                out.putLong("importedAt", st.importedAt)
                out.putString("trippedReason", st.trippedReason)
                out.putLong("trippedAt", st.trippedAt)
                out.putLong("clearTripSeq", st.clearTripSeq)
                out.putString(KEY_JSON, st.toJson().toString())
            }
            METHOD_V2_REPORT_TRIP -> {
                val packId = extras?.getString("packId").orEmpty()
                val packName = extras?.getString("packName").orEmpty()
                val reason = extras?.getString("reason")
                    ?: "连续两次启动未稳定，已自动熔断并回退默认 DL-UI"
                val ts = extras?.getLong("ts", System.currentTimeMillis()) ?: System.currentTimeMillis()
                val ok = DxHubBridgeStorage.reportV2Trip(ctx, packId, packName, reason, ts)
                out.putBoolean("ok", ok)
            }
        }
        return out
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        val ctx = context ?: return null
        if (uri.lastPathSegment == PATH_V2_ACTIVE_ZIP) {
            val v2Zip = DxHubBridgeStorage.resolveV2ActiveZipFile(ctx)
            if (!v2Zip.isFile) return null
            return ParcelFileDescriptor.open(v2Zip, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val f = File(File(ctx.filesDir, "dx_hub_bridge"), "pending_sync.json")
        if (!f.isFile) return null
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String =
        if (uri.lastPathSegment == PATH_V2_ACTIVE_ZIP) "application/zip" else "application/json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
