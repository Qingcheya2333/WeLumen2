package com.example.dx.feature.profileId

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.MenuItem
import android.widget.EditText
import android.widget.Toast
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.DxLog

class ChatroomIdFeature : BaseDxFeature() {
    override val key = "chatroom_id"
    override val displayName = "群聊 ID 显示/复制"
    override val description = "在群资料页顶栏显示并一键复制群聊 ID（@chatroom）"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("chatroom-id.init-view")?.executable ?: return 0
        ctx.hooker.hook(key, "dx.chatroom-id.init-view", exec) { chain ->
            val res = chain.proceed()

            if (ctx.config.isFeatureEnabled("global_bg") && ctx.config.isChatroomInfoCardEnabled()) {
                return@hook res
            }
            val activity = chain.thisObject as? Activity ?: return@hook res
            val roomId = activity.intent?.getStringExtra("RoomInfo_Id")
                ?: activity.intent?.getStringExtra("Chat_User")
            if (!roomId.isNullOrBlank()) {

                ProfileUiHelper.attachCopyMenu(activity, 9803, "群ID", roomId, shortTitleOnly = true)
            }
            res
        }
        return 1
    }
}

class ProfileIdFeature : BaseDxFeature() {
    override val key = "profile_id"
    override val displayName = "联系人 ID 显示/复制"
    override val description = "在联系人资料页显示并复制微信号/wxid（自动跳过公众号）"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("profile-id.init-view")?.executable ?: return 0
        ctx.hooker.hook(key, "dx.profile-id.init-view", exec) { chain ->
            val res = chain.proceed()
            if (!ctx.config.isProfileShowCopy()) return@hook res

            if (ctx.config.isFeatureEnabled("global_bg") && ctx.config.isFriendProfileCardEnabled()) {
                return@hook res
            }
            val activity = chain.thisObject as? Activity ?: return@hook res
            val user = activity.intent?.getStringExtra("Contact_User")
            if (!user.isNullOrBlank() && !user.startsWith("gh_")) {
                ProfileUiHelper.attachCopyMenu(activity, 9804, "ID", user)
            }
            res
        }
        return 1
    }
}

class OpenInfoFeature : BaseDxFeature() {
    override val key = "open_info"
    override val displayName = "打开详情（+菜单）"
    override val description = "通过输入的 wxid / 群 ID 直接打开对应资料页"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("open-info.add-text-menu-4")?.executable
            ?: ctx.anchor("open-info.add-text-menu-3")?.executable
            ?: return 0
        ctx.hooker.hook(key, "dx.open-info.menu-observer", exec) { chain ->
            DxLog.d("OpenInfo", "addTextOptionMenu invoked on ${chain.thisObject?.javaClass?.simpleName}")
            chain.proceed()
        }
        return 1
    }

    companion object {
        fun showOpenProfileDialog(activity: Activity) {
            val input = EditText(activity).apply {
                hint = "输入 wxid 或 xxx@chatroom"
                setSingleLine(true)
            }
            AlertDialog.Builder(activity)
                .setTitle("DX · 打开资料页")
                .setView(input)
                .setPositiveButton("打开") { _, _ ->
                    val id = input.text?.toString()?.trim().orEmpty()
                    if (id.isBlank()) return@setPositiveButton
                    try {
                        val targetClass = if (id.endsWith("@chatroom")) {
                            "com.tencent.mm.chatroom.ui.ChatroomInfoUI"
                        } else {
                            "com.tencent.mm.plugin.profile.ui.ContactInfoUI"
                        }
                        val intent = Intent().setClassName(activity.packageName, targetClass)
                        if (id.endsWith("@chatroom")) {
                            intent.putExtra("RoomInfo_Id", id)
                        } else {
                            intent.putExtra("Contact_User", id)
                        }
                        activity.startActivity(intent)
                        DxLog.i("OpenInfo", "Opened profile for id=$id -> $targetClass")
                    } catch (t: Throwable) {
                        DxLog.e("OpenInfo", "Failed opening profile for $id: ${t.message}", t)
                        Toast.makeText(activity, "打开失败: ${t.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }
}

internal object ProfileUiHelper {
    fun attachCopyMenu(
        activity: Activity,
        menuId: Int,
        label: String,
        value: String,
        shortTitleOnly: Boolean = false
    ) {
        try {
            val listener = MenuItem.OnMenuItemClickListener {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("DX $label", value))
                Toast.makeText(activity, "已复制 $label: $value", Toast.LENGTH_SHORT).show()
                DxLog.i("ProfileId", "Copied $label=$value")
                true
            }
            val method = activity.javaClass.getMethod(
                "addTextOptionMenu",
                Int::class.javaPrimitiveType,
                String::class.java,
                MenuItem.OnMenuItemClickListener::class.java
            )
            val menuTitle = if (shortTitleOnly) label else "$label: ${value.take(12)}"
            method.invoke(activity, menuId, menuTitle, listener)
            DxLog.i("ProfileId", "Injected copy menu on ${activity.javaClass.simpleName}: $value (title=$menuTitle)")
        } catch (t: Throwable) {
            DxLog.w("ProfileId", "attachCopyMenu failed on ${activity.javaClass.simpleName}: ${t.message}")
        }
    }
}
