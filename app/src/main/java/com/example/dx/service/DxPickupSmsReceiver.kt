package com.example.dx.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

class DxPickupSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!DxPickupSmsHelper.isUserEnabled(ctx)) return
        try {
            val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
            if (msgs.isEmpty()) return
            val bySender = LinkedHashMap<String, StringBuilder>()
            for (m in msgs) {
                val sender = m.displayOriginatingAddress ?: m.originatingAddress ?: ""
                val body = m.displayMessageBody ?: m.messageBody ?: ""
                if (body.isEmpty()) continue
                bySender.getOrPut(sender) { StringBuilder() }.append(body)
            }
            for ((sender, sb) in bySender) {
                val fullBody = sb.toString().trim()
                if (fullBody.isEmpty()) continue
                val parsed = DxHubBridgeStorage.parsePickupText(fullBody, titleHint = sender) ?: continue
                DxHubBridgeStorage.mergePickupCode(ctx, parsed, source = "sms")
            }
        } catch (_: Throwable) {
        }
    }
}
