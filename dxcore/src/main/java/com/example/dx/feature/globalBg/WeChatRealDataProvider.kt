package com.example.dx.feature.globalBg

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewGroup
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.infra.DxLog
import com.example.dx.ui.SettingsEntry
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal object WeChatRealDataProvider {
    private const val TAG = "WeChatRealData"

    data class ProfileSnapshot(
        val nickname: String,
        val username: String,
        val avatarBitmap: Bitmap?
    )

    data class ContactDisplayInfo(
        val userName: String,
        val remark: String,
        val nickname: String,
        val alias: String
    ) {
        val displayName: String
            get() = remark.ifBlank { nickname.ifBlank { alias.ifBlank { userName } } }
    }

    data class WalletSnapshot(
        val balanceText: String,
        val lqtText: String,
        val loaded: Boolean
    )

    enum class WeatherKind { SUN, PARTLY_CLOUDY, CLOUDY, FOG, RAIN, SNOW, THUNDER }

    data class HourlyTempPoint(
        val hourLabel: String,
        val tempC: Int
    )

    data class WeatherAlert(
        val title: String,
        val detail: String,
        val severity: Int,
        val isTest: Boolean = false,
        val isExtreme: Boolean = severity >= 3
    )

    data class WeatherSnapshot(
        val tempC: Int,
        val condition: String,
        val advisory: String,
        val locationLabel: String,
        val kind: WeatherKind,
        val loaded: Boolean,
        val hourlyTemps: List<HourlyTempPoint> = emptyList(),
        val todayMinC: Int = tempC,
        val todayMaxC: Int = tempC,
        val windKmh: Int = 0,
        val precipProbPct: Int = 0,
        val alert: WeatherAlert? = null,
        val alertSeq: Long = 0L
    )

    data class DailyCashflowPoint(
        val dayLabel: String,
        val incomeYuan: Double,
        val expenseYuan: Double
    )

    data class CashflowSnapshot(
        val days: List<DailyCashflowPoint>,
        val totalIncomeYuan: Double,
        val totalExpenseYuan: Double,
        val txCount: Int,
        val loaded: Boolean
    )

    internal const val WEATHER_ALERT_COOLDOWN_MS: Long = WeChatWeatherAndQuakeProvider.WEATHER_ALERT_COOLDOWN_MS

    @Volatile private var tagMap: Map<String, List<String>> = emptyMap()
    @Volatile private var hostClassLoader: ClassLoader? = null

    fun resolveTagCandidates(tag: String): List<String> {
        return tagMap[tag].orEmpty()
    }

    fun currentHostClassLoader(): ClassLoader? = hostClassLoader

    @Volatile private var cachedPcLoginIcon: Drawable? = null
    @Volatile var momentsUnreadSummary: String = "查看好友最新动态"
    @Volatile private var lastWeChatPickupScanMs: Long = 0L

    internal val ioPool = Executors.newSingleThreadExecutor()
    internal val mainHandler = Handler(Looper.getMainLooper())
    private val contactDisplayCache = ConcurrentHashMap<String, ContactDisplayInfo>()
    @Volatile private var cachedContactDb: Any? = null
    @Volatile private var cachedContactRawQuery: Method? = null
    @Volatile private var cachedManifestActivities: Set<String>? = null

    fun init(assetLoader: ModuleAssetLoader?, classLoader: ClassLoader?) {
        if (classLoader != null) hostClassLoader = classLoader
        if (assetLoader != null && tagMap.isEmpty()) {
            try {
                tagMap = assetLoader.loadBuiltinDexLibrary().tagMap
            } catch (t: Throwable) {
                DxLog.w(TAG, "loadBuiltinDexLibrary failed: ${t.message}")
            }
        }
    }

    fun capturePcLoginIcon(drawable: Drawable?) {
        if (drawable == null) return
        val copy = drawable.constantState?.newDrawable()?.mutate() ?: drawable
        cachedPcLoginIcon = copy
    }

    fun getPcLoginIconDrawable(ctx: Context): Drawable? {
        cachedPcLoginIcon?.let { d ->
            return d.constantState?.newDrawable(ctx.resources)?.mutate() ?: d
        }
        val pkg = ctx.packageName
        for (resName in listOf("icons_outlined_display", "icons_outlined_computer", "connect_pc", "webwx_online_icon")) {
            for (defType in listOf("drawable", "raw")) {
                val id = ctx.resources.getIdentifier(resName, defType, pkg)
                if (id != 0) {
                    try {
                        val d = ctx.resources.getDrawable(id, ctx.theme)
                        if (d != null) {
                            cachedPcLoginIcon = d
                            return d.constantState?.newDrawable(ctx.resources)?.mutate() ?: d
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        return null
    }

    private fun getDeclaredWeChatActivities(ctx: Context): Set<String> {
        cachedManifestActivities?.let { return it }
        return try {
            val pkg = ctx.packageName
            val pm = ctx.packageManager
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_ACTIVITIES.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            }
            val activities = pkgInfo?.activities
            if (activities.isNullOrEmpty()) {
                emptySet()
            } else {
                val out = LinkedHashSet<String>(activities.size)
                for (info in activities) {
                    val raw = info.name ?: continue
                    val full = if (raw.startsWith(".")) pkg + raw else raw
                    out.add(full)
                }
                cachedManifestActivities = out
                out
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "getDeclaredWeChatActivities failed: ${t.message}")
            emptySet()
        }
    }

    private fun isActivityDeclaredInManifest(ctx: Context, clsName: String): Boolean {
        val declared = getDeclaredWeChatActivities(ctx)
        if (declared.isNotEmpty()) {
            return clsName in declared
        }
        return try {
            val intent = Intent().setClassName(ctx.packageName, clsName)
            ctx.packageManager.resolveActivity(intent, 0) != null
        } catch (_: Throwable) {
            true
        }
    }

    fun openOtherDevicesPage(activity: Activity) {
        val declared = getDeclaredWeChatActivities(activity)
        val ordered = LinkedHashSet<String>()

        val preferred = listOf(
            "com.tencent.mm.plugin.webwx.ui.WebWXLogoutUI",
            "com.tencent.mm.plugin.webwx.ui.ExtDeviceWXLoginUI",
            "com.tencent.mm.plugin.webwx.ui.LoginDeviceListUI",
            "com.tencent.mm.plugin.exdevice.ui.ExdeviceManageDeviceUI"
        )
        for (c in preferred) {
            if (declared.isEmpty() || c in declared) ordered.add(c)
        }

        if (declared.isNotEmpty()) {
            val dynamicHits = declared.filter { name ->
                name.contains("WebWXLogout", ignoreCase = true) ||
                    name.contains("LoginDevice", ignoreCase = true) ||
                    name.contains("OnlineDevice", ignoreCase = true) ||
                    (name.contains(".webwx.", ignoreCase = true) && name.contains("Device", ignoreCase = true))
            }.sortedWith(
                compareByDescending<String> { it.contains(".plugin.webwx.", ignoreCase = true) }
                    .thenByDescending { it.contains("Logout", ignoreCase = true) || it.contains("LoginDevice", ignoreCase = true) }
                    .thenBy { it.length }
            )
            ordered.addAll(dynamicHits)
        }

        val primaryWebWx = ordered.firstOrNull { it.startsWith("com.tencent.mm.plugin.webwx.ui.") }
        if (primaryWebWx != null) {
            val suffix = primaryWebWx.removePrefix("com.tencent.mm.plugin.webwx")
            if (startWeChatPluginActivity(activity, "webwx", suffix, *ordered.toTypedArray())) {
                return
            }
        }
        if (ordered.isNotEmpty() && startWeChatActivity(activity, *ordered.toTypedArray())) {
            return
        }
        DxLog.w(TAG, "openOtherDevicesPage: no declared device login activity found (manifestSize=${declared.size})")
    }

    fun registerAvatarListener(listener: (Bitmap) -> Unit) =
        WeChatAvatarAndProfileProvider.registerAvatarListener(listener)

    fun unregisterAvatarListener(listener: (Bitmap) -> Unit) =
        WeChatAvatarAndProfileProvider.unregisterAvatarListener(listener)

    fun updateSelfAvatarBitmap(bitmap: Bitmap?) =
        WeChatAvatarAndProfileProvider.updateSelfAvatarBitmap(bitmap)

    fun updateWechatAlias(rawAlias: String?) =
        WeChatAvatarAndProfileProvider.updateWechatAlias(rawAlias)

    internal fun normalizeWechatIdText(raw: String?): String =
        WeChatAvatarAndProfileProvider.normalizeWechatIdText(raw)

    fun getDisplayWechatId(ctx: Context? = null): String =
        WeChatAvatarAndProfileProvider.getDisplayWechatId(ctx)

    fun updateFromMeTab(nickname: String?, avatarDrawable: Drawable?, wechatAlias: String? = null) =
        WeChatAvatarAndProfileProvider.updateFromMeTab(nickname, avatarDrawable, wechatAlias)

    fun loadSelfAvatarBitmap(context: Context): Bitmap? =
        WeChatAvatarAndProfileProvider.loadSelfAvatarBitmap(context)

    fun loadSelfAvatarBitmapAsync(context: Context) =
        WeChatAvatarAndProfileProvider.loadSelfAvatarBitmapAsync(context)

    fun getGreeting(): String =
        WeChatAvatarAndProfileProvider.getGreeting()

    fun readProfile(ctx: Context): ProfileSnapshot =
        WeChatAvatarAndProfileProvider.readProfile(ctx)

    fun readWalletBalances(ctx: Context): WalletSnapshot =
        WeChatCashflowAndWalletProvider.readWalletBalances(ctx)

    fun refreshWalletBalancesAsync(ctx: Context, onUpdated: (WalletSnapshot) -> Unit) =
        WeChatCashflowAndWalletProvider.refreshWalletBalancesAsync(ctx, onUpdated)

    fun mirrorWalletFromActivity(activity: Activity, decor: ViewGroup) =
        WeChatCashflowAndWalletProvider.mirrorWalletFromActivity(activity, decor)

    fun getCachedCashflow(ctx: Context? = null): CashflowSnapshot =
        WeChatCashflowAndWalletProvider.getCachedCashflow(ctx)

    fun refreshCashflowAsync(ctx: Context, force: Boolean = false, onUpdated: (CashflowSnapshot) -> Unit) =
        WeChatCashflowAndWalletProvider.refreshCashflowAsync(ctx, force, onUpdated)

    internal fun parseWeChatPayMessageAmount(
        talker: String,
        msgType: Int,
        isSend: Int,
        content: String
    ): Pair<Boolean, Double>? =
        WeChatCashflowAndWalletProvider.parseWeChatPayMessageAmount(talker, msgType, isSend, content)

    fun getCachedWeather(ctx: Context? = null): WeatherSnapshot =
        WeChatWeatherAndQuakeProvider.getCachedWeather(ctx)

    internal fun shouldTriggerWeatherBannerAlert(
        alert: WeatherAlert?,
        lastShownMs: Long,
        lastAlertKey: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = WeChatWeatherAndQuakeProvider.shouldTriggerWeatherBannerAlert(alert, lastShownMs, lastAlertKey, nowMs)

    fun refreshWeatherAsync(ctx: Context, force: Boolean = false, onUpdated: (WeatherSnapshot) -> Unit) =
        WeChatWeatherAndQuakeProvider.refreshWeatherAsync(ctx, force, onUpdated)

    internal fun detectAbnormalWeatherAlert(
        curTempC: Int,
        todayMinC: Int,
        todayMaxC: Int,
        curCode: Int,
        curWindKmh: Int,
        maxGust12hKmh: Int,
        curPrecipMm: Double,
        maxPrecipProb12h: Int,
        next12hCodes: List<Int> = emptyList(),
        next12hTemps: List<Int> = emptyList()
    ): WeatherAlert? = WeChatWeatherAndQuakeProvider.detectAbnormalWeatherAlert(
        curTempC = curTempC,
        todayMinC = todayMinC,
        todayMaxC = todayMaxC,
        curCode = curCode,
        curWindKmh = curWindKmh,
        maxGust12hKmh = maxGust12hKmh,
        curPrecipMm = curPrecipMm,
        maxPrecipProb12h = maxPrecipProb12h,
        next12hCodes = next12hCodes,
        next12hTemps = next12hTemps
    )

    fun triggerTestWeatherAlert(ctx: Context? = null): WeatherSnapshot =
        WeChatWeatherAndQuakeProvider.triggerTestWeatherAlert(ctx)

    fun clearTestWeatherAlert(): WeatherSnapshot =
        WeChatWeatherAndQuakeProvider.clearTestWeatherAlert()

    fun scanRecentWeChatPickupCodesAsync(ctx: Context, force: Boolean = false, onImported: (Int) -> Unit = {}) {
        val now = System.currentTimeMillis()
        if (!force && (now - lastWeChatPickupScanMs) < 90_000L) return
        lastWeChatPickupScanMs = now
        val appCtx = ctx.applicationContext
        ioPool.execute {
            var addedCount = 0
            try {
                val (db, rawQuery) = obtainContactDbAndRawQuery() ?: return@execute
                val startMs = now - 3L * 24L * 3600L * 1000L
                val sql = "SELECT talker, content FROM message WHERE createTime >= $startMs AND " +
                    "(content LIKE '%取件码%' OR content LIKE '%取货码%' OR content LIKE '%驿站%' OR content LIKE '%丰巢%' OR content LIKE '%快递柜%') " +
                    "ORDER BY createTime DESC LIMIT 40"
                val cursor = rawQuery.invoke(db, sql, null) as? android.database.Cursor
                cursor?.use { c ->
                    while (c.moveToNext()) {
                        val content = c.getString(1).orEmpty()
                        val cleaned = content
                            .replace(Regex("<[^>]+>"), " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                        val parsed = com.example.dx.feature.personal.PickupCodeParser.parse(cleaned) ?: continue
                        val (_, added) = com.example.dx.feature.personal.PersonalDataStore.addOrMergePickupCode(
                            context = appCtx,
                            code = parsed.code,
                            station = parsed.station,
                            carrier = parsed.carrier,
                            source = "wechat",
                            rawText = parsed.summary
                        )
                        if (added) addedCount++
                    }
                }
            } catch (t: Throwable) {
                DxLog.d(TAG, "scanRecentWeChatPickupCodesAsync skipped: ${t.message}")
            }
            if (addedCount > 0) {
                DxLog.i(TAG, "Captured $addedCount new pickup code(s) from WeChat messages")
                mainHandler.post { onImported(addedCount) }
            }
        }
    }

    fun openPlusQuickAction(activity: Activity, actionTitle: String, fallbackActivityClass: String? = null) {

        if (SettingsEntry.triggerHomePlusActionByTitle(activity, actionTitle)) {
            return
        }

        val launched = when (actionTitle) {
            "扫一扫" -> {
                startWeChatActivityWithExtras(
                    activity,
                    listOf("com.tencent.mm.plugin.scanner.ui.BaseScanUI")
                ) {
                    putExtra("BaseScanUI_select_scan_mode", 1)
                    putExtra("key_scan_report_enter_scene", 1)
                    putExtra("GetFriendQRCodeUI.INTENT_FROM_ACTIVITY", 0)
                    putExtra("key_enable_multi_code", true)
                } || startWeChatPluginActivity(
                    activity,
                    "scanner",
                    ".ui.BaseScanUI",
                    "com.tencent.mm.plugin.scanner.ui.BaseScanUI"
                )
            }
            "收付款" -> {
                startWeChatActivityWithExtras(
                    activity,
                    listOf("com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI")
                ) {
                    putExtra("key_from_scene", 2)
                } || startWeChatPluginActivity(
                    activity,
                    "offline",
                    ".ui.WalletOfflineEntranceUI",
                    "com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI"
                )
            }
            "添加朋友" -> {
                startWeChatActivity(
                    activity,
                    "com.tencent.mm.plugin.subapp.ui.pluginapp.AddMoreFriendsUI"
                ) || startWeChatPluginActivity(
                    activity,
                    "subapp",
                    ".ui.pluginapp.AddMoreFriendsUI",
                    "com.tencent.mm.plugin.subapp.ui.pluginapp.AddMoreFriendsUI"
                )
            }
            "发起群聊" -> {
                startWeChatActivityWithExtras(
                    activity,
                    listOf("com.tencent.mm.ui.contact.SelectContactUI")
                ) {
                    putExtra("list_type", 0)
                    putExtra("list_attr", 64)
                    putExtra("titile", "发起群聊")
                    putExtra("show_too_many_member", false)
                }
            }
            else -> {
                fallbackActivityClass != null && startWeChatActivity(activity, fallbackActivityClass)
            }
        }
        if (!launched && fallbackActivityClass != null) {
            startWeChatActivity(activity, fallbackActivityClass)
        }
    }

    fun startWeChatActivityWithExtras(
        activity: Activity,
        candidateClassNames: List<String>,
        configureIntent: Intent.() -> Unit
    ): Boolean {
        val cl = hostClassLoader ?: activity.classLoader
        for (clsName in candidateClassNames) {
            try {
                if (!isActivityDeclaredInManifest(activity, clsName)) {
                    DxLog.d(TAG, "startWeChatActivityWithExtras($clsName) skipped: not declared in manifest")
                    continue
                }
                Class.forName(clsName, false, cl)
                val intent = Intent().apply {
                    setClassName(activity.packageName, clsName)
                    configureIntent()
                }
                activity.startActivity(intent)
                DxLog.i(TAG, "Started WeChat activity directly: $clsName")
                return true
            } catch (t: Throwable) {
                DxLog.w(TAG, "startWeChatActivityWithExtras($clsName) failed: ${t.message}")
            }
        }
        return false
    }

    fun startWeChatActivity(activity: Activity, vararg candidateClassNames: String): Boolean {
        val cl = hostClassLoader ?: activity.classLoader
        for (clsName in candidateClassNames) {
            try {
                if (!isActivityDeclaredInManifest(activity, clsName)) {
                    DxLog.d(TAG, "startWeChatActivity($clsName) skipped: not declared in manifest")
                    continue
                }
                Class.forName(clsName, false, cl)
                val intent = Intent().apply {
                    setClassName(activity.packageName, clsName)
                }
                activity.startActivity(intent)
                return true
            } catch (t: Throwable) {
                DxLog.w(TAG, "startWeChatActivity($clsName) failed: ${t.message}")
            }
        }
        return false
    }

    fun startWeChatPluginActivity(activity: Activity, plugin: String, entry: String, vararg fallbackClasses: String): Boolean {
        try {
            val cl = hostClassLoader ?: activity.classLoader
            for (helperName in findClassesForTag("PluginHelper")) {
                val cls = try { Class.forName(helperName, false, cl) } catch (_: Throwable) { continue }
                val m = cls.declaredMethods.firstOrNull { method ->
                    Modifier.isStatic(method.modifiers) &&
                        method.returnType == Void.TYPE &&
                        method.parameterTypes.size == 3 &&
                        Context::class.java.isAssignableFrom(method.parameterTypes[0]) &&
                        method.parameterTypes[1] == String::class.java &&
                        method.parameterTypes[2] == String::class.java
                } ?: continue
                m.isAccessible = true
                m.invoke(null, activity, plugin, entry)
                return true
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "PluginHelper($plugin, $entry) fallback: ${t.message}")
        }
        return startWeChatActivity(activity, *fallbackClasses)
    }

    fun isMusicPlaying(ctx: Context): Boolean {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            am?.isMusicActive == true
        } catch (_: Throwable) {
            false
        }
    }

    fun dispatchMediaKey(ctx: Context, keyCode: Int) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        } catch (t: Throwable) {
            DxLog.w(TAG, "dispatchMediaKey($keyCode) failed: ${t.message}")
        }
    }

    internal fun findClassesForTag(shortTag: String): List<String> {
        val exact = tagMap["MicroMsg.$shortTag"]
        if (!exact.isNullOrEmpty()) return exact
        val result = ArrayList<String>()
        for ((k, v) in tagMap) {
            if (k.endsWith(".$shortTag") || k == shortTag) {
                result.addAll(v)
            }
        }
        return result
    }

    internal fun collectServiceLookupMethods(cl: ClassLoader, candidateNames: List<String>): List<Method> {
        val ifaceReturning = ArrayList<Method>()
        val otherReturning = ArrayList<Method>()
        for (name in candidateNames.distinct()) {
            val cls = try { Class.forName(name, false, cl) } catch (_: Throwable) { continue }
            for (m in cls.declaredMethods) {
                if (!Modifier.isStatic(m.modifiers)) continue
                val pts = m.parameterTypes
                if (pts.size != 1 || pts[0] != Class::class.java) continue
                val rt = m.returnType
                if (rt.isPrimitive || rt == Void.TYPE) continue
                m.isAccessible = true
                if (rt.isInterface && rt != Any::class.java) {
                    ifaceReturning.add(m)
                } else {
                    otherReturning.add(m)
                }
            }
        }
        return ifaceReturning + otherReturning
    }

    internal fun collectAllInterfaces(cls: Class<*>): List<Class<*>> {
        val out = LinkedHashSet<Class<*>>()
        fun addIfaceTree(c: Class<*>) {
            for (i in c.interfaces) {
                if (i.name.startsWith("java.")) continue
                if (out.add(i)) addIfaceTree(i)
            }
        }
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            addIfaceTree(cur)
            cur = cur.superclass
        }
        return out.toList()
    }

    fun resolveContactDisplayMap(userNames: Collection<String>): Map<String, ContactDisplayInfo> {
        val result = LinkedHashMap<String, ContactDisplayInfo>(userNames.size)
        val missing = ArrayList<String>()
        for (raw in userNames) {
            val u = raw.trim()
            if (u.isEmpty()) continue
            val cached = contactDisplayCache[u]
            if (cached != null) {
                result[u] = cached
            } else {
                missing.add(u)
            }
        }
        if (missing.isEmpty()) return result

        val (db, rawQuery) = obtainContactDbAndRawQuery() ?: return result
        var resolvedCount = 0
        try {
            for (chunk in missing.distinct().chunked(120)) {
                val inClause = chunk.joinToString(",") { "'${it.replace("'", "''")}'" }
                val sql = "SELECT username, conRemark, nickname, alias FROM rcontact WHERE username IN ($inClause)"
                val cursor = rawQuery.invoke(db, sql, null) as? android.database.Cursor ?: continue
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val u = c.getString(0)?.trim().orEmpty()
                        if (u.isEmpty()) continue
                        val remark = c.getString(1)?.trim().orEmpty()
                        val nick = c.getString(2)?.trim().orEmpty()
                        val alias = c.getString(3)?.trim().orEmpty()
                        val info = ContactDisplayInfo(u, remark, nick, alias)
                        contactDisplayCache[u] = info
                        result[u] = info
                        resolvedCount++
                    }
                }
            }
            if (resolvedCount > 0) {
                DxLog.i(TAG, "Resolved $resolvedCount/${missing.size} real friend remark/nickname entries from rcontact")
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "resolveContactDisplayMap batch query failed: ${t.message}")
        }
        return result
    }

    internal fun obtainContactDbAndRawQuery(): Pair<Any, Method>? {
        val prevDb = cachedContactDb
        val prevMethod = cachedContactRawQuery
        if (prevDb != null && prevMethod != null) return prevDb to prevMethod

        val cl = hostClassLoader ?: return null
        val kernelCandidates = (findClassesForTag("MMKernel") + listOf("com.tencent.mm.kernel.h", "com.tencent.mm.kernel.g")).distinct()
        val smCandidates = findClassesForTag("ServiceManager")
        val contactStorageCandidates = findClassesForTag("ContactStorage")
        val messengerCandidates = findClassesForTag("ConvRedHintStorage")
        if (contactStorageCandidates.isEmpty() || messengerCandidates.isEmpty()) {
            DxLog.w(TAG, "obtainContactDbAndRawQuery: missing tags (kernel=${kernelCandidates.size}, cs=${contactStorageCandidates.size}, ms=${messengerCandidates.size})")
            return null
        }

        val contactStorageClasses = contactStorageCandidates.mapNotNull {
            try { Class.forName(it, false, cl) } catch (_: Throwable) { null }
        }
        if (contactStorageClasses.isEmpty()) return null

        // Collect ALL static 1-arg `(Class) -> Object` service lookup methods from MMKernel & ServiceManager
        val lookupMethods = collectServiceLookupMethods(cl, kernelCandidates + smCandidates)

        // Resolve MessengerStorage service instance (`h2`) via MMKernel/ServiceManager -> ContactStorage
        for (mName in messengerCandidates) {
            val mCls = try { Class.forName(mName, false, cl) } catch (_: Throwable) { continue }
            val ifaces = collectAllInterfaces(mCls) + listOf(mCls)
            for (iface in ifaces) {
                for (lookup in lookupMethods) {
                    if (!lookup.returnType.isAssignableFrom(iface) && lookup.returnType != Any::class.java) continue
                    val svc = try { lookup.invoke(null, iface) } catch (_: Throwable) { null } ?: continue
                    if (!mCls.isInstance(svc)) continue

                    for (method in svc.javaClass.methods) {
                        if (method.parameterTypes.isNotEmpty()) continue
                        if (contactStorageClasses.none { it.isAssignableFrom(method.returnType) }) continue
                        val storage = try {
                            method.isAccessible = true
                            method.invoke(svc)
                        } catch (_: Throwable) {
                            null
                        } ?: continue

                        val pair = extractRawQueryFromStorage(storage)
                        if (pair != null) {
                            cachedContactDb = pair.first
                            cachedContactRawQuery = pair.second
                            DxLog.i(TAG, "Resolved live ContactStorage DB via ${lookup.declaringClass.name}#${lookup.name} -> ${storage.javaClass.name}")
                            return pair
                        }
                    }
                }
            }
        }

        // Fallback: traverse MMKernel singleton -> CoreStorage -> EnMicroMsg SqliteDB directly (verified via rcontact probe!)
        for (kName in kernelCandidates.distinct()) {
            val kCls = try { Class.forName(kName, false, cl) } catch (_: Throwable) { continue }
            for (m in kCls.declaredMethods) {
                if (!Modifier.isStatic(m.modifiers) || m.parameterTypes.isNotEmpty()) continue
                if (m.returnType.isPrimitive || m.returnType == Void.TYPE) continue
                val holder = try {
                    m.isAccessible = true
                    m.invoke(null)
                } catch (_: Throwable) {
                    null
                } ?: continue
                val probed = probeContactDbRecursive(holder, depth = 0, visited = HashSet())
                if (probed != null) {
                    cachedContactDb = probed.first
                    cachedContactRawQuery = probed.second
                    DxLog.i(TAG, "Resolved live ContactStorage DB via MMKernel fallback ${kCls.name}#${m.name}")
                    return probed
                }
            }
        }

        DxLog.w(TAG, "obtainContactDbAndRawQuery could not locate ContactStorage DB (lookups=${lookupMethods.size})")
        return null
    }

    private fun probeContactDbRecursive(obj: Any, depth: Int, visited: MutableSet<Int>): Pair<Any, Method>? {
        if (depth > 2) return null
        val id = System.identityHashCode(obj)
        if (!visited.add(id)) return null
        val directRq = findCursorRawQueryMethod(obj.javaClass)
        if (directRq != null && verifyIsContactDb(obj, directRq)) {
            return obj to directRq
        }
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Any::class.java) {
            if (cur.name.startsWith("java.") || cur.name.startsWith("android.")) break
            for (f in cur.declaredFields) {
                if (Modifier.isStatic(f.modifiers) || f.type.isPrimitive || f.type == String::class.java) continue
                val v = try {
                    f.isAccessible = true
                    f.get(obj)
                } catch (_: Throwable) {
                    null
                } ?: continue
                val rq = findCursorRawQueryMethod(v.javaClass)
                if (rq != null && verifyIsContactDb(v, rq)) {
                    return v to rq
                }
                if (depth < 2) {
                    probeContactDbRecursive(v, depth + 1, visited)?.let { return it }
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun verifyIsContactDb(db: Any, rawQuery: Method): Boolean {
        return try {
            val c = rawQuery.invoke(db, "SELECT 1 FROM rcontact LIMIT 1", null) as? android.database.Cursor ?: return false
            c.use { true }
        } catch (_: Throwable) {
            false
        }
    }

    private fun extractRawQueryFromStorage(storage: Any): Pair<Any, Method>? {
        var cur: Class<*>? = storage.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                try {
                    f.isAccessible = true
                    val v = f.get(storage) ?: continue
                    val rawQuery = findCursorRawQueryMethod(v.javaClass)
                    if (rawQuery != null) return v to rawQuery
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun findCursorRawQueryMethod(cls: Class<*>): Method? {
        try {
            val m = cls.getDeclaredMethod("B", String::class.java, Array<String>::class.java)
            if (android.database.Cursor::class.java.isAssignableFrom(m.returnType)) {
                m.isAccessible = true
                return m
            }
        } catch (_: Throwable) {
        }
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            for (m in cur.declaredMethods) {
                val p = m.parameterTypes
                if (p.size == 2 && p[0] == String::class.java && p[1] == Array<String>::class.java &&
                    android.database.Cursor::class.java.isAssignableFrom(m.returnType)
                ) {
                    m.isAccessible = true
                    return m
                }
            }
            cur = cur.superclass
        }
        return null
    }
}
