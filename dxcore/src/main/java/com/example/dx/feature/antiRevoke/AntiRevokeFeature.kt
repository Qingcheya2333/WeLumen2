package com.example.dx.feature.antiRevoke

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.DxLog
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class AntiRevokeFeature : BaseDxFeature() {
    override val key = "anti_revoke"
    override val displayName = "消息防撤回"
    override val description = "拦截对方撤回并保留原消息，在原气泡下方以点线 UI 徽标提示（去除原生系统灰字）"

    companion object {
        private const val TAG = "AntiRevoke"

        private val STRICT_REVOKE_TYPES = setOf(268445456, 285222674)
        private const val SYS_TIP_TYPE = 10000

        private val REVOKE_SUBTYPES = setOf(
            "revokemsg",
            "qy_revoke_msg",
            "clouddelmsg"
        )

        private val insertingGrayTip = ThreadLocal<Boolean>()

        private val inSelfRevokeNetScene = ThreadLocal<Boolean>()

        @Volatile
        private var lastSelfRevokeUptimeMs: Long = 0L

        @Volatile
        private var cachedMsgStorage: Any? = null

        private val handledKeys: MutableSet<String> = Collections.synchronizedSet(
            object : LinkedHashSet<String>() {
                override fun add(element: String): Boolean {
                    if (size >= 128) {
                        val it = iterator()
                        if (it.hasNext()) {
                            it.next()
                            it.remove()
                        }
                    }
                    return super.add(element)
                }
            }
        )

        val blockedCount = AtomicInteger(0)

        @Volatile
        var lastBlockedSummary: String = ""
            private set

        internal fun looksLikeRevokeContent(content: String?): Boolean {
            if (content.isNullOrBlank()) return false
            return content.contains("撤回了一条消息") ||
                content.contains("撤回了") ||
                content.contains("recalled a message", ignoreCase = true) ||
                content.contains("revokemsg", ignoreCase = true) ||
                content.contains("<invokeMessage", ignoreCase = true)
        }

        internal fun isSelfRevokeReplaceMsg(raw: String?): Boolean {
            if (raw.isNullOrBlank()) return false
            val plain = raw.replace(Regex("<[^>]+>"), "").trim()
            return plain.contains("你撤回了一条消息") ||
                plain.contains("你撤回了") ||
                plain.contains("重新编辑") ||
                plain.contains("You recalled", ignoreCase = true) ||
                plain.contains("re-edit", ignoreCase = true) ||
                raw.contains("reedit", ignoreCase = true)
        }

        internal fun sanitizeReplaceMsg(raw: String?): String {
            if (raw.isNullOrBlank()) return "对方尝试撤回了一条消息"

            val noTags = raw.replace(Regex("<[^>]+>"), "").trim()
            return noTags.ifBlank { "对方尝试撤回了一条消息" }
        }
    }

    override fun installHooks(ctx: FeatureContext): Int {
        var hooks = 0
        val u3Method = ctx.anchor("anti-revoke.storage-query-svr")?.executable as? Method
        val zbMethod = ctx.anchor("anti-revoke.storage-insert")?.executable as? Method

        ctx.anchor("anti-revoke.newxml-dispatch")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.newxml-j7", exec) { chain ->
                val subType = chain.args.getOrNull(0) as? String
                val values = chain.args.getOrNull(1) as? Map<*, *>
                if (isRevokeNewXml(subType, values)) {
                    val talker = values?.get(".sysmsg.revokemsg.session")?.toString()
                        ?: values?.get(".sysmsg.brand_username")?.toString()
                        ?: ""
                    val svrIdStr = values?.get(".sysmsg.revokemsg.newmsgid")?.toString()
                        ?: values?.get(".sysmsg.revoke_climsgid")?.toString()
                        ?: "0"
                    val svrId = svrIdStr.toLongOrNull() ?: 0L
                    val replaceMsg = values?.get(".sysmsg.revokemsg.replacemsg")?.toString()
                        ?: values?.get(".sysmsg.replacemsg")?.toString()

                    if (shouldAllowSelfRevoke(ctx, talker, svrId, replaceMsg, null, u3Method)) {
                        DxLog.i(TAG, "Allowed self-revoke via w41.u.j7 | talker=$talker | svrId=$svrId")
                        return@hook chain.proceed()
                    }

                    onRevokeBlocked(
                        ctx = ctx,
                        layer = "w41.u.j7($subType)",
                        talker = talker,
                        msgSvrId = svrId,
                        replaceMsg = replaceMsg,
                        u3Method = u3Method,
                        zbMethod = zbMethod
                    )
                    return@hook null
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("anti-revoke.do-revoke")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.do-revoke-c", exec) { chain ->
                val arg0 = chain.args.getOrNull(0)?.toString()
                val arg1 = (chain.args.getOrNull(1) as? Number)?.toLong() ?: 0L
                val arg3 = chain.args.getOrNull(3)?.toString()
                val arg4 = chain.args.getOrNull(4)?.toString()
                val arg5 = chain.args.getOrNull(5)?.toString()

                val talker = listOfNotNull(arg4, arg0, arg3, arg5)
                    .firstOrNull { isLikelyTalker(it) }
                    .orEmpty()
                val replaceMsg = listOfNotNull(arg0, arg3, arg4, arg5)
                    .firstOrNull { looksLikeRevokeContent(it) || (it.isNotBlank() && !isLikelyTalker(it) && !it.startsWith("<")) }

                if (shouldAllowSelfRevoke(ctx, talker, arg1, replaceMsg, null, u3Method)) {
                    DxLog.i(TAG, "Allowed self-revoke via w41.u.c | talker=$talker | svrId=$arg1")
                    return@hook chain.proceed()
                }

                onRevokeBlocked(
                    ctx = ctx,
                    layer = "w41.u.c",
                    talker = talker,
                    msgSvrId = arg1,
                    replaceMsg = replaceMsg,
                    u3Method = u3Method,
                    zbMethod = zbMethod
                )
                null
            }
            hooks++
        }

        ctx.anchor("anti-revoke.biz-revoke")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.biz-c0", exec) { chain ->
                val values = chain.args.getOrNull(1) as? Map<*, *>
                if (values != null && (values.containsKey(".sysmsg.replacemsg") || values.containsKey(".sysmsg.revoke_climsgid"))) {
                    val talker = values[".sysmsg.brand_username"]?.toString().orEmpty()
                    val svrId = values[".sysmsg.revoke_climsgid"]?.toString()?.toLongOrNull() ?: 0L
                    val replaceMsg = values[".sysmsg.replacemsg"]?.toString()
                    if (shouldAllowSelfRevoke(ctx, talker, svrId, replaceMsg, null, u3Method)) {
                        DxLog.i(TAG, "Allowed self-revoke via w41.c0.a | talker=$talker | svrId=$svrId")
                        return@hook chain.proceed()
                    }
                    onRevokeBlocked(
                        ctx = ctx,
                        layer = "w41.c0.a",
                        talker = talker,
                        msgSvrId = svrId,
                        replaceMsg = replaceMsg,
                        u3Method = u3Method,
                        zbMethod = zbMethod
                    )
                    return@hook null
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("anti-revoke.storage-update-id")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.g9-sd", exec) { chain ->
                chain.thisObject?.let { cachedMsgStorage = it }
                val msgId = (chain.args.getOrNull(0) as? Number)?.toLong() ?: 0L
                val msg = chain.args.getOrNull(1)
                if (shouldBlockStorageUpdate(ctx, msg, u3Method)) {
                    val talker = readMsgTalker(msg).orEmpty()
                    val svrId = readMsgSvrId(msg) ?: msgId
                    val content = readMsgContent(msg)
                    onRevokeBlocked(
                        ctx = ctx,
                        layer = "g9.Sd",
                        talker = talker,
                        msgSvrId = svrId,
                        replaceMsg = content,
                        u3Method = u3Method,
                        zbMethod = zbMethod
                    )
                    return@hook 1
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("anti-revoke.storage-update-svr")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.g9-je", exec) { chain ->
                chain.thisObject?.let { cachedMsgStorage = it }
                val svrId = (chain.args.getOrNull(0) as? Number)?.toLong() ?: 0L
                val msg = chain.args.getOrNull(1)
                if (shouldBlockStorageUpdate(ctx, msg, u3Method)) {
                    val talker = readMsgTalker(msg).orEmpty()
                    val content = readMsgContent(msg)
                    onRevokeBlocked(
                        ctx = ctx,
                        layer = "g9.je",
                        talker = talker,
                        msgSvrId = svrId,
                        replaceMsg = content,
                        u3Method = u3Method,
                        zbMethod = zbMethod
                    )
                    return@hook null
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("anti-revoke.storage-insert")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.g9-zb", exec) { chain ->
                chain.thisObject?.let { cachedMsgStorage = it }
                if (insertingGrayTip.get() == true) {
                    return@hook chain.proceed()
                }
                val msg = chain.args.getOrNull(0)
                val type = readMsgType(msg) ?: -1
                val content = readMsgContent(msg)
                val isRevokeInsert = (type in STRICT_REVOKE_TYPES) ||
                    (type == SYS_TIP_TYPE && looksLikeRevokeContent(content))
                if (isRevokeInsert) {
                    val talker = readMsgTalker(msg).orEmpty()
                    val svrId = readMsgSvrId(msg) ?: 0L
                    if (shouldAllowSelfRevoke(ctx, talker, svrId, content, msg, u3Method)) {
                        DxLog.i(TAG, "Allowed self-revoke insert via g9.Zb | talker=$talker | svrId=$svrId")
                        return@hook chain.proceed()
                    }
                    onRevokeBlocked(
                        ctx = ctx,
                        layer = "g9.Zb(type=$type)",
                        talker = talker,
                        msgSvrId = svrId,
                        replaceMsg = content,
                        u3Method = u3Method,
                        zbMethod = zbMethod
                    )
                    return@hook 0L
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("anti-revoke.self-revoke")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.self-d1", exec) { chain ->
                if (ctx.config.isAntiRevokeBlockSelfEnabled()) {

                    val dispatched = dispatchNetSceneEndSuccess(chain.thisObject)
                    DxLog.i(
                        TAG,
                        "BLOCKED self-revoke NetSceneRevokeMsg.onGYNetEnd (callbackDispatched=$dispatched)"
                    )
                    showToast(ctx.appContext, "DX 已拦截自己的撤回操作")
                    return@hook null
                }

                lastSelfRevokeUptimeMs = SystemClock.uptimeMillis()
                inSelfRevokeNetScene.set(true)
                try {
                    chain.proceed()
                } finally {
                    inSelfRevokeNetScene.set(false)
                }
            }
            hooks++
        }

        AntiRevokeBadgeEngine.ensureLoaded(ctx.appContext)
        ctx.anchor("avatar-time.bind-post")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.badge-bind-post", exec) { chain ->
                val result = chain.proceed()
                val holder = chain.args.getOrNull(0)
                val msg = chain.args.getOrNull(3)
                AntiRevokeBadgeEngine.onRowBound(ctx.appContext, holder, msg)
                result
            }
            hooks++
        }
        ctx.anchor("avatar-time.bind-avatar")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.anti-revoke.badge-bind-avatar", exec) { chain ->
                val result = chain.proceed()
                val holder = chain.args.getOrNull(0)
                val msg = chain.args.getOrNull(3)
                AntiRevokeBadgeEngine.onRowBound(ctx.appContext, holder, msg)
                result
            }
            hooks++
        }

        return hooks
    }

    override fun revert(ctx: FeatureContext) {
        super.revert(ctx)
        AntiRevokeBadgeEngine.clearAllLiveBadges()
    }

    private fun isRevokeNewXml(subType: String?, values: Map<*, *>?): Boolean {
        val st = subType?.lowercase()
        if (st != null && (st in REVOKE_SUBTYPES || st.contains("revokemsg"))) return true
        if (values != null) {
            for (k in values.keys) {
                val ks = k?.toString()?.lowercase() ?: continue
                if (ks.contains(".revokemsg.") || ks == ".sysmsg.revoke_climsgid") {
                    return true
                }
            }
        }
        return false
    }

    private fun isLikelyTalker(s: String): Boolean {
        if (s.isBlank() || s.length > 80 || s.contains(" ") || s.contains("<")) return false
        return s.endsWith("@chatroom") ||
            s.endsWith("@openim") ||
            s.startsWith("wxid_") ||
            s.matches(Regex("^[a-zA-Z][a-zA-Z0-9_\\-]{4,35}$"))
    }

    private fun isSelfSentMsg(msg: Any?): Boolean {
        if (msg == null) return false
        val fieldVal = readIntField(msg, "field_isSend")
        if (fieldVal == 1) return true
        val methodVal = readIntMethod(msg, "A0")
        return methodVal == 1
    }

    private fun isOriginalMsgSelfSent(
        classLoader: ClassLoader,
        u3Method: Method?,
        talker: String,
        msgSvrId: Long
    ): Boolean {
        if (talker.isBlank() || msgSvrId <= 0L) return false
        return try {
            val storage = resolveMsgStorage(classLoader) ?: return false
            val query = u3Method ?: storage.javaClass.getDeclaredMethod(
                "U3",
                String::class.java,
                Long::class.javaPrimitiveType
            )
            query.isAccessible = true
            val origMsg = query.invoke(storage, talker, msgSvrId)
            isSelfSentMsg(origMsg)
        } catch (_: Throwable) {
            false
        }
    }

    private fun shouldAllowSelfRevoke(
        ctx: FeatureContext,
        talker: String,
        msgSvrId: Long,
        replaceMsg: String?,
        msg: Any?,
        u3Method: Method?
    ): Boolean {
        if (ctx.config.isAntiRevokeBlockSelfEnabled()) return false
        if (inSelfRevokeNetScene.get() == true) return true
        if (isSelfRevokeReplaceMsg(replaceMsg)) return true
        if (isSelfSentMsg(msg)) return true
        if (isOriginalMsgSelfSent(ctx.classLoader, u3Method, talker, msgSvrId)) return true

        val sinceSelf = SystemClock.uptimeMillis() - lastSelfRevokeUptimeMs
        if (lastSelfRevokeUptimeMs > 0L && sinceSelf in 0L..3000L && replaceMsg.isNullOrBlank()) {
            return true
        }
        return false
    }

    private fun shouldBlockStorageUpdate(ctx: FeatureContext, msg: Any?, u3Method: Method?): Boolean {
        if (msg == null) return false
        if (insertingGrayTip.get() == true) return false
        val type = readMsgType(msg) ?: return false
        val content = readMsgContent(msg)
        val isRevokePayload = (type in STRICT_REVOKE_TYPES) ||
            (type == SYS_TIP_TYPE && looksLikeRevokeContent(content))
        if (!isRevokePayload) return false

        val talker = readMsgTalker(msg).orEmpty()
        val svrId = readMsgSvrId(msg) ?: 0L
        if (shouldAllowSelfRevoke(ctx, talker, svrId, content, msg, u3Method)) {
            DxLog.d(TAG, "Allowing self-revoke storage update (blockSelf=false, talker=$talker)")
            return false
        }
        return true
    }

    private fun readMsgType(msg: Any?): Int? {
        if (msg == null) return null
        return readIntField(msg, "field_type") ?: readIntMethod(msg, "getType")
    }

    private fun readMsgContent(msg: Any?): String? {
        if (msg == null) return null
        return readStringField(msg, "field_content") ?: readStringMethod(msg, "j")
    }

    private fun readMsgTalker(msg: Any?): String? {
        if (msg == null) return null
        return readStringField(msg, "field_talker") ?: readStringMethod(msg, "O0")
    }

    private fun readMsgSvrId(msg: Any?): Long? {
        if (msg == null) return null
        return readLongField(msg, "field_msgSvrId") ?: readLongMethod(msg, "G0")
    }

    private fun readStringField(target: Any, name: String): String? {
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val f = cls.getDeclaredField(name)
                f.isAccessible = true
                return f.get(target) as? String
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun readLongField(target: Any, name: String): Long? {
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val f = cls.getDeclaredField(name)
                f.isAccessible = true
                return (f.get(target) as? Number)?.toLong()
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun readIntField(target: Any, name: String): Int? {
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val f = cls.getDeclaredField(name)
                f.isAccessible = true
                return (f.get(target) as? Number)?.toInt()
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun onRevokeBlocked(
        ctx: FeatureContext,
        layer: String,
        talker: String,
        msgSvrId: Long,
        replaceMsg: String?,
        u3Method: Method?,
        zbMethod: Method?
    ) {
        val cleanTip = sanitizeReplaceMsg(replaceMsg)
        val dedupKey = if (msgSvrId != 0L) "$talker:$msgSvrId" else "$talker:${cleanTip.hashCode()}:${System.currentTimeMillis() / 3000}"
        val isFirst = handledKeys.add(dedupKey)

        val count = if (isFirst) blockedCount.incrementAndGet() else blockedCount.get()
        lastBlockedSummary = "[$layer] $cleanTip"
        DxLog.i(
            TAG,
            "BLOCKED #$count via $layer | talker=$talker | svrId=$msgSvrId | tip=$cleanTip | first=$isFirst"
        )
        if (!isFirst) return

        var origMsgId = 0L
        var origCreateTime = 0L
        var origIsSelf = isSelfRevokeReplaceMsg(replaceMsg)
        if (talker.isNotBlank() && msgSvrId > 0L) {
            try {
                val storage = resolveMsgStorage(ctx.classLoader)
                if (storage != null) {
                    val query = u3Method ?: storage.javaClass.getDeclaredMethod(
                        "U3",
                        String::class.java,
                        Long::class.javaPrimitiveType
                    )
                    query.isAccessible = true
                    val origMsg = query.invoke(storage, talker, msgSvrId)
                    origMsgId = readLongMethod(origMsg, "getMsgId")
                        ?: origMsg?.let { readLongField(it, "field_msgId") }
                        ?: 0L
                    origCreateTime = readLongMethod(origMsg, "getCreateTime")
                        ?: origMsg?.let { readLongField(it, "field_createTime") }
                        ?: 0L
                    if (!origIsSelf && isSelfSentMsg(origMsg)) {
                        origIsSelf = true
                    }
                }
            } catch (_: Throwable) {
            }
        }
        AntiRevokeBadgeEngine.recordInterceptedRevoke(
            context = ctx.appContext,
            talker = talker,
            msgId = origMsgId,
            msgSvrId = msgSvrId,
            createTime = origCreateTime,
            isSelf = origIsSelf
        )
        showToast(
            ctx.appContext,
            if (origIsSelf) "DX 已保留自己撤回的消息" else "DX 已保留对方撤回的消息"
        )
    }

    internal fun dispatchNetSceneEndSuccess(scene: Any?): Boolean {
        if (scene == null) return false
        return try {

            if (tryInvokeSceneCallback(scene, requireExactName = true)) return true

            tryInvokeSceneCallback(scene, requireExactName = false)
        } catch (t: Throwable) {
            DxLog.w(TAG, "Failed dispatching IOnSceneEnd callback on blocked self-revoke: ${t.message}", t)
            false
        }
    }

    private fun tryInvokeSceneCallback(scene: Any, requireExactName: Boolean): Boolean {
        var cls: Class<*>? = scene.javaClass
        while (cls != null && cls != Any::class.java) {
            for (f in cls.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                val fType = f.type
                if (fType.isPrimitive || fType == String::class.java || fType.isArray) continue
                if (!requireExactName && !fType.isInterface && !fType.name.startsWith("com.tencent.mm.modelbase.")) {
                    continue
                }
                val cb = try {
                    f.isAccessible = true
                    f.get(scene)
                } catch (_: Throwable) {
                    null
                } ?: continue
                if (cb === scene) continue
                val m = findOnSceneEndMethod(fType, cb.javaClass, scene, requireExactName) ?: continue
                try {
                    m.isAccessible = true
                    m.invoke(cb, 0, 0, "", scene)
                    return true
                } catch (t: Throwable) {
                    DxLog.w(TAG, "IOnSceneEnd invoke failed on ${cb.javaClass.name}#${m.name}: ${t.message}", t)
                }
            }
            cls = cls.superclass
        }
        return false
    }

    private fun findOnSceneEndMethod(
        declaredType: Class<*>,
        runtimeClass: Class<*>,
        scene: Any,
        requireExactName: Boolean
    ): Method? {
        fun matches(m: Method, allowObjectParam: Boolean): Boolean {
            if (java.lang.reflect.Modifier.isStatic(m.modifiers)) return false
            if (m.returnType != Void.TYPE) return false
            if (requireExactName && m.name != "onSceneEnd") return false
            val p = m.parameterTypes
            if (p.size != 4) return false
            if (p[0] != Int::class.javaPrimitiveType) return false
            if (p[1] != Int::class.javaPrimitiveType) return false
            if (p[2] != String::class.java) return false
            if (!allowObjectParam && p[3] == Any::class.java) return false
            return p[3].isInstance(scene)
        }

        fun searchClass(start: Class<*>, allowObjectParam: Boolean): Method? {
            for (m in start.methods) {
                if (matches(m, allowObjectParam)) return m
            }
            var c: Class<*>? = start
            while (c != null && c != Any::class.java) {
                for (m in c.declaredMethods) {
                    if (matches(m, allowObjectParam)) return m
                }
                c = c.superclass
            }
            return null
        }

        return searchClass(declaredType, allowObjectParam = false)
            ?: searchClass(runtimeClass, allowObjectParam = false)
            ?: if (requireExactName) {
                searchClass(declaredType, allowObjectParam = true)
                    ?: searchClass(runtimeClass, allowObjectParam = true)
            } else {
                null
            }
    }

    private fun insertGrayTipAsync(
        classLoader: ClassLoader,
        talker: String,
        msgSvrId: Long,
        tipContent: String,
        u3Method: Method?,
        zbMethod: Method?
    ) {
        try {
            val storage = resolveMsgStorage(classLoader)
            if (storage == null) {
                DxLog.w(TAG, "Gray tip skipped: MsgInfoStorage instance not yet available")
                return
            }

            var createTime = System.currentTimeMillis()
            if (msgSvrId > 0L) {
                try {
                    val query = u3Method ?: storage.javaClass.getDeclaredMethod(
                        "U3",
                        String::class.java,
                        Long::class.javaPrimitiveType
                    )
                    query.isAccessible = true
                    val origMsg = query.invoke(storage, talker, msgSvrId)
                    val origTs = readLongMethod(origMsg, "getCreateTime")
                    if (origTs != null && origTs > 0L) {
                        createTime = origTs + 1L
                    }
                } catch (t: Throwable) {
                    DxLog.d(TAG, "Original msg lookup for gray tip timestamp failed: ${t.message}")
                }
            }

            val f9Cls = Class.forName("com.tencent.mm.storage.f9", false, classLoader)
            val tipMsg = f9Cls.getDeclaredConstructor().newInstance()
            invokeMethod(tipMsg, "t1", arrayOf(String::class.java), arrayOf(talker))
            invokeMethod(tipMsg, "setType", arrayOf(Int::class.javaPrimitiveType!!), arrayOf(SYS_TIP_TYPE))
            invokeMethod(tipMsg, "d1", arrayOf(Long::class.javaPrimitiveType!!), arrayOf(createTime))
            invokeMethod(tipMsg, "s1", arrayOf(Int::class.javaPrimitiveType!!), arrayOf(4))
            invokeMethod(tipMsg, "j1", arrayOf(Int::class.javaPrimitiveType!!), arrayOf(0))
            invokeMethod(tipMsg, "a1", arrayOf(String::class.java), arrayOf(tipContent))

            val insert = zbMethod ?: storage.javaClass.getDeclaredMethod("Zb", f9Cls)
            insert.isAccessible = true

            insertingGrayTip.set(true)
            try {
                val insertedId = insert.invoke(storage, tipMsg)
                DxLog.i(TAG, "Inserted native gray tip id=$insertedId talker=$talker ts=$createTime text=$tipContent")
            } finally {
                insertingGrayTip.set(false)
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Gray tip insertion failed (original message still preserved!): ${t.message}", t)
        }
    }

    private fun resolveMsgStorage(classLoader: ClassLoader): Any? {
        cachedMsgStorage?.let { return it }

        return try {
            val i9Cls = Class.forName("w41.i9", false, classLoader)
            val bMethod = i9Cls.getDeclaredMethod("b").apply { isAccessible = true }
            val fObj = bMethod.invoke(null) ?: return null
            val vMethod = fObj.javaClass.getDeclaredMethod("v").apply { isAccessible = true }
            val storage = vMethod.invoke(fObj)
            if (storage != null) {
                cachedMsgStorage = storage
            }
            storage
        } catch (t: Throwable) {
            DxLog.d(TAG, "w41.i9.b().v() lookup failed: ${t.message}")
            null
        }
    }

    private fun invokeMethod(target: Any, name: String, paramTypes: Array<Class<*>>, args: Array<Any?>) {
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val m = cls.getDeclaredMethod(name, *paramTypes)
                m.isAccessible = true
                m.invoke(target, *args)
                return
            } catch (_: NoSuchMethodException) {
                cls = cls.superclass
            }
        }
        throw NoSuchMethodException("${target.javaClass.name}#$name")
    }

    private fun readIntMethod(target: Any?, name: String): Int? {
        if (target == null) return null
        return (invokeNoArg(target, name) as? Number)?.toInt()
    }

    private fun readLongMethod(target: Any?, name: String): Long? {
        if (target == null) return null
        return (invokeNoArg(target, name) as? Number)?.toLong()
    }

    private fun readStringMethod(target: Any?, name: String): String? {
        if (target == null) return null
        return invokeNoArg(target, name) as? String
    }

    private fun invokeNoArg(target: Any, name: String): Any? {
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val m = cls.getDeclaredMethod(name)
                m.isAccessible = true
                return m.invoke(target)
            } catch (_: NoSuchMethodException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun showToast(context: Context, text: String) {
        try {
            Handler(Looper.getMainLooper()).post {
                try {
                    Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }
}
