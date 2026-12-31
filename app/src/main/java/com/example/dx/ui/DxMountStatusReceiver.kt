package com.example.dx.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.dx.infra.DxConstants
import org.json.JSONObject
import java.io.File

class DxMountStatusReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_MOUNT_STATUS = DxConstants.ACTION_MOUNT_STATUS
        const val EXTRA_PAYLOAD_JSON = DxConstants.EXTRA_PAYLOAD_JSON
        private const val LEGACY_EXTRA_PAYLOAD_JSON = "payload_json"
        const val STATUS_FILE_NAME = "last_mount_status.json"
        private const val MAX_PAYLOAD_BYTES = 65536

        fun statusFile(context: Context): File = File(context.filesDir, STATUS_FILE_NAME)
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null || intent?.action != ACTION_MOUNT_STATUS) return
        val raw = intent.getStringExtra(EXTRA_PAYLOAD_JSON)
            ?: intent.getStringExtra(LEGACY_EXTRA_PAYLOAD_JSON)
            ?: return
        if (raw.length > MAX_PAYLOAD_BYTES) return
        try {
            val obj = JSONObject(raw)
            if (!DxConstants.isHostPackage(obj.optString("pkg"))) return
            if (obj.optString("moduleVersion").isBlank()) return
            statusFile(context).writeText(obj.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }
}
