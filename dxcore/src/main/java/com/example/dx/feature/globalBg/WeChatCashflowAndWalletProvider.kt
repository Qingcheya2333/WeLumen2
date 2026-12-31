package com.example.dx.feature.globalBg

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.view.ViewGroup
import com.example.dx.infra.DxLog
import org.json.JSONObject
import java.io.File
import java.lang.reflect.Modifier
import java.util.Calendar
import java.util.Locale

internal object WeChatCashflowAndWalletProvider {
    private const val TAG = "WeChatRealData"
    private const val WALLET_CACHE_FILE = "dx_wallet_balance_cache.json"
    private const val CASHFLOW_CACHE_FILE = "dx_cashflow_7d_cache.json"

    @Volatile private var cachedWallet: WeChatRealDataProvider.WalletSnapshot =
        WeChatRealDataProvider.WalletSnapshot("--", "--", loaded = false)
    @Volatile private var walletCacheHydrated: Boolean = false
    @Volatile private var cachedWalletUsername: String = ""
    @Volatile private var uiMirroredBalanceYuan: Double? = null
    @Volatile private var uiMirroredLqtYuan: Double? = null
    @Volatile private var lastWalletUiScanMs: Long = 0L
    @Volatile private var lastWalletDiagLogMs: Long = 0L

    @Volatile private var cachedCashflow: WeChatRealDataProvider.CashflowSnapshot = buildEmptyCashflow7d(loaded = false)
    @Volatile private var cashflowCacheHydrated: Boolean = false
    @Volatile private var cachedCashflowUser: String = ""
    @Volatile private var lastCashflowFetchMs: Long = 0L
    @Volatile private var cashflowFetching: Boolean = false

    fun readWalletBalances(ctx: Context): WeChatRealDataProvider.WalletSnapshot {
        val appCtx = ctx.applicationContext
        val userKey = resolveCurrentAccountKey(appCtx)
        if (!walletCacheHydrated || (userKey.isNotEmpty() && cachedWalletUsername != userKey)) {
            hydrateWalletCacheFromDisk(appCtx, userKey)
        }

        try {
            val cl = WeChatRealDataProvider.currentHostClassLoader() ?: ctx.classLoader
            val (svcInstance, mgr, diag) = obtainWalletCoreServiceAndManager(cl)
            var balanceYuan: Double? = null
            var lqtYuan: Double? = null
            var userInfo: Any? = null
            val cards = ArrayList<Any>()
            val bankcardCls = try {
                Class.forName("com.tencent.mm.plugin.wallet_core.model.Bankcard", false, cl)
            } catch (_: Throwable) {
                null
            }

            if (mgr != null) {

                userInfo = findWalletUserInfoOnManager(mgr)
                if (bankcardCls != null) collectBankcardsFromFields(mgr, bankcardCls, cards)

                if (userInfo == null || cards.isEmpty()) {
                    hydrateManagerViaGetters(mgr, bankcardCls, cards)?.let { foundUi ->
                        if (userInfo == null) userInfo = foundUi
                    }

                    if (userInfo == null) userInfo = findWalletUserInfoOnManager(mgr)
                    if (bankcardCls != null) collectBankcardsFromFields(mgr, bankcardCls, cards)
                }
            }

            if ((userInfo == null || cards.isEmpty()) && svcInstance != null) {
                val (svcUi, svcCards) = probeWalletServiceStorages(svcInstance, bankcardCls)
                if (userInfo == null && svcUi != null) userInfo = svcUi
                for (c in svcCards) {
                    if (cards.none { it === c }) cards.add(c)
                }
            }

            userInfo?.let { ui ->
                val balFen = readNumberField(ui, "field_wallet_balance")?.toLong()
                if (balFen != null && balFen >= 0L) {
                    balanceYuan = balFen / 100.0
                }
                lqtYuan = extractLqtFromUserInfo(ui)
            }

            val seenTypes = LinkedHashSet<String>()
            for (card in cards) {
                val bType = readStringField(card, "field_bankcardType")?.trim()?.uppercase(Locale.US).orEmpty()
                val bName = readStringField(card, "field_bankName")?.trim().orEmpty()
                if (bType.isNotEmpty()) seenTypes.add(bType)
                val amt = extractBankcardBalanceYuan(card)
                if (amt != null) {
                    val isLqtCard = bType == "LQT" || bType == "LQB" ||
                        bName.contains("零钱通") || bName.contains("零錢通") ||
                        bName.contains("Mini Fund", ignoreCase = true)
                    val isCftCard = !isLqtCard && (
                        bType == "CFT" || bType == "BALANCE" ||
                            bName.contains("零钱") || bName.contains("零錢") ||
                            bName.equals("Balance", ignoreCase = true)
                        )
                    when {
                        isLqtCard -> {
                            if (lqtYuan == null || (lqtYuan == 0.0 && amt > 0.0)) lqtYuan = amt
                        }
                        isCftCard -> {
                            if (balanceYuan == null || (balanceYuan == 0.0 && amt > 0.0)) balanceYuan = amt
                        }
                    }
                }
            }

            val liveBal = balanceYuan
            val liveLqt = lqtYuan
            val mergedBal = liveBal ?: uiMirroredBalanceYuan
            val mergedLqt = liveLqt ?: uiMirroredLqtYuan

            if (mergedBal != null || mergedLqt != null) {
                val snap = WeChatRealDataProvider.WalletSnapshot(
                    balanceText = mergedBal?.let { formatMoney(it) } ?: "¥0.00",
                    lqtText = mergedLqt?.let { formatMoney(it) } ?: "¥0.00",
                    loaded = true
                )
                cachedWallet = snap
                if (liveBal != null || liveLqt != null) {
                    saveWalletCacheToDisk(appCtx, userKey, mergedBal, mergedLqt)
                }
                val src = when {
                    liveBal != null && liveLqt != null -> "live-mgr"
                    liveBal != null || liveLqt != null -> "hybrid"
                    else -> "ui-mirror"
                }
                logWalletDiagThrottled(
                    "Wallet balances synced (src=$src, cards=${cards.size}, types=${seenTypes.take(6)}, hasUserInfo=${userInfo != null}, hasBal=${mergedBal != null}, hasLqt=${mergedLqt != null})"
                )
                return snap
            }

            logWalletDiagThrottled(
                "Wallet balances unavailable ($diag, hasUserInfo=${userInfo != null}, cards=${cards.size}, types=${seenTypes.take(6)})",
                warn = true
            )
        } catch (t: Throwable) {
            DxLog.w(TAG, "readWalletBalances failed: ${t.message}")
        }
        return cachedWallet
    }

    fun refreshWalletBalancesAsync(ctx: Context, onUpdated: (WeChatRealDataProvider.WalletSnapshot) -> Unit) {
        val appCtx = ctx.applicationContext
        WeChatRealDataProvider.ioPool.execute {
            val first = readWalletBalances(appCtx)
            WeChatRealDataProvider.mainHandler.post { onUpdated(first) }
            if (!first.loaded) {
                try {
                    Thread.sleep(700L)
                    val retry = readWalletBalances(appCtx)
                    if (retry.loaded) {
                        WeChatRealDataProvider.mainHandler.post { onUpdated(retry) }
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun mirrorWalletFromActivity(activity: Activity, decor: ViewGroup) {
        val clsName = activity.javaClass.name
        val isWalletPage = clsName.contains("MallIndexUI") ||
            clsName.contains("WalletIndexUI") ||
            clsName.contains("WalletBalanceManagerUI") ||
            clsName.contains("WalletLqtDetailUI") ||
            clsName.contains("UIPageFragmentActivity")
        if (!isWalletPage) return
        val now = SystemClock.uptimeMillis()
        if (now - lastWalletUiScanMs < 900L) return
        lastWalletUiScanMs = now

        try {
            val texts = ArrayList<Pair<android.widget.TextView, String>>(32)
            fun collect(v: android.view.View, depth: Int) {
                if (depth > 14 || v.visibility != android.view.View.VISIBLE) return
                if (v is android.widget.TextView) {
                    val t = v.text?.toString()?.trim()
                    if (!t.isNullOrEmpty() && t.length <= 48) {
                        texts.add(v to t)
                    }
                } else if (v is ViewGroup) {
                    for (i in 0 until v.childCount) {
                        val c = v.getChildAt(i) ?: continue
                        collect(c, depth + 1)
                    }
                }
            }
            collect(decor, 0)
            if (texts.isEmpty()) return

            var foundBal: Double? = null
            var foundLqt: Double? = null
            val currencyRegex = Regex("[¥￥]\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)")
            val pureNumRegex = Regex("^(\\d[\\d,]*\\.\\d{2})$")

            fun parseNearbyMoney(anchor: android.widget.TextView, anchorText: String, allowBareDecimal: Boolean): Double? {
                currencyRegex.find(anchorText)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()?.let { return it }
                val p1 = anchor.parent as? ViewGroup ?: return null
                val containers = listOfNotNull(p1, p1.parent as? ViewGroup)
                for (box in containers) {
                    for ((tv, txt) in texts) {
                        if (tv === anchor || !isDescendantOf(tv, box)) continue
                        currencyRegex.find(txt)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()?.let { return it }
                        if (allowBareDecimal) {
                            pureNumRegex.find(txt)?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()?.let { return it }
                        }
                    }
                }
                return null
            }

            val isBalanceDetail = clsName.contains("WalletBalanceManagerUI")
            val isLqtDetail = clsName.contains("WalletLqtDetailUI")
            for ((tv, txt) in texts) {
                when {
                    txt == "零钱通" || txt == "零錢通" || txt.equals("Mini Fund", ignoreCase = true) ||
                        (isLqtDetail && (txt.contains("总金额") || txt.contains("零钱通"))) -> {
                        if (foundLqt == null) foundLqt = parseNearbyMoney(tv, txt, allowBareDecimal = isLqtDetail)
                    }
                    txt == "零钱" || txt == "零錢" || txt == "我的零钱" || txt.equals("Balance", ignoreCase = true) ||
                        (isBalanceDetail && txt.contains("零钱")) -> {
                        if (foundBal == null) foundBal = parseNearbyMoney(tv, txt, allowBareDecimal = isBalanceDetail)
                    }
                }
            }

            if (foundBal != null || foundLqt != null) {
                val appCtx = activity.applicationContext
                val userKey = resolveCurrentAccountKey(appCtx)
                var changed = false
                if (foundBal != null && foundBal != uiMirroredBalanceYuan) {
                    uiMirroredBalanceYuan = foundBal
                    changed = true
                }
                if (foundLqt != null && foundLqt != uiMirroredLqtYuan) {
                    uiMirroredLqtYuan = foundLqt
                    changed = true
                }
                if (changed) {
                    val curBal = uiMirroredBalanceYuan
                    val curLqt = uiMirroredLqtYuan
                    cachedWallet = WeChatRealDataProvider.WalletSnapshot(
                        balanceText = curBal?.let { formatMoney(it) } ?: cachedWallet.balanceText.takeIf { cachedWallet.loaded } ?: "¥0.00",
                        lqtText = curLqt?.let { formatMoney(it) } ?: cachedWallet.lqtText.takeIf { cachedWallet.loaded } ?: "¥0.00",
                        loaded = true
                    )
                    saveWalletCacheToDisk(appCtx, userKey, curBal, curLqt)
                    DxLog.i(TAG, "Wallet balances mirrored from ${activity.javaClass.simpleName} (hasBal=${foundBal != null}, hasLqt=${foundLqt != null})")
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun isDescendantOf(child: android.view.View, ancestor: ViewGroup): Boolean {
        var cur: android.view.ViewParent? = child.parent
        var hops = 0
        while (cur != null && hops++ < 6) {
            if (cur === ancestor) return true
            cur = cur.parent
        }
        return false
    }

    private fun resolveCurrentAccountKey(ctx: Context): String {
        WeChatAvatarAndProfileProvider.currentCachedUsername()?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            val prefs = ctx.getSharedPreferences("com.tencent.mm_preferences", Context.MODE_PRIVATE)
            (prefs.getString("login_weixin_username", null)
                ?: prefs.getString("login_user_name", null)
                ?: "").trim()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun hydrateWalletCacheFromDisk(ctx: Context, userKey: String) {
        walletCacheHydrated = true
        cachedWalletUsername = userKey
        uiMirroredBalanceYuan = null
        uiMirroredLqtYuan = null
        cachedWallet = WeChatRealDataProvider.WalletSnapshot("--", "--", loaded = false)
        try {
            val f = File(ctx.filesDir, WALLET_CACHE_FILE)
            if (!f.isFile) return
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val savedUser = obj.optString("u", "")
            if (userKey.isNotEmpty() && savedUser.isNotEmpty() && savedUser != userKey) return
            val bal = if (obj.has("bal") && !obj.isNull("bal")) obj.optDouble("bal", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 } else null
            val lqt = if (obj.has("lqt") && !obj.isNull("lqt")) obj.optDouble("lqt", Double.NaN).takeIf { !it.isNaN() && it >= 0.0 } else null
            if (bal != null || lqt != null) {
                uiMirroredBalanceYuan = bal
                uiMirroredLqtYuan = lqt
                cachedWallet = WeChatRealDataProvider.WalletSnapshot(
                    balanceText = bal?.let { formatMoney(it) } ?: "¥0.00",
                    lqtText = lqt?.let { formatMoney(it) } ?: "¥0.00",
                    loaded = true
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveWalletCacheToDisk(ctx: Context, userKey: String, bal: Double?, lqt: Double?) {
        try {
            val obj = JSONObject().put("u", userKey).put("ts", System.currentTimeMillis())
            if (bal != null) obj.put("bal", bal)
            if (lqt != null) obj.put("lqt", lqt)
            File(ctx.filesDir, WALLET_CACHE_FILE).writeText(obj.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    private fun logWalletDiagThrottled(msg: String, warn: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (now - lastWalletDiagLogMs < 1500L) return
        lastWalletDiagLogMs = now
        if (warn) DxLog.w(TAG, msg) else DxLog.i(TAG, msg)
    }

    fun getCachedCashflow(ctx: Context? = null): WeChatRealDataProvider.CashflowSnapshot {
        if (ctx != null) {
            val appCtx = ctx.applicationContext
            val userKey = resolveCurrentAccountKey(appCtx)
            if (!cashflowCacheHydrated || (userKey.isNotEmpty() && cachedCashflowUser != userKey)) {
                hydrateCashflowCacheFromDisk(appCtx, userKey)
            }
        }
        return cachedCashflow
    }

    fun refreshCashflowAsync(
        ctx: Context,
        force: Boolean = false,
        onUpdated: (WeChatRealDataProvider.CashflowSnapshot) -> Unit
    ) {
        val appCtx = ctx.applicationContext
        val userKey = resolveCurrentAccountKey(appCtx)
        if (!cashflowCacheHydrated || (userKey.isNotEmpty() && cachedCashflowUser != userKey)) {
            hydrateCashflowCacheFromDisk(appCtx, userKey)
        }
        val now = System.currentTimeMillis()
        if (!force && cachedCashflow.loaded && (now - lastCashflowFetchMs) < 120_000L) {
            WeChatRealDataProvider.mainHandler.post { onUpdated(cachedCashflow) }
            return
        }
        if (cashflowFetching) {
            if (cachedCashflow.loaded) WeChatRealDataProvider.mainHandler.post { onUpdated(cachedCashflow) }
            return
        }
        cashflowFetching = true
        WeChatRealDataProvider.ioPool.execute {
            try {
                val snap = queryRealWeChatCashflow7d()
                if (snap != null) {
                    cachedCashflow = snap
                    lastCashflowFetchMs = System.currentTimeMillis()
                    saveCashflowCacheToDisk(appCtx, userKey, snap)
                    DxLog.i(
                        TAG,
                        String.format(
                            Locale.US,
                            "7d cashflow synced: tx=%d, synced=true",
                            snap.txCount
                        )
                    )
                    WeChatRealDataProvider.mainHandler.post { onUpdated(snap) }
                } else {
                    WeChatRealDataProvider.mainHandler.post { onUpdated(cachedCashflow) }
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "refreshCashflowAsync failed: ${t.message}")
                WeChatRealDataProvider.mainHandler.post { onUpdated(cachedCashflow) }
            } finally {
                cashflowFetching = false
            }
        }
    }

    private fun buildEmptyCashflow7d(loaded: Boolean): WeChatRealDataProvider.CashflowSnapshot {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val pts = ArrayList<WeChatRealDataProvider.DailyCashflowPoint>(7)
        for (i in 6 downTo 0) {
            val dCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -i) }
            val label = if (i == 0) "今日" else "${dCal.get(Calendar.DAY_OF_MONTH)}日"
            pts.add(WeChatRealDataProvider.DailyCashflowPoint(label, 0.0, 0.0))
        }
        return WeChatRealDataProvider.CashflowSnapshot(pts, 0.0, 0.0, 0, loaded)
    }

    private fun queryRealWeChatCashflow7d(): WeChatRealDataProvider.CashflowSnapshot? {
        val (db, rawQuery) = WeChatRealDataProvider.obtainContactDbAndRawQuery() ?: return null
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val todayStartMs = cal.timeInMillis
        val startMs = todayStartMs - 6L * 24L * 3600L * 1000L

        val dayStarts = LongArray(7) { idx -> startMs + idx * 24L * 3600L * 1000L }
        val dayLabels = Array(7) { idx ->
            if (idx == 6) "今日"
            else {
                val c = Calendar.getInstance().apply { timeInMillis = dayStarts[idx] }
                "${c.get(Calendar.DAY_OF_MONTH)}日"
            }
        }
        val incomes = DoubleArray(7)
        val expenses = DoubleArray(7)
        var txCount = 0

        val sql = "SELECT createTime, type, isSend, talker, content FROM message " +
            "WHERE createTime >= $startMs AND (" +
            "talker = 'gh_3dfda90e39d6' OR type = 419430449 OR type = 436207665" +
            ") ORDER BY createTime ASC LIMIT 600"

        try {
            val cursor = rawQuery.invoke(db, sql, null) as? android.database.Cursor ?: return null
            cursor.use { c ->
                while (c.moveToNext()) {
                    val ts = c.getLong(0)
                    val msgType = c.getInt(1)
                    val isSend = c.getInt(2)
                    val talker = c.getString(3).orEmpty()
                    val content = c.getString(4).orEmpty()
                    val parsed = parseWeChatPayMessageAmount(talker, msgType, isSend, content) ?: continue
                    val dayIdx = ((ts - startMs) / (24L * 3600L * 1000L)).toInt().coerceIn(0, 6)
                    if (parsed.first) {
                        incomes[dayIdx] += parsed.second
                    } else {
                        expenses[dayIdx] += parsed.second
                    }
                    txCount++
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "queryRealWeChatCashflow7d SQL error: ${t.message}")
            return null
        }

        val pts = (0 until 7).map { i ->
            WeChatRealDataProvider.DailyCashflowPoint(dayLabels[i], incomes[i], expenses[i])
        }
        return WeChatRealDataProvider.CashflowSnapshot(
            days = pts,
            totalIncomeYuan = incomes.sum(),
            totalExpenseYuan = expenses.sum(),
            txCount = txCount,
            loaded = true
        )
    }

    internal fun parseWeChatPayMessageAmount(
        talker: String,
        msgType: Int,
        isSend: Int,
        content: String
    ): Pair<Boolean, Double>? {
        if (content.isBlank()) return null

        val feeTag = Regex("<feedesc>(?:<!\\[CDATA\\[)?\\s*[¥￥]?\\s*([\\d,]+(?:\\.\\d{1,2})?)").find(content)
            ?.groupValues?.getOrNull(1)
        val yenMatch = feeTag ?: Regex("[¥￥]\\s*([\\d,]+(?:\\.\\d{1,2})?)").find(content)
            ?.groupValues?.getOrNull(1)
        val yuan = yenMatch?.replace(",", "")?.toDoubleOrNull() ?: return null
        if (yuan <= 0.0 || yuan > 5_000_000.0) return null

        if (talker == "gh_3dfda90e39d6") {

            if (content.contains("免费提现") || content.contains("记账本") || content.contains("支付分") || content.contains("安全提醒")) {
                return null
            }
            val isIncome = content.contains("收款到账") ||
                content.contains("二维码收款") ||
                content.contains("收款通知") ||
                content.contains("退款到账") ||
                content.contains("退款成功") ||
                content.contains("退回通知") ||
                content.contains("入账通知") ||
                content.contains("收款金额")
            val isExpense = !isIncome && (
                content.contains("支付凭证") ||
                    content.contains("付款金额") ||
                    content.contains("支付成功") ||
                    content.contains("扣费凭证") ||
                    content.contains("自动扣费") ||
                    content.contains("消费") ||
                    content.contains("付款")
                )
            return when {
                isIncome -> true to yuan
                isExpense -> false to yuan
                else -> null
            }
        }

        if (msgType == 419430449) {
            val subType = Regex("<paysubtype>(\\d+)</paysubtype>").find(content)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (subType != null && subType != 1) return null
            return (isSend == 0) to yuan
        }

        return null
    }

    private fun hydrateCashflowCacheFromDisk(ctx: Context, userKey: String) {
        cashflowCacheHydrated = true
        cachedCashflowUser = userKey
        try {
            val f = File(ctx.filesDir, CASHFLOW_CACHE_FILE)
            if (!f.isFile) return
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val savedUser = obj.optString("user", "")
            if (userKey.isNotEmpty() && savedUser.isNotEmpty() && savedUser != userKey) return
            val arr = obj.optJSONArray("days") ?: return
            if (arr.length() != 7) return
            val pts = ArrayList<WeChatRealDataProvider.DailyCashflowPoint>(7)
            for (i in 0 until 7) {
                val d = arr.optJSONObject(i) ?: return
                pts.add(
                    WeChatRealDataProvider.DailyCashflowPoint(
                        d.optString("l", ""),
                        d.optDouble("in", 0.0),
                        d.optDouble("out", 0.0)
                    )
                )
            }
            cachedCashflow = WeChatRealDataProvider.CashflowSnapshot(
                days = pts,
                totalIncomeYuan = obj.optDouble("totalIn", 0.0),
                totalExpenseYuan = obj.optDouble("totalOut", 0.0),
                txCount = obj.optInt("txCount", 0),
                loaded = true
            )
            lastCashflowFetchMs = obj.optLong("updatedAtMs", 0L)
        } catch (_: Throwable) {
        }
    }

    private fun saveCashflowCacheToDisk(
        ctx: Context,
        userKey: String,
        snap: WeChatRealDataProvider.CashflowSnapshot
    ) {
        try {
            val arr = org.json.JSONArray()
            for (pt in snap.days) {
                arr.put(JSONObject().put("l", pt.dayLabel).put("in", pt.incomeYuan).put("out", pt.expenseYuan))
            }
            val obj = JSONObject()
                .put("user", userKey)
                .put("totalIn", snap.totalIncomeYuan)
                .put("totalOut", snap.totalExpenseYuan)
                .put("txCount", snap.txCount)
                .put("days", arr)
                .put("updatedAtMs", System.currentTimeMillis())
            File(ctx.filesDir, CASHFLOW_CACHE_FILE).writeText(obj.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    private fun obtainWalletCoreServiceAndManager(cl: ClassLoader): Triple<Any?, Any?, String> {
        val mgrCandidates = WeChatRealDataProvider.findClassesForTag("WalletUserInfoManger")
        val serviceCandidates = WeChatRealDataProvider.findClassesForTag("WalletCoreService")
        val smCandidates = WeChatRealDataProvider.findClassesForTag("ServiceManager")
        val kernelCandidates = (WeChatRealDataProvider.findClassesForTag("MMKernel") + listOf("com.tencent.mm.kernel.h", "com.tencent.mm.kernel.g")).distinct()
        val diagPrefix = "tagMgr=${mgrCandidates.size}, tagSvc=${serviceCandidates.size}, tagSm=${smCandidates.size}"
        if (mgrCandidates.isEmpty() || serviceCandidates.isEmpty() || (smCandidates.isEmpty() && kernelCandidates.isEmpty())) {
            return Triple(null, null, "$diagPrefix, svcFound=false, mgrFound=false")
        }

        val mgrClasses = mgrCandidates.mapNotNull { try { Class.forName(it, false, cl) } catch (_: Throwable) { null } }

        val lookupMethods = WeChatRealDataProvider.collectServiceLookupMethods(cl, smCandidates + kernelCandidates)

        var foundSvc: Any? = null
        for (svcName in serviceCandidates) {
            val svcCls = try { Class.forName(svcName, false, cl) } catch (_: Throwable) { continue }
            var svcInstance: Any? = null
            val queryTargets = ArrayList<Class<*>>().apply {
                add(svcCls)
                addAll(WeChatRealDataProvider.collectAllInterfaces(svcCls))
            }
            outer@ for (lookup in lookupMethods) {
                for (qCls in queryTargets) {
                    if (lookup.returnType != Any::class.java && !lookup.returnType.isAssignableFrom(qCls)) continue
                    val res = try { lookup.invoke(null, qCls) } catch (_: Throwable) { null } ?: continue
                    if (svcCls.isInstance(res)) {
                        svcInstance = res
                        break@outer
                    }
                }
            }

            if (svcInstance == null) {
                for (m in svcCls.declaredMethods) {
                    if (Modifier.isStatic(m.modifiers) && m.parameterTypes.isEmpty() && svcCls.isAssignableFrom(m.returnType)) {
                        m.isAccessible = true
                        svcInstance = try { m.invoke(null) } catch (_: Throwable) { null }
                        if (svcInstance != null) break
                    }
                }
            }
            if (svcInstance != null && foundSvc == null) foundSvc = svcInstance

            var cur: Class<*>? = svcInstance?.javaClass ?: svcCls
            while (cur != null && cur != Any::class.java) {
                for (m in cur.declaredMethods) {
                    if (m.parameterTypes.isNotEmpty()) continue
                    if (!mgrClasses.any { it.isAssignableFrom(m.returnType) }) continue
                    val isStatic = Modifier.isStatic(m.modifiers)
                    if (!isStatic && svcInstance == null) continue
                    m.isAccessible = true
                    val res = try { m.invoke(if (isStatic) null else svcInstance) } catch (_: Throwable) { null }
                    if (res != null) {
                        return Triple(foundSvc ?: svcInstance, res, "$diagPrefix, svcFound=${foundSvc != null}, mgrFound=true")
                    }
                }
                if (svcInstance != null) {
                    for (f in cur.declaredFields) {
                        if (Modifier.isStatic(f.modifiers)) continue
                        if (!mgrClasses.any { it.isAssignableFrom(f.type) }) continue
                        f.isAccessible = true
                        val res = try { f.get(svcInstance) } catch (_: Throwable) { null }
                        if (res != null) {
                            return Triple(foundSvc ?: svcInstance, res, "$diagPrefix, svcFound=true, mgrFound=true")
                        }
                    }
                }
                cur = cur.superclass
            }
        }

        for (mgrCls in mgrClasses) {
            for (m in mgrCls.declaredMethods) {
                if (Modifier.isStatic(m.modifiers) && m.parameterTypes.isEmpty() && mgrCls.isAssignableFrom(m.returnType)) {
                    m.isAccessible = true
                    val res = try { m.invoke(null) } catch (_: Throwable) { null }
                    if (res != null) {
                        return Triple(foundSvc, res, "$diagPrefix, svcFound=${foundSvc != null}, mgrFound=true(static)")
                    }
                }
            }
            for (lookup in lookupMethods) {
                val res = try { lookup.invoke(null, mgrCls) } catch (_: Throwable) { null }
                if (res != null && mgrCls.isInstance(res)) {
                    return Triple(foundSvc, res, "$diagPrefix, svcFound=${foundSvc != null}, mgrFound=true(lookup)")
                }
            }
        }

        return Triple(foundSvc, null, "$diagPrefix, lookups=${lookupMethods.size}, svcFound=${foundSvc != null}, mgrFound=false")
    }

    private fun collectBankcardsFromFields(host: Any, bankcardCls: Class<*>, out: MutableList<Any>) {
        var cur: Class<*>? = host.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                try {
                    f.isAccessible = true
                    val v = f.get(host) ?: continue
                    if (bankcardCls.isInstance(v)) {
                        if (out.none { it === v }) out.add(v)
                    } else if (v is Collection<*>) {
                        for (item in v) {
                            if (item != null && bankcardCls.isInstance(item) && out.none { it === item }) {
                                out.add(item)
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }
    }

    private fun hydrateManagerViaGetters(mgr: Any, bankcardCls: Class<*>?, outCards: MutableList<Any>): Any? {
        var foundUserInfo: Any? = null
        var cur: Class<*>? = mgr.javaClass
        while (cur != null && cur != Any::class.java) {
            for (m in cur.declaredMethods) {
                if (Modifier.isStatic(m.modifiers) || m.parameterTypes.isNotEmpty()) continue
                val rt = m.returnType
                if (rt == Void.TYPE || rt.isPrimitive || rt == String::class.java || rt == Any::class.java) continue
                val isBankcardRet = bankcardCls != null && bankcardCls.isAssignableFrom(rt)
                val isCollectionRet = Collection::class.java.isAssignableFrom(rt)
                val isUserInfoRet = !isBankcardRet && !isCollectionRet &&
                    (hasFieldNamed(rt, "field_wallet_balance") || hasFieldNamed(rt, "field_is_reg"))
                if (!isBankcardRet && !isCollectionRet && !isUserInfoRet) continue
                try {
                    m.isAccessible = true
                    val res = m.invoke(mgr) ?: continue
                    when {
                        isBankcardRet -> {
                            if (outCards.none { it === res }) outCards.add(res)
                        }
                        isCollectionRet && bankcardCls != null && res is Collection<*> -> {
                            for (item in res) {
                                if (item != null && bankcardCls.isInstance(item) && outCards.none { it === item }) {
                                    outCards.add(item)
                                }
                            }
                        }
                        isUserInfoRet -> {
                            if (foundUserInfo == null) foundUserInfo = res
                        }
                    }
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }
        return foundUserInfo
    }

    private fun probeWalletServiceStorages(svcInstance: Any, bankcardCls: Class<*>?): Pair<Any?, List<Any>> {
        var foundUserInfo: Any? = null
        val foundCards = ArrayList<Any>()
        val storages = ArrayList<Any>()
        var cur: Class<*>? = svcInstance.javaClass
        while (cur != null && cur != Any::class.java) {
            for (m in cur.declaredMethods) {
                if (Modifier.isStatic(m.modifiers) || m.parameterTypes.isNotEmpty()) continue
                val rt = m.returnType
                if (rt == Void.TYPE || rt.isPrimitive || rt == String::class.java || rt == Any::class.java) continue
                if (!rt.name.startsWith("com.tencent.mm.") && !rt.name.contains("wallet", ignoreCase = true)) {

                    val hasWalletGetter = rt.declaredMethods.any { sm ->
                        !Modifier.isStatic(sm.modifiers) && sm.parameterTypes.isEmpty() && (
                            (bankcardCls != null && bankcardCls.isAssignableFrom(sm.returnType)) ||
                                Collection::class.java.isAssignableFrom(sm.returnType) ||
                                hasFieldNamed(sm.returnType, "field_wallet_balance")
                            )
                    }
                    if (!hasWalletGetter) continue
                }
                val hasWalletGetter = rt.declaredMethods.any { sm ->
                    !Modifier.isStatic(sm.modifiers) && sm.parameterTypes.isEmpty() && (
                        (bankcardCls != null && bankcardCls.isAssignableFrom(sm.returnType)) ||
                            Collection::class.java.isAssignableFrom(sm.returnType) ||
                            hasFieldNamed(sm.returnType, "field_wallet_balance")
                        )
                }
                if (!hasWalletGetter) continue
                try {
                    m.isAccessible = true
                    val st = m.invoke(svcInstance) ?: continue
                    if (storages.none { it === st }) storages.add(st)
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }

        for (st in storages) {
            val ui = hydrateManagerViaGetters(st, bankcardCls, foundCards)
            if (foundUserInfo == null && ui != null) foundUserInfo = ui
        }
        return foundUserInfo to foundCards
    }

    private fun extractLqtFromUserInfo(userInfo: Any): Double? {
        val moneyRegex = Regex("(\\d[\\d,]*(?:\\.\\d{1,2})?)")
        val decimalRegex = Regex("\\b(\\d[\\d,]*\\.\\d{2})\\b")
        var cur: Class<*>? = userInfo.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                val name = f.name.lowercase(Locale.US)
                if (!name.contains("lqt")) continue
                try {
                    f.isAccessible = true
                    val v = f.get(userInfo) ?: continue
                    if (v is Number && (name.contains("balance") || name.contains("amount") || name.contains("money") || name.contains("total"))) {
                        val l = v.toLong()
                        if (l >= 0L) return if (v is Double || v is Float) v.toDouble() else l / 100.0
                    } else if (v is String && v.isNotBlank()) {
                        val m = if (v.contains("¥") || v.contains("￥") || v.contains("元")) {
                            moneyRegex.find(v)
                        } else {
                            decimalRegex.find(v)
                        }
                        val d = m?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()
                        if (d != null && d >= 0.0) return d
                    }
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun extractBankcardBalanceYuan(card: Any): Double? {

        var best: Double? = null
        var cur: Class<*>? = card.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                val n = f.name.lowercase(Locale.US)
                if (n.contains("quota") || n.contains("limit") || n.contains("fee") || n.contains("rate")) continue
                if (f.type == Double::class.javaPrimitiveType || f.type == Double::class.javaObjectType) {
                    try {
                        f.isAccessible = true
                        val d = (f.get(card) as? Number)?.toDouble() ?: continue
                        if (!d.isNaN() && !d.isInfinite() && d >= 0.0 && d < 100_000_000.0) {

                            val isDeclaredOnBankcard = cur.name.endsWith(".Bankcard") && !n.startsWith("field_")
                            if (isDeclaredOnBankcard) {
                                return d
                            }
                            if (d > 0.0 && (best == null || best == 0.0)) {
                                best = d
                            } else if (best == null) {
                                best = d
                            }
                        }
                    } catch (_: Throwable) {
                    }
                } else if ((f.type == Long::class.javaPrimitiveType || f.type == Long::class.javaObjectType) &&
                    n.contains("balance")
                ) {
                    try {
                        f.isAccessible = true
                        val l = (f.get(card) as? Number)?.toLong() ?: continue
                        if (l >= 0L && l < 10_000_000_000L) {
                            val yuan = l / 100.0
                            if (yuan > 0.0 && (best == null || best == 0.0)) best = yuan
                            else if (best == null) best = yuan
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            cur = cur.superclass
        }
        return best
    }

    private fun findWalletUserInfoOnManager(mgr: Any): Any? {
        var cur: Class<*>? = mgr.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                try {
                    f.isAccessible = true
                    val v = f.get(mgr) ?: continue

                    if (hasFieldNamed(v.javaClass, "field_wallet_balance") || hasFieldNamed(v.javaClass, "field_is_reg")) {
                        return v
                    }
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun hasFieldNamed(cls: Class<*>, name: String): Boolean {
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            try {
                cur.getDeclaredField(name)
                return true
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        return false
    }

    private fun readStringField(obj: Any, name: String): String? {
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField(name)
                f.isAccessible = true
                return f.get(obj) as? String
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun readNumberField(obj: Any, name: String): Number? {
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField(name)
                f.isAccessible = true
                return f.get(obj) as? Number
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun formatMoney(yuan: Double): String = String.format(Locale.US, "¥%.2f", yuan)
}
