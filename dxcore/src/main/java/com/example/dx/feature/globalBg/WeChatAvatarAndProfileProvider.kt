package com.example.dx.feature.globalBg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.Xml
import com.example.dx.infra.DxLog
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileInputStream
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.security.MessageDigest
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

internal object WeChatAvatarAndProfileProvider {
    private const val TAG = "WeChatRealData"

    @Volatile private var cachedNickname: String? = null
    @Volatile private var cachedUsername: String? = null
    @Volatile private var cachedWechatAlias: String? = null
    @Volatile private var lastAliasProbeMs: Long = 0L
    @Volatile private var cachedConfigStorageObj: Any? = null
    @Volatile private var cachedConfigStorageGet: Method? = null
    @Volatile private var cachedAvatar: Bitmap? = null
    @Volatile private var cachedAvatarPath: String? = null
    @Volatile private var cachedAvatarMtime: Long = 0L
    @Volatile private var lastAvatarScanMs: Long = 0L
    @Volatile private var lastMeAvatarDrawableId: Int = 0
    @Volatile private var avatarAsyncRunning: Boolean = false

    private val avatarListeners = CopyOnWriteArrayList<(Bitmap) -> Unit>()

    internal fun currentCachedUsername(): String? = cachedUsername

    fun registerAvatarListener(listener: (Bitmap) -> Unit) {
        if (!avatarListeners.contains(listener)) {
            avatarListeners.add(listener)
        }
        val current = cachedAvatar
        if (isValidAvatarBitmap(current)) {
            WeChatRealDataProvider.mainHandler.post {
                try {
                    if (current != null && !current.isRecycled) {
                        listener(current)
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun unregisterAvatarListener(listener: (Bitmap) -> Unit) {
        avatarListeners.remove(listener)
    }

    private fun notifyAvatarListeners(bmp: Bitmap) {
        if (!isValidAvatarBitmap(bmp) || avatarListeners.isEmpty()) return
        WeChatRealDataProvider.mainHandler.post {
            if (bmp.isRecycled) return@post
            for (listener in avatarListeners) {
                try {
                    listener(bmp)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun isValidAvatarBitmap(bmp: Bitmap?): Boolean {
        if (bmp == null || bmp.isRecycled || bmp.width < 24 || bmp.height < 24) return false
        return try {
            val w = bmp.width
            val h = bmp.height
            var nonTransparent = 0
            var firstOpaque = 0
            var hasColorVariance = false
            val steps = 5
            for (yi in 1..steps) {
                val y = ((h * yi) / (steps + 1)).coerceIn(0, h - 1)
                for (xi in 1..steps) {
                    val x = ((w * xi) / (steps + 1)).coerceIn(0, w - 1)
                    val px = bmp.getPixel(x, y)
                    val a = (px ushr 24) and 0xFF
                    if (a >= 24) {
                        nonTransparent++
                        if (firstOpaque == 0) {
                            firstOpaque = px
                        } else if (px != firstOpaque) {
                            hasColorVariance = true
                        }
                    }
                }
            }
            nonTransparent >= 4 && hasColorVariance
        } catch (_: Throwable) {

            true
        }
    }

    fun updateSelfAvatarBitmap(bitmap: Bitmap?) {
        if (!isValidAvatarBitmap(bitmap)) return
        val safeBmp = bitmap!!
        if (cachedAvatar !== safeBmp) {
            cachedAvatar = safeBmp
            notifyAvatarListeners(safeBmp)
        }
    }

    fun updateWechatAlias(rawAlias: String?) {
        val cleaned = normalizeWechatIdText(rawAlias)
        if (cleaned.isEmpty()) return
        val existing = cachedWechatAlias
        if (!existing.isNullOrBlank() && !existing.startsWith("wxid_", ignoreCase = true) &&
            cleaned.startsWith("wxid_", ignoreCase = true)
        ) {
            return
        }
        if (cleaned != existing) {
            cachedWechatAlias = cleaned
        }
    }

    internal fun normalizeWechatIdText(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val trimmed = raw.replace('\u00A0', ' ').trim()
        val stripped = trimmed
            .removePrefix("微信号：")
            .removePrefix("微信号:")
            .removePrefix("WeChat ID：")
            .removePrefix("WeChat ID:")
            .removePrefix("wechat id:")
            .removePrefix("ID：")
            .removePrefix("ID:")
            .trim()
        if (stripped.isEmpty() || stripped == "未设置" || stripped == "查看个人资料" || stripped.length > 64) {
            return ""
        }
        return stripped
    }

    fun getDisplayWechatId(ctx: Context? = null): String {
        val curAlias = cachedWechatAlias?.trim().orEmpty()
        if (curAlias.isNotEmpty() && !curAlias.startsWith("wxid_", ignoreCase = true)) {
            return curAlias
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastAliasProbeMs >= 5_000L) {
            lastAliasProbeMs = now

            if (cachedUsername.isNullOrBlank() && ctx != null) {
                readProfile(ctx)
            }

            tryReadAliasFromConfigStorage()?.let { resolved ->
                updateWechatAlias(resolved)
            }

            val afterStorage = cachedWechatAlias?.trim().orEmpty()
            if (afterStorage.isEmpty() || afterStorage.startsWith("wxid_", ignoreCase = true)) {
                val selfUser = cachedUsername?.trim().orEmpty()
                if (selfUser.isNotEmpty()) {
                    try {
                        val dbAlias = WeChatRealDataProvider.resolveContactDisplayMap(listOf(selfUser))[selfUser]?.alias
                        updateWechatAlias(dbAlias)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        val finalAlias = cachedWechatAlias?.trim().orEmpty()
        if (finalAlias.isNotEmpty() && !finalAlias.startsWith("wxid_", ignoreCase = true)) {
            return finalAlias
        }
        return finalAlias.ifBlank { cachedUsername.orEmpty() }
    }

    fun updateFromMeTab(nickname: String?, avatarDrawable: Drawable?, wechatAlias: String? = null) {
        if (!nickname.isNullOrBlank() && nickname != cachedNickname) {
            cachedNickname = nickname.trim()
        }
        if (!wechatAlias.isNullOrBlank()) {
            updateWechatAlias(wechatAlias)
        }
        if (avatarDrawable != null) {
            val dId = System.identityHashCode(avatarDrawable)
            if (dId != lastMeAvatarDrawableId || !isValidAvatarBitmap(cachedAvatar)) {
                drawableToBitmap(avatarDrawable)?.let { bmp ->
                    if (isValidAvatarBitmap(bmp)) {
                        lastMeAvatarDrawableId = dId
                        updateSelfAvatarBitmap(bmp)
                    }
                }
            }
        }
    }

    fun loadSelfAvatarBitmap(context: Context): Bitmap? {
        val appCtx = context.applicationContext ?: context

        val cur = cachedAvatar
        if (isValidAvatarBitmap(cur)) return cur

        var xmlAvatarPath: String? = null
        try {
            val dataDir = appCtx.applicationInfo?.dataDir
            if (!dataDir.isNullOrBlank()) {
                val xmlFile = File(dataDir, "shared_prefs/com.tencent.mm_preferences.xml")
                if (xmlFile.isFile && xmlFile.canRead()) {
                    val parsed = parsePrefsXmlStrings(
                        xmlFile,
                        setOf("last_login_nick_name", "login_weixin_username", "login_user_name", "last_avatar_path")
                    )
                    if (cachedNickname.isNullOrBlank()) {
                        parsed["last_login_nick_name"]?.trim()?.takeIf { it.isNotEmpty() }?.let { cachedNickname = it }
                    }
                    if (cachedUsername.isNullOrBlank()) {
                        (parsed["login_weixin_username"]?.trim()?.takeIf { it.isNotEmpty() }
                            ?: parsed["login_user_name"]?.trim()?.takeIf { it.isNotEmpty() })
                            ?.let { cachedUsername = it }
                    }
                    xmlAvatarPath = parsed["last_avatar_path"]?.trim()?.takeIf { it.isNotEmpty() }
                }
            }
        } catch (_: Throwable) {
        }

        if (cachedUsername.isNullOrBlank() || xmlAvatarPath == null) {
            try {
                val prefs = appCtx.getSharedPreferences("com.tencent.mm_preferences", Context.MODE_PRIVATE)
                if (cachedUsername.isNullOrBlank()) {
                    (prefs.getString("login_weixin_username", null)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: prefs.getString("login_user_name", null)?.trim()?.takeIf { it.isNotEmpty() })
                        ?.let { cachedUsername = it }
                }
                if (xmlAvatarPath == null) {
                    xmlAvatarPath = prefs.getString("last_avatar_path", null)?.trim()?.takeIf { it.isNotEmpty() }
                }
            } catch (_: Throwable) {
            }
        }

        if (cachedUsername.isNullOrBlank()) {
            tryReadUsernameFromConfigStorageLogic()?.let { cachedUsername = it }
        }

        if (!xmlAvatarPath.isNullOrBlank() && tryDecodeAvatarFile(File(xmlAvatarPath))) {
            return cachedAvatar
        }

        if (tryLoadAvatarFromMicroMsgDir(appCtx, cachedUsername)) {
            return cachedAvatar
        }

        if (tryLoadAvatarFromUinAvatarDir(appCtx, cachedUsername)) {
            return cachedAvatar
        }

        if (tryLoadAvatarFromWeChatStorageReflection(appCtx, cachedUsername)) {
            return cachedAvatar
        }

        return cachedAvatar?.takeIf { isValidAvatarBitmap(it) }
    }

    fun loadSelfAvatarBitmapAsync(context: Context) {
        if (isValidAvatarBitmap(cachedAvatar) || avatarAsyncRunning) return
        val appCtx = context.applicationContext ?: context
        avatarAsyncRunning = true
        WeChatRealDataProvider.ioPool.execute {
            try {
                loadSelfAvatarBitmap(appCtx)
            } catch (_: Throwable) {
            } finally {
                avatarAsyncRunning = false
            }
        }
    }

    fun getGreeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (h) {
            in 0..4 -> "夜深了"
            in 5..8 -> "早上好"
            in 9..11 -> "上午好"
            in 12..13 -> "中午好"
            in 14..17 -> "下午好"
            in 18..21 -> "晚上好"
            else -> "夜深了"
        }
    }

    fun readProfile(ctx: Context): WeChatRealDataProvider.ProfileSnapshot {
        val appCtx = ctx.applicationContext ?: ctx
        val now = SystemClock.elapsedRealtime()
        val shouldRefresh = cachedAvatar == null || cachedNickname.isNullOrBlank() || (now - lastAvatarScanMs > 15_000L)

        if (shouldRefresh) {
            lastAvatarScanMs = now
            var xmlNick: String? = null
            var xmlUser: String? = null
            var xmlAvatarPath: String? = null

            try {
                val dataDir = appCtx.applicationInfo?.dataDir
                if (!dataDir.isNullOrBlank()) {
                    val xmlFile = File(dataDir, "shared_prefs/com.tencent.mm_preferences.xml")
                    if (xmlFile.isFile && xmlFile.canRead()) {
                        val parsed = parsePrefsXmlStrings(
                            xmlFile,
                            setOf("last_login_nick_name", "login_weixin_username", "login_user_name", "last_avatar_path")
                        )
                        xmlNick = parsed["last_login_nick_name"]?.trim()?.takeIf { it.isNotEmpty() }
                        xmlUser = parsed["login_weixin_username"]?.trim()?.takeIf { it.isNotEmpty() }
                            ?: parsed["login_user_name"]?.trim()?.takeIf { it.isNotEmpty() }
                        xmlAvatarPath = parsed["last_avatar_path"]?.trim()?.takeIf { it.isNotEmpty() }
                    }
                }
            } catch (t: Throwable) {
                DxLog.d(TAG, "readProfile direct xml failed: ${t.message}")
            }

            try {
                val prefs = appCtx.getSharedPreferences("com.tencent.mm_preferences", Context.MODE_PRIVATE)
                if (xmlNick == null) {
                    xmlNick = prefs.getString("last_login_nick_name", null)?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (xmlUser == null) {
                    xmlUser = prefs.getString("login_weixin_username", null)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: prefs.getString("login_user_name", null)?.trim()?.takeIf { it.isNotEmpty() }
                }
                if (xmlAvatarPath == null) {
                    xmlAvatarPath = prefs.getString("last_avatar_path", null)?.trim()?.takeIf { it.isNotEmpty() }
                }
            } catch (t: Throwable) {
                DxLog.d(TAG, "readProfile prefs failed: ${t.message}")
            }

            if (xmlNick != null) cachedNickname = xmlNick
            if (xmlUser != null) cachedUsername = xmlUser

            if (xmlAvatarPath != null) {
                tryDecodeAvatarFile(File(xmlAvatarPath))
            }

            if (!isValidAvatarBitmap(cachedAvatar)) {
                loadSelfAvatarBitmap(appCtx)
            }
        }

        if (cachedNickname.isNullOrBlank()) {
            tryReadNickFromConfigStorageLogic()?.let { cachedNickname = it }
        }

        return WeChatRealDataProvider.ProfileSnapshot(
            nickname = cachedNickname?.takeIf { it.isNotBlank() } ?: "微信用户",
            username = cachedUsername.orEmpty(),
            avatarBitmap = cachedAvatar?.takeIf { isValidAvatarBitmap(it) }
        )
    }

    private fun parsePrefsXmlStrings(xmlFile: File, wantedKeys: Set<String>): Map<String, String> {
        val out = HashMap<String, String>(wantedKeys.size)
        FileInputStream(xmlFile).use { fis ->
            val parser = Xml.newPullParser()
            parser.setInput(fis, "UTF-8")
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "string") {
                    val key = parser.getAttributeValue(null, "name")
                    if (key != null && key in wantedKeys) {
                        val value = try { parser.nextText() } catch (_: Throwable) { null }
                        if (!value.isNullOrEmpty()) {
                            out[key] = value
                            if (out.size >= wantedKeys.size) break
                        }
                    }
                }
                event = parser.next()
            }
        }
        return out
    }

    private fun tryDecodeAvatarFile(file: File): Boolean {
        return try {
            if (!file.isFile || !file.canRead() || file.length() <= 100L) return false
            val path = file.absolutePath
            val mtime = file.lastModified()
            if (isValidAvatarBitmap(cachedAvatar) && cachedAvatarPath == path && cachedAvatarMtime == mtime) {
                return true
            }
            val bmp = BitmapFactory.decodeFile(path)
            if (isValidAvatarBitmap(bmp)) {
                cachedAvatar = bmp
                cachedAvatarPath = path
                cachedAvatarMtime = mtime
                DxLog.i(TAG, "Loaded self avatar: ${file.name} (${bmp!!.width}x${bmp.height})")
                notifyAvatarListeners(bmp)
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "tryDecodeAvatarFile failed (${file.name}): ${t.message}")
            false
        }
    }

    private fun tryLoadAvatarFromMicroMsgDir(appCtx: Context, username: String?): Boolean {
        return try {
            val dataDir = appCtx.applicationInfo?.dataDir ?: return false
            val lastDir = File(dataDir, "MicroMsg/last_avatar_dir")
            if (!lastDir.isDirectory) return false
            val files = lastDir.listFiles()?.filter { f ->
                f.isFile && f.canRead() && f.length() > 100L && !f.name.endsWith(".tmp", ignoreCase = true)
            } ?: return false
            if (files.isEmpty()) return false

            if (!username.isNullOrBlank()) {
                val md5Raw = md5Hex(username)
                val md5Prefixed = md5Hex("user_$username")
                val matched = files.filter {
                    it.name.contains(md5Raw, ignoreCase = true) ||
                        it.name.contains(md5Prefixed, ignoreCase = true)
                }.sortedByDescending { it.lastModified() }
                for (cand in matched) {
                    if (tryDecodeAvatarFile(cand)) return true
                }
            }

            val ordered = files.sortedWith(
                compareByDescending<File> { f ->
                    val n = f.name.lowercase(Locale.US)
                    n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp")
                }
                    .thenByDescending { it.lastModified() }
                    .thenByDescending { it.name.startsWith("hd_") || it.name.startsWith("user_") }
            )
            for (cand in ordered) {
                if (tryDecodeAvatarFile(cand)) return true
            }
            false
        } catch (t: Throwable) {
            DxLog.d(TAG, "tryLoadAvatarFromMicroMsgDir failed: ${t.message}")
            false
        }
    }

    private fun tryLoadAvatarFromUinAvatarDir(appCtx: Context, username: String?): Boolean {
        val user = username?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return try {
            val dataDir = appCtx.applicationInfo?.dataDir ?: return false
            val microMsgDir = File(dataDir, "MicroMsg")
            if (!microMsgDir.isDirectory) return false

            val hexDirRegex = Regex("^[0-9a-fA-F]{32}$")
            val accountDirs = microMsgDir.listFiles()?.filter {
                it.isDirectory && hexDirRegex.matches(it.name)
            }?.sortedByDescending { it.lastModified() } ?: return false

            val hashes = linkedSetOf(md5Hex(user), md5Hex("user_$user"))
            for (accDir in accountDirs) {
                val avatarRoot = File(accDir, "avatar")
                if (!avatarRoot.isDirectory) continue
                for (hash in hashes) {
                    val subDir = File(avatarRoot, "${hash.substring(0, 2)}/${hash.substring(2, 4)}")
                    if (!subDir.isDirectory) continue
                    val candidates = listOf(
                        File(subDir, "user_hd_$hash.png"),
                        File(subDir, "user_$hash.png"),
                        File(subDir, "user_hd_$hash.jpg"),
                        File(subDir, "user_$hash.jpg")
                    )
                    for (cand in candidates) {
                        if (tryDecodeAvatarFile(cand)) return true
                    }
                }
            }
            false
        } catch (t: Throwable) {
            DxLog.d(TAG, "tryLoadAvatarFromUinAvatarDir failed: ${t.message}")
            false
        }
    }

    private fun tryLoadAvatarFromWeChatStorageReflection(appCtx: Context, username: String?): Boolean {
        val user = username?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val cl = WeChatRealDataProvider.currentHostClassLoader() ?: appCtx.classLoader ?: return false
        val candidateNames = LinkedHashSet<String>().apply {
            addAll(WeChatRealDataProvider.findClassesForTag("AvatarStorage"))
            addAll(WeChatRealDataProvider.findClassesForTag("AvatarLogic"))
            add("com.tencent.mm.modelavatar.b")
            add("com.tencent.mm.modelavatar.a1")
            add("com.tencent.mm.pluginsdk.ui.a\$b")
        }
        for (clsName in candidateNames) {
            val cls = try { Class.forName(clsName, false, cl) } catch (_: Throwable) { continue }

            for (m in cls.declaredMethods) {
                if (!Modifier.isStatic(m.modifiers)) continue
                val pts = m.parameterTypes
                val ret = m.returnType
                if (ret != Bitmap::class.java && ret != String::class.java) continue
                val res = try {
                    m.isAccessible = true
                    when {
                        pts.size == 1 && pts[0] == String::class.java -> m.invoke(null, user)
                        pts.size == 3 && pts[0] == String::class.java &&
                            pts[1] == Boolean::class.javaPrimitiveType &&
                            pts[2] == Int::class.javaPrimitiveType -> m.invoke(null, user, false, -1)
                        else -> null
                    }
                } catch (_: Throwable) {
                    null
                } ?: continue
                if (res is Bitmap && isValidAvatarBitmap(res)) {
                    updateSelfAvatarBitmap(res)
                    DxLog.i(TAG, "Loaded self avatar via reflection (${cls.simpleName}, ${res.width}x${res.height})")
                    return true
                }
                if (res is String && res.contains("/avatar", ignoreCase = true) && tryDecodeAvatarFile(File(res))) {
                    return true
                }
            }
        }
        return false
    }

    private fun tryReadUsernameFromConfigStorageLogic(): String? {
        return try {
            val cl = WeChatRealDataProvider.currentHostClassLoader() ?: return null
            for (clsName in WeChatRealDataProvider.findClassesForTag("ConfigStorageLogic")) {
                val cls = try { Class.forName(clsName, false, cl) } catch (_: Throwable) { continue }
                for (m in cls.declaredMethods) {
                    if (Modifier.isStatic(m.modifiers) && m.parameterTypes.isEmpty() && m.returnType == String::class.java) {
                        m.isAccessible = true
                        val s = try { m.invoke(null) as? String } catch (_: Throwable) { null }
                        if (!s.isNullOrBlank() && s.startsWith("wxid_") && s.length in 6..48) {
                            return s.trim()
                        }
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun tryReadAliasFromConfigStorage(): String? {
        return try {
            val (cs, getter) = obtainConfigStorageAndGetter() ?: return null
            val raw = try { getter.invoke(cs, 42, "") } catch (_: Throwable) { null }
            val alias = normalizeWechatIdText(raw as? String)
            if (alias.isNotEmpty()) {
                DxLog.i(TAG, "Resolved real WeChat alias from ConfigStorage key 42")
                alias
            } else {
                null
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "tryReadAliasFromConfigStorage failed: ${t.message}")
            null
        }
    }

    private fun obtainConfigStorageAndGetter(): Pair<Any, Method>? {
        val prevObj = cachedConfigStorageObj
        val prevGet = cachedConfigStorageGet
        if (prevObj != null && prevGet != null) return prevObj to prevGet

        val cl = WeChatRealDataProvider.currentHostClassLoader() ?: return null
        val csTagNames = WeChatRealDataProvider.findClassesForTag("ConfigStorage").toSet()
        val kernelCandidates = (WeChatRealDataProvider.findClassesForTag("MMKernel") + listOf("com.tencent.mm.kernel.h", "com.tencent.mm.kernel.g")).distinct()
        val visited = HashSet<Int>()

        fun findIntObjGetter(cls: Class<*>): Method? {
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java) {
                for (m in cur.declaredMethods) {
                    if (Modifier.isStatic(m.modifiers)) continue
                    val p = m.parameterTypes
                    if (p.size == 2 && p[0] == Int::class.javaPrimitiveType && p[1] == Any::class.java &&
                        m.returnType == Any::class.java
                    ) {
                        m.isAccessible = true
                        return m
                    }
                }
                cur = cur.superclass
            }
            return null
        }

        fun verifyConfigStorage(obj: Any): Method? {
            val getter = findIntObjGetter(obj.javaClass) ?: return null
            val k2 = try { getter.invoke(obj, 2, "") as? String } catch (_: Throwable) { null }?.trim().orEmpty()
            if (k2.isEmpty() || k2.length > 64) return null
            val knownUser = cachedUsername?.trim().orEmpty()
            val matchesUser = (knownUser.isNotEmpty() && k2 == knownUser) ||
                k2.startsWith("wxid_", ignoreCase = true) ||
                obj.javaClass.name in csTagNames
            if (!matchesUser) return null
            if (cachedUsername.isNullOrBlank()) {
                cachedUsername = k2
            }
            return getter
        }

        fun probe(obj: Any, depth: Int): Pair<Any, Method>? {
            if (depth > 2) return null
            val cn = obj.javaClass.name
            if (cn.startsWith("java.") || cn.startsWith("android.") || cn.startsWith("kotlin.")) return null
            if (!visited.add(System.identityHashCode(obj))) return null

            if (cn in csTagNames || depth > 0) {
                verifyConfigStorage(obj)?.let { return obj to it }
            }
            if (depth >= 2) return null

            var cur: Class<*>? = obj.javaClass
            while (cur != null && cur != Any::class.java) {
                if (cur.name.startsWith("java.") || cur.name.startsWith("android.")) break
                for (m in cur.declaredMethods) {
                    if (Modifier.isStatic(m.modifiers) || m.parameterTypes.isNotEmpty()) continue
                    val rt = m.returnType
                    if (rt.isPrimitive || rt == Void.TYPE || rt == String::class.java || rt == Any::class.java) continue
                    val rtName = rt.name
                    if (rtName.startsWith("java.") || rtName.startsWith("android.")) continue
                    val likely = rtName in csTagNames ||
                        rtName.contains("Storage", ignoreCase = true) ||
                        findIntObjGetter(rt) != null
                    if (!likely && depth > 0) continue
                    val sub = try {
                        m.isAccessible = true
                        m.invoke(obj)
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    verifyConfigStorage(sub)?.let { return sub to it }
                    probe(sub, depth + 1)?.let { return it }
                }
                for (f in cur.declaredFields) {
                    if (Modifier.isStatic(f.modifiers) || f.type.isPrimitive || f.type == String::class.java) continue
                    val ftName = f.type.name
                    if (ftName.startsWith("java.") || ftName.startsWith("android.")) continue
                    val likely = ftName in csTagNames ||
                        ftName.contains("Storage", ignoreCase = true) ||
                        findIntObjGetter(f.type) != null
                    if (!likely && depth > 0) continue
                    val sub = try {
                        f.isAccessible = true
                        f.get(obj)
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    verifyConfigStorage(sub)?.let { return sub to it }
                    probe(sub, depth + 1)?.let { return it }
                }
                cur = cur.superclass
            }
            return null
        }

        for (kName in kernelCandidates) {
            val kCls = try { Class.forName(kName, false, cl) } catch (_: Throwable) { continue }
            for (m in kCls.declaredMethods) {
                if (!Modifier.isStatic(m.modifiers) || m.parameterTypes.isNotEmpty()) continue
                val rt = m.returnType
                if (rt.isPrimitive || rt == Void.TYPE || rt == String::class.java) continue
                val holder = try {
                    m.isAccessible = true
                    m.invoke(null)
                } catch (_: Throwable) {
                    null
                } ?: continue
                probe(holder, depth = 0)?.let { found ->
                    cachedConfigStorageObj = found.first
                    cachedConfigStorageGet = found.second
                    return found
                }
            }
        }
        return null
    }

    private fun tryReadNickFromConfigStorageLogic(): String? {
        return try {
            val cl = WeChatRealDataProvider.currentHostClassLoader() ?: return null
            for (clsName in WeChatRealDataProvider.findClassesForTag("ConfigStorageLogic")) {
                val cls = try { Class.forName(clsName, false, cl) } catch (_: Throwable) { continue }

                for (m in cls.declaredMethods) {
                    if (Modifier.isStatic(m.modifiers) && m.parameterTypes.isEmpty() && m.returnType == String::class.java) {
                        m.isAccessible = true
                        val s = try { m.invoke(null) as? String } catch (_: Throwable) { null }
                        if (!s.isNullOrBlank() && !s.startsWith("wxid_") && s.length in 1..32 && !s.contains("/") && !s.contains("@")) {
                            return s
                        }
                    }
                }
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun md5Hex(text: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) sb.append(String.format(Locale.US, "%02x", b.toInt() and 0xFF))
        return sb.toString()
    }

    private fun drawableToBitmap(d: Drawable): Bitmap? {
        return try {
            if (d is BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled) {
                return d.bitmap
            }
            val origBounds = d.copyBounds()
            val w = (origBounds.width().takeIf { it > 0 } ?: d.intrinsicWidth.takeIf { it > 0 } ?: 160).coerceIn(32, 512)
            val h = (origBounds.height().takeIf { it > 0 } ?: d.intrinsicHeight.takeIf { it > 0 } ?: 160).coerceIn(32, 512)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            try {
                d.setBounds(0, 0, w, h)
                d.draw(canvas)
            } finally {
                if (!origBounds.isEmpty) {
                    d.bounds = origBounds
                }
            }
            bmp
        } catch (_: Throwable) {
            null
        }
    }
}
