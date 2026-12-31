package com.example.dx.feature.sns

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.widget.Toast
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.feature.globalBg.WeChatRealDataProvider
import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.LinkedList
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SnsNoAutoplayFeature : BaseDxFeature() {
    override val key = "sns_no_autoplay"
    override val displayName = "取消朋友圈自动播放"
    override val description = "朋友圈滚动空闲/拖拽时跳过视频自动播放触发"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("sns-no-autoplay.scroll")?.executable ?: return 0
        ctx.hooker.hook(key, "dx.sns-no-autoplay.scroll", exec) { chain ->
            val state = (chain.args.getOrNull(2) as? Number)?.toInt() ?: -1
            if (state == 0 || state == 1) {
                DxLog.d("SnsNoAutoplay", "Skipped ImproveMainUIC.onScrollStateChangedInMain state=$state")
                return@hook null
            }
            chain.proceed()
        }
        return 1
    }
}

class SnsNoDeleteFeature : BaseDxFeature() {
    override val key = "sns_no_delete"
    override val displayName = "朋友圈删除拦截"
    override val description = "全链路拦截好友删朋友圈与删评论（时间线/相册/详情/实时推送），保留原动态并标记提示"

    data class WindowRow(val snsId: Long, val userName: String, val createTime: Int)

    data class FriendCacheSummary(
        val userName: String,
        val totalCount: Int,
        val hiddenCount: Int,
        val protectedCount: Int,
        val latestCreateTime: Int,
        val oldestCreateTime: Int,
        val displayName: String = userName,
        val alias: String = ""
    )

    data class ExportArchiveResult(
        val success: Boolean,
        val imagePath: String = "",
        val textPath: String = "",
        val exportedCount: Int = 0,
        val error: String? = null
    )

    data class CachedMomentItem(
        val snsId: Long,
        val userName: String,
        val createTime: Int,
        val type: Int,
        val sourceType: Int,
        val previewText: String,
        val isHidden: Boolean,
        val isProtected: Boolean
    )

    data class CacheRecoverResult(
        val scannedUsers: Int,
        val recoveredCount: Int,
        val alreadyProtectedCount: Int,
        val error: String? = null
    )

    companion object {
        private const val TAG = "SnsNoDelete"
        private const val STORE_FILENAME = "sns_deleted_ids.txt"
        private const val RECOVERED_FILENAME = "sns_recovered_ids.txt"
        private const val TOAST_COOLDOWN_MS = 2500L
        private const val AUTO_RECOVER_USER_COOLDOWN_MS = 15_000L

        val blockedCount = AtomicInteger(0)

        @Volatile
        var lastBlockedSummary: String = ""
            private set

        @Volatile
        private var storeFile: File? = null

        @Volatile
        private var recoveredStoreFile: File? = null

        @Volatile
        private var lastToastAt: Long = 0L

        private val deletedSnsIds: MutableSet<Long> =
            Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())

        private val recoveredSnsIds: MutableSet<Long> =
            Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())

        private val deletedUserById = ConcurrentHashMap<Long, String>()

        private val upgradedUserPageIds: MutableSet<Long> =
            Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())

        private val lastAutoRecoverByUser = ConcurrentHashMap<String, Long>()

        @Volatile
        private var storageRef: java.lang.ref.WeakReference<Any>? = null

        @Volatile
        private var storageClassRef: Class<*>? = null

        @Volatile
        private var hostClassLoaderRef: ClassLoader? = null

        private val dbUpgradeGuard = ThreadLocal<Boolean>()

        private val pendingWindowRows = ThreadLocal<List<WindowRow>>()

        @Volatile private var f2DbField: Field? = null
        @Volatile private var r2RawQueryMethod: Method? = null
        @Volatile private var r2ExecSqlMethod: Method? = null
        @Volatile private var f2GetByLocalMethod: Method? = null
        @Volatile private var snsIdFieldSnsInfo: Field? = null
        @Volatile private var snsIdFieldImprove: Field? = null
        @Volatile private var userNameFieldSnsInfo: Field? = null
        @Volatile private var sourceTypeFieldSnsInfo: Field? = null
        @Volatile private var isAdFieldSnsInfo: Field? = null
        @Volatile private var snsObjectIdField: Field? = null
        @Volatile private var snsObjectCreateTimeField: Field? = null
        @Volatile private var tloContentDescField: Field? = null

        fun trackedDeletedCount(): Int = deletedSnsIds.size

        fun trackedRecoveredCount(): Int = recoveredSnsIds.size

        fun clearTrackedDeletedIds() {
            deletedSnsIds.clear()
            recoveredSnsIds.clear()
            deletedUserById.clear()
            upgradedUserPageIds.clear()
            lastAutoRecoverByUser.clear()
            blockedCount.set(0)
            lastBlockedSummary = ""
            try {
                storeFile?.writeText("", Charsets.UTF_8)
                recoveredStoreFile?.writeText("", Charsets.UTF_8)
            } catch (_: Throwable) {
            }
            DxLog.i(TAG, "Cleared persisted deleted & recovered SNS IDs")
        }

        fun bindStorageHints(classLoader: ClassLoader?, storageClass: Class<*>?, dataDir: File?) {
            if (classLoader != null) hostClassLoaderRef = classLoader
            if (storageClass != null) storageClassRef = storageClass
            if (dataDir != null && (storeFile == null || recoveredStoreFile == null)) {
                loadPersistedIds(dataDir)
            }
        }

        internal fun escapeSqlLiteral(raw: String): String =
            raw.replace("'", "''")

        internal fun momentTypeLabel(type: Int): String = when (type) {
            1 -> "图文"
            2 -> "纯文字"
            3 -> "链接"
            4 -> "音乐"
            5, 15 -> "视频"
            28, 34 -> "视频号"
            else -> "动态#$type"
        }

        internal fun formatEpochSeconds(sec: Int): String {
            if (sec <= 0) return "--"
            return try {
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(sec.toLong() * 1000L))
            } catch (_: Throwable) {
                "--"
            }
        }

        internal fun formatEpochDate(sec: Int): String {
            if (sec <= 0) return "--"
            return try {
                SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(sec.toLong() * 1000L))
            } catch (_: Throwable) {
                "--"
            }
        }

        internal fun extractReadablePreviewFromContentBlob(blob: ByteArray?, type: Int): String {
            val typeTag = "[${momentTypeLabel(type)}]"
            if (blob == null || blob.isEmpty()) return typeTag

            val candidates = ArrayList<String>(4)
            var idx = 0
            val len = blob.size
            var steps = 0
            while (idx < len && steps < 256) {
                steps++

                var tag = 0L
                var shift = 0
                while (idx < len && shift < 35) {
                    val b = blob[idx++].toInt() and 0xFF
                    tag = tag or ((b and 0x7F).toLong() shl shift)
                    if ((b and 0x80) == 0) break
                    shift += 7
                }
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x7L).toInt()
                when (wireType) {
                    0 -> {
                        while (idx < len && (blob[idx++].toInt() and 0x80) != 0) {}
                    }
                    1 -> idx += 8
                    5 -> idx += 4
                    2 -> {
                        var slen = 0
                        var sShift = 0
                        while (idx < len && sShift < 28) {
                            val b = blob[idx++].toInt() and 0xFF
                            slen = slen or ((b and 0x7F) shl sShift)
                            if ((b and 0x80) == 0) break
                            sShift += 7
                        }
                        if (slen < 0 || idx + slen > len) break
                        if (slen in 2..600) {
                            val slice = try {
                                String(blob, idx, slen, Charsets.UTF_8).trim()
                            } catch (_: Throwable) {
                                ""
                            }
                            if (isHumanCaptionCandidate(slice)) {

                                if (fieldNum == 5) {
                                    val clipped = if (slice.length > 72) slice.take(72) + "…" else slice
                                    return "$typeTag $clipped"
                                }
                                candidates.add(slice)
                            }
                        }
                        idx += slen
                    }
                    else -> break
                }
            }

            val best = candidates.firstOrNull { it.any { ch -> ch.code >= 0x4E00 } }
                ?: candidates.firstOrNull()
            return if (best.isNullOrBlank()) {
                typeTag
            } else {
                val clipped = if (best.length > 72) best.take(72) + "…" else best
                "$typeTag $clipped"
            }
        }

        private fun isHumanCaptionCandidate(s: String): Boolean {
            if (s.length < 2) return false
            if (s.startsWith("http://", ignoreCase = true) ||
                s.startsWith("https://", ignoreCase = true) ||
                s.startsWith("wxid_", ignoreCase = true) ||
                s.startsWith("sns_", ignoreCase = true) ||
                s.startsWith("wxa", ignoreCase = true) ||
                s.startsWith("<") ||
                s.endsWith(".jpg", ignoreCase = true) ||
                s.endsWith(".png", ignoreCase = true) ||
                s.endsWith(".mp4", ignoreCase = true)
            ) {
                return false
            }
            var controlCnt = 0
            var printableCnt = 0
            for (ch in s) {
                val code = ch.code
                if (code == 0xFFFD || (code < 0x20 && ch != '\n' && ch != '\r' && ch != '\t')) {
                    controlCnt++
                } else if (!ch.isWhitespace()) {
                    printableCnt++
                }
            }
            if (controlCnt > 0 || printableCnt < 2) return false

            if (s.length >= 16 && s.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == '_' || it == '-' }) {
                return false
            }
            if (s.all { it.isDigit() || it == '.' || it == '-' || it == '_' }) return false
            return true
        }

        internal fun buildRecoverFriendCacheSql(snsIds: Collection<Long>): String? =
            buildEnsureVisibilitySql(snsIds)

        private fun resolveActiveStorage(): Any? {
            storageRef?.get()?.let { return it }
            val storageCls = storageClassRef ?: return null
            val cl = hostClassLoaderRef ?: WeChatRealDataProvider.currentHostClassLoader() ?: storageCls.classLoader
            val candidates = LinkedHashSet<String>()
            candidates.addAll(WeChatRealDataProvider.resolveTagCandidates("MicroMsg.SnsCore"))
            candidates.addAll(WeChatRealDataProvider.resolveTagCandidates("com.tencent.mm.plugin.sns.model.SnsCore"))
            for (clsName in candidates) {
                try {
                    val coreCls = Class.forName(clsName, false, cl)
                    for (m in coreCls.declaredMethods) {
                        if (!Modifier.isStatic(m.modifiers)) continue
                        if (m.parameterTypes.isNotEmpty()) continue
                        if (storageCls.isAssignableFrom(m.returnType)) {
                            m.isAccessible = true
                            val inst = m.invoke(null)
                            if (inst != null) {
                                storageRef = java.lang.ref.WeakReference(inst)
                                DxLog.i(TAG, "Resolved live SnsInfoStorage via SnsCore (${coreCls.name}#${m.name})")
                                return inst
                            }
                        }
                    }
                } catch (t: Throwable) {
                    DxLog.d(TAG, "SnsCore candidate $clsName lookup failed: ${t.message}")
                }
            }
            DxLog.w(TAG, "resolveActiveStorage failed (candidates=${candidates.size}, storageCls=${storageCls.name})")
            return null
        }

        private fun obtainDbAndRawQuery(storage: Any): Pair<Any, Method>? {
            val dbField = f2DbField ?: findDbField(storage.javaClass)?.also { f2DbField = it } ?: return null
            val r2 = try {
                dbField.get(storage)
            } catch (_: Throwable) {
                null
            } ?: return null
            val rawQuery = r2RawQueryMethod?.takeIf { it.declaringClass.isInstance(r2) }
                ?: findRawQueryMethod(r2.javaClass)?.also { r2RawQueryMethod = it }
                ?: return null
            return r2 to rawQuery
        }

        private fun obtainDbAndExecSql(storage: Any): Pair<Any, Method>? {
            val dbField = f2DbField ?: findDbField(storage.javaClass)?.also { f2DbField = it } ?: return null
            val r2 = try {
                dbField.get(storage)
            } catch (_: Throwable) {
                null
            } ?: return null
            val execSql = r2ExecSqlMethod?.takeIf { it.declaringClass.isInstance(r2) }
                ?: findExecSqlMethod(r2.javaClass)?.also { r2ExecSqlMethod = it }
                ?: return null
            return r2 to execSql
        }

        private fun findDbField(cls: Class<*>): Field? {
            try {
                val f = cls.getDeclaredField("d")
                f.isAccessible = true
                return f
            } catch (_: Throwable) {
            }
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java) {
                for (f in cur.declaredFields) {
                    if (findRawQueryMethod(f.type) != null) {
                        f.isAccessible = true
                        return f
                    }
                }
                cur = cur.superclass
            }
            return null
        }

        private fun findRawQueryMethod(cls: Class<*>): Method? {
            try {
                val m = cls.getDeclaredMethod("B", String::class.java, Array<String>::class.java)
                m.isAccessible = true
                return m
            } catch (_: Throwable) {
            }
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java) {
                for (m in cur.declaredMethods) {
                    val p = m.parameterTypes
                    if (p.size == 2 && p[0] == String::class.java && p[1] == Array<String>::class.java &&
                        Cursor::class.java.isAssignableFrom(m.returnType)
                    ) {
                        m.isAccessible = true
                        return m
                    }
                }
                cur = cur.superclass
            }
            return null
        }

        private fun findExecSqlMethod(cls: Class<*>): Method? {
            try {
                val m = cls.getDeclaredMethod("A", String::class.java, String::class.java)
                m.isAccessible = true
                return m
            } catch (_: Throwable) {
            }
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java) {
                for (m in cur.declaredMethods) {
                    val p = m.parameterTypes
                    if (p.size == 2 && p[0] == String::class.java && p[1] == String::class.java &&
                        m.returnType == Boolean::class.javaPrimitiveType
                    ) {
                        m.isAccessible = true
                        return m
                    }
                }
                cur = cur.superclass
            }
            return null
        }

        fun listCachedFriends(query: String = "", limit: Int = 120): Pair<List<FriendCacheSummary>, String?> {
            val storage = resolveActiveStorage()
                ?: return emptyList<FriendCacheSummary>() to "请先打开一次微信「朋友圈」以初始化本地缓存数据库"
            val (r2, rawQuery) = obtainDbAndRawQuery(storage)
                ?: return emptyList<FriendCacheSummary>() to "无法访问本地 SnsInfo 数据库句柄"

            val q = query.trim().lowercase(Locale.ROOT)
            val fetchLimit = if (q.isNotEmpty()) 400 else limit.coerceIn(10, 300)
            val sql = "SELECT userName, COUNT(*) AS totalCnt, " +
                "SUM(CASE WHEN (sourceType & 8) = 0 THEN 1 ELSE 0 END) AS hiddenCnt, " +
                "MAX(createTime) AS latestTs, MIN(createTime) AS oldestTs " +
                "FROM SnsInfo " +
                "WHERE snsId != 0 AND userName != '' AND type != 21 " +
                "GROUP BY userName " +
                "ORDER BY hiddenCnt DESC, totalCnt DESC " +
                "LIMIT $fetchLimit"

            return try {
                val cursor = rawQuery.invoke(r2, sql, null) as? Cursor
                    ?: return emptyList<FriendCacheSummary>() to "查询本地缓存返回空游标"
                val rawList = ArrayList<FriendCacheSummary>(48)
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val user = c.getString(0)?.trim().orEmpty()
                        if (user.isEmpty()) continue
                        val total = c.getInt(1)
                        val hidden = c.getInt(2)
                        val latest = c.getInt(3)
                        val oldest = c.getInt(4)
                        val protectedCnt = deletedUserById.values.count { it == user }
                        rawList.add(
                            FriendCacheSummary(
                                userName = user,
                                totalCount = total,
                                hiddenCount = hidden,
                                protectedCount = protectedCnt,
                                latestCreateTime = latest,
                                oldestCreateTime = oldest
                            )
                        )
                    }
                }

                val displayMap = WeChatRealDataProvider.resolveContactDisplayMap(rawList.map { it.userName })
                val enriched = rawList.map { item ->
                    val info = displayMap[item.userName]
                    if (info != null) {
                        item.copy(displayName = info.displayName, alias = info.alias)
                    } else {
                        item
                    }
                }

                val filtered = if (q.isEmpty()) {
                    enriched
                } else {
                    enriched.filter { item ->
                        val info = displayMap[item.userName]
                        item.userName.lowercase(Locale.ROOT).contains(q) ||
                            item.displayName.lowercase(Locale.ROOT).contains(q) ||
                            item.alias.lowercase(Locale.ROOT).contains(q) ||
                            (info?.remark?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                            (info?.nickname?.lowercase(Locale.ROOT)?.contains(q) == true)
                    }
                }
                filtered.take(limit.coerceIn(10, 300)) to null
            } catch (t: Throwable) {
                DxLog.w(TAG, "listCachedFriends failed: ${t.message}")
                emptyList<FriendCacheSummary>() to "检索失败：${t.message}"
            }
        }

        fun exportFriendMomentsArchive(
            context: Context,
            userName: String,
            displayName: String,
            posts: List<CachedMomentItem>,
            scheme: MaterialMonetScheme,
            archiveDir: File?
        ): ExportArchiveResult {
            if (posts.isEmpty()) {
                return ExportArchiveResult(false, error = "暂无可导出的历史朋友圈")
            }
            val safeName = displayName.ifBlank { userName }
                .replace(Regex("[^a-zA-Z0-9\\u4e00-\\u9fa5_-]"), "_")
                .take(24)
                .ifBlank { "friend" }
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
            val titleLabel = if (displayName.isNotBlank() && displayName != userName) {
                "$displayName ($userName)"
            } else {
                userName
            }

            var savedTxtPath = ""
            try {
                val dir = File(archiveDir ?: context.cacheDir, "archives").apply { mkdirs() }
                val txtFile = File(dir, "sns_${safeName}_$ts.txt")
                val sb = StringBuilder()
                sb.appendLine("=== DX 好友历史朋友圈本地缓存归档 ===")
                sb.appendLine("好友：$titleLabel")
                sb.appendLine("导出时间：${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())}")
                sb.appendLine("共计：${posts.size} 条（其中已保护/恢复 ${posts.count { it.isProtected }} 条，隐藏可恢复 ${posts.count { it.isHidden }} 条）")
                sb.appendLine("----------------------------------------")
                posts.forEachIndexed { idx, p ->
                    val status = when {
                        p.isHidden -> "已隐藏·可恢复"
                        p.isProtected -> "已拦截保护"
                        else -> "相册可见"
                    }
                    sb.appendLine("#${idx + 1} [${formatEpochSeconds(p.createTime)}] [$status] snsId=${p.snsId}")
                    sb.appendLine(p.previewText)
                    sb.appendLine()
                }
                txtFile.writeText(sb.toString(), Charsets.UTF_8)
                savedTxtPath = txtFile.absolutePath
            } catch (t: Throwable) {
                DxLog.w(TAG, "Write SNS text archive failed: ${t.message}")
            }

            var savedImgPath = ""
            try {
                val bmp = renderArchiveLongBitmap(titleLabel, posts.take(50), scheme)
                val fileName = "DX_SNS_${safeName}_$ts.png"
                savedImgPath = saveLongBitmapToGallery(context, bmp, fileName)
                bmp.recycle()
            } catch (t: Throwable) {
                DxLog.w(TAG, "Render/save SNS long-image failed: ${t.message}")
                if (savedTxtPath.isEmpty()) {
                    return ExportArchiveResult(false, error = "导出失败：${t.message}")
                }
            }

            return ExportArchiveResult(
                success = savedImgPath.isNotEmpty() || savedTxtPath.isNotEmpty(),
                imagePath = savedImgPath,
                textPath = savedTxtPath,
                exportedCount = posts.size
            )
        }

        internal fun renderArchiveLongBitmap(
            friendTitle: String,
            posts: List<CachedMomentItem>,
            scheme: MaterialMonetScheme
        ): Bitmap {
            val width = 1080
            val padX = 48f
            val cardPadX = 36f
            val cardPadY = 28f
            val cardGap = 22f
            val contentW = (width - padX * 2 - cardPadX * 2).toInt().coerceAtLeast(300)

            val customTf = DxFontManager.currentTypeface()
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.onSurface
                textSize = 46f
                typeface = if (customTf != null) Typeface.create(customTf, Typeface.BOLD) else Typeface.DEFAULT_BOLD
            }
            val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.onSurfaceVariant
                textSize = 28f
                typeface = customTf ?: Typeface.DEFAULT
            }
            val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.onSurfaceVariant
                textSize = 26f
                typeface = customTf ?: Typeface.DEFAULT
            }
            val badgePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.primary
                textSize = 24f
                typeface = if (customTf != null) Typeface.create(customTf, Typeface.BOLD) else Typeface.DEFAULT_BOLD
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.onSurface
                textSize = 33f
                typeface = customTf ?: Typeface.DEFAULT
            }

            val layouts = posts.map { p ->
                StaticLayout.Builder.obtain(p.previewText, 0, p.previewText.length, bodyPaint, contentW)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(8f, 1.0f)
                    .setIncludePad(false)
                    .build()
            }

            val headerH = 228f
            val footerH = 100f
            var totalH = padX + headerH + 28f
            for (ly in layouts) {
                totalH += cardPadY * 2 + 44f + ly.height + cardGap
            }
            totalH += footerH
            val clampedH = totalH.toInt().coerceIn(500, 14_000)

            val bmp = Bitmap.createBitmap(width, clampedH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(scheme.canvasSurface)

            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.cardSurface
                style = Paint.Style.FILL
            }
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = scheme.primaryContainer
                style = Paint.Style.FILL
            }
            val rect = RectF()

            var y = padX
            rect.set(padX, y, width - padX, y + headerH)
            canvas.drawRoundRect(rect, 36f, 36f, cardPaint)
            val clippedTitle = if (friendTitle.length > 26) friendTitle.take(26) + "…" else friendTitle
            canvas.drawText(clippedTitle, padX + cardPadX, y + 78f, titlePaint)
            val exportTime = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date())
            canvas.drawText("DX 本地缓存历史朋友圈归档 · $exportTime", padX + cardPadX, y + 132f, subPaint)
            val statLine = "共 ${posts.size} 条动态 · 已保护 ${posts.count { it.isProtected }} 条 · 待恢复 ${posts.count { it.isHidden }} 条"
            canvas.drawText(statLine, padX + cardPadX, y + 180f, badgePaint)
            y += headerH + 28f

            for (i in posts.indices) {
                val p = posts[i]
                val ly = layouts[i]
                val cardH = cardPadY * 2 + 44f + ly.height
                if (y + cardH + footerH > clampedH) break

                rect.set(padX, y, width - padX, y + cardH)
                canvas.drawRoundRect(rect, 28f, 28f, cardPaint)

                val dateStr = formatEpochSeconds(p.createTime)
                canvas.drawText(dateStr, padX + cardPadX, y + cardPadY + 26f, metaPaint)

                val statusLabel = when {
                    p.isHidden -> "已隐藏·可恢复"
                    p.isProtected -> "已拦截保护"
                    else -> "相册可见"
                }
                val badgeW = badgePaint.measureText(statusLabel) + 28f
                val bx = width - padX - cardPadX - badgeW
                rect.set(bx, y + cardPadY - 2f, width - padX - cardPadX, y + cardPadY + 34f)
                canvas.drawRoundRect(rect, 18f, 18f, pillPaint)
                canvas.drawText(statusLabel, bx + 14f, y + cardPadY + 24f, badgePaint)

                canvas.save()
                canvas.translate(padX + cardPadX, y + cardPadY + 46f)
                ly.draw(canvas)
                canvas.restore()

                y += cardH + cardGap
            }

            val footerText = "Generated locally by DX · 仅本地缓存归档"
            val fw = metaPaint.measureText(footerText)
            canvas.drawText(footerText, (width - fw) * 0.5f, (clampedH - 42).toFloat(), metaPaint)
            return bmp
        }

        private fun saveLongBitmapToGallery(context: Context, bmp: Bitmap, fileName: String): String {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/DX_Archive")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore insert returned null")
                resolver.openOutputStream(uri)?.use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: error("Cannot open MediaStore OutputStream")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                "Pictures/DX_Archive/$fileName"
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "DX_Archive").apply { mkdirs() }
                val outFile = File(dir, fileName)
                FileOutputStream(outFile).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                outFile.absolutePath
            }
        }

        fun queryFriendCachedMoments(userName: String, limit: Int = 80): List<CachedMomentItem> {
            val storage = resolveActiveStorage() ?: return emptyList()
            val (r2, rawQuery) = obtainDbAndRawQuery(storage) ?: return emptyList()
            val esc = escapeSqlLiteral(userName.trim())
            if (esc.isEmpty()) return emptyList()

            val sql = "SELECT snsId, createTime, type, sourceType, content " +
                "FROM SnsInfo " +
                "WHERE userName = '$esc' AND snsId != 0 AND type != 21 " +
                "ORDER BY createTime DESC " +
                "LIMIT ${limit.coerceIn(10, 200)}"

            return try {
                val cursor = rawQuery.invoke(r2, sql, null) as? Cursor ?: return emptyList()
                val out = ArrayList<CachedMomentItem>(32)
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val snsId = c.getLong(0)
                        val ct = c.getInt(1)
                        val type = c.getInt(2)
                        val st = c.getInt(3)
                        val blob = try {
                            c.getBlob(4)
                        } catch (_: Throwable) {
                            null
                        }
                        val preview = extractReadablePreviewFromContentBlob(blob, type)
                        val isHidden = (st and 8) == 0
                        val isProtected = (snsId in deletedSnsIds) || (snsId in recoveredSnsIds)
                        out.add(
                            CachedMomentItem(
                                snsId = snsId,
                                userName = userName,
                                createTime = ct,
                                type = type,
                                sourceType = st,
                                previewText = preview,
                                isHidden = isHidden,
                                isProtected = isProtected
                            )
                        )
                    }
                }
                out
            } catch (t: Throwable) {
                DxLog.w(TAG, "queryFriendCachedMoments($userName) failed: ${t.message}")
                emptyList()
            }
        }

        fun recoverFriendByUserName(userName: String): CacheRecoverResult {
            val storage = resolveActiveStorage()
                ?: return CacheRecoverResult(0, 0, 0, "请先打开一次微信「朋友圈」以初始化本地缓存数据库")
            return recoverFriendInternal(storage, userName)
        }

        fun recoverAllHiddenCachedMoments(): CacheRecoverResult {
            val storage = resolveActiveStorage()
                ?: return CacheRecoverResult(0, 0, 0, "请先打开一次微信「朋友圈」以初始化本地缓存数据库")
            val (r2, rawQuery) = obtainDbAndRawQuery(storage)
                ?: return CacheRecoverResult(0, 0, 0, "无法访问本地 SnsInfo 数据库")
            val (r2Exec, execSql) = obtainDbAndExecSql(storage)
                ?: return CacheRecoverResult(0, 0, 0, "无法写入本地 SnsInfo 数据库")

            return try {
                val sql = "SELECT snsId, userName FROM SnsInfo " +
                    "WHERE snsId != 0 AND userName != '' AND type != 21 AND (sourceType & 8) = 0"
                val cursor = rawQuery.invoke(r2, sql, null) as? Cursor
                    ?: return CacheRecoverResult(0, 0, 0, "查询失败")
                val rows = ArrayList<Pair<Long, String>>(64)
                val users = HashSet<String>()
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val u = c.getString(1)?.trim().orEmpty()
                        if (id != 0L && u.isNotEmpty()) {
                            rows.add(id to u)
                            users.add(u)
                        }
                    }
                }
                if (rows.isEmpty()) {
                    return CacheRecoverResult(0, 0, recoveredSnsIds.size + deletedSnsIds.size)
                }

                var recovered = 0
                val chunks = rows.chunked(120)
                for (chunk in chunks) {
                    val ids = chunk.map { it.first }
                    val updateSql = buildRecoverFriendCacheSql(ids) ?: continue
                    val ok = (execSql.invoke(r2Exec, "SnsInfo", updateSql) as? Boolean) == true
                    if (ok) {
                        for ((id, u) in chunk) {
                            persistRecoveredId(id, u)
                            upgradedUserPageIds.add(id)
                            recovered++
                        }
                    }
                }
                DxLog.i(TAG, "Batch cache recover completed: users=${users.size}, recovered=$recovered")
                CacheRecoverResult(
                    scannedUsers = users.size,
                    recoveredCount = recovered,
                    alreadyProtectedCount = recoveredSnsIds.size + deletedSnsIds.size
                )
            } catch (t: Throwable) {
                DxLog.w(TAG, "recoverAllHiddenCachedMoments failed: ${t.message}")
                CacheRecoverResult(0, 0, 0, "恢复异常：${t.message}")
            }
        }

        private fun recoverFriendInternal(storage: Any, userName: String): CacheRecoverResult {
            val cleanUser = userName.trim()
            if (cleanUser.isEmpty()) return CacheRecoverResult(0, 0, 0)
            val (r2, rawQuery) = obtainDbAndRawQuery(storage) ?: return CacheRecoverResult(0, 0, 0, "数据库未就绪")
            val (r2Exec, execSql) = obtainDbAndExecSql(storage) ?: return CacheRecoverResult(0, 0, 0, "数据库不可写")

            return try {
                val esc = escapeSqlLiteral(cleanUser)
                val sql = "SELECT snsId FROM SnsInfo " +
                    "WHERE userName = '$esc' AND snsId != 0 AND type != 21 AND (sourceType & 8) = 0"
                val cursor = rawQuery.invoke(r2, sql, null) as? Cursor
                    ?: return CacheRecoverResult(1, 0, 0)
                val hiddenIds = ArrayList<Long>(32)
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        if (id != 0L) hiddenIds.add(id)
                    }
                }
                if (hiddenIds.isEmpty()) {
                    return CacheRecoverResult(1, 0, recoveredSnsIds.size + deletedSnsIds.size)
                }

                var recovered = 0
                for (chunk in hiddenIds.chunked(120)) {
                    val updateSql = buildRecoverFriendCacheSql(chunk) ?: continue
                    val ok = (execSql.invoke(r2Exec, "SnsInfo", updateSql) as? Boolean) == true
                    if (ok) {
                        for (id in chunk) {
                            persistRecoveredId(id, cleanUser)
                            upgradedUserPageIds.add(id)
                            recovered++
                        }
                    }
                }
                if (recovered > 0) {
                    DxLog.i(TAG, "Recovered $recovered historical cached Moment(s) for $cleanUser")
                }
                CacheRecoverResult(1, recovered, recoveredSnsIds.size + deletedSnsIds.size)
            } catch (t: Throwable) {
                DxLog.w(TAG, "recoverFriendInternal($cleanUser) failed: ${t.message}")
                CacheRecoverResult(1, 0, 0, t.message)
            }
        }

        fun openFriendAlbum(activity: Activity, userName: String): Boolean {
            val cleanUser = userName.trim()
            if (cleanUser.isEmpty()) return false
            val hostPkg = DxConstants.hostPackage()
            return try {
                val intent = Intent().apply {
                    setClassName(hostPkg, "$hostPkg.plugin.sns.ui.SnsUserUI")
                    putExtra("sns_userName", cleanUser)
                    putExtra("sns_source", 0)
                }
                activity.startActivity(intent)
                true
            } catch (_: Throwable) {
                try {
                    val fallback = Intent().apply {
                        setClassName(hostPkg, "$hostPkg.plugin.profile.ui.ContactInfoUI")
                        putExtra("Contact_User", cleanUser)
                    }
                    activity.startActivity(fallback)
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }

        internal fun buildEnsureVisibilitySql(snsIds: Collection<Long>): String? {
            val valid = snsIds.filter { it != 0L }.distinct()
            if (valid.isEmpty()) return null
            val inList = valid.joinToString(",")
            return "UPDATE SnsInfo SET sourceType = CASE " +
                "WHEN (sourceType & 4) != 0 THEN (sourceType | 2 | 4) " +
                "WHEN type IN (1, 15) THEN (sourceType | 2 | 8 | 64) " +
                "ELSE (sourceType | 2 | 8) END " +
                "WHERE snsId IN ($inList) " +
                "AND ((sourceType & 2) = 0 OR ((sourceType & 4) = 0 AND (sourceType & 8) = 0))"
        }

        internal fun detectMissingDeletedIds(
            windowRows: List<WindowRow>,
            serverIds: Set<Long>,
            minServerCreateTime: Int
        ): List<WindowRow> {
            if (windowRows.isEmpty() || serverIds.isEmpty() || minServerCreateTime <= 0) {
                return emptyList()
            }
            return windowRows.filter { row ->
                row.snsId != 0L &&
                    row.createTime >= minServerCreateTime &&
                    row.snsId !in serverIds
            }
        }

        internal fun prependDeletedTip(content: String?, tip: String): String {
            val cleanTip = tip.trim().ifEmpty { "[已拦截]" }
            val raw = content ?: ""
            if (raw.startsWith(cleanTip) || raw.contains("$cleanTip ")) {
                return raw
            }
            return if (raw.isBlank()) cleanTip else "$cleanTip $raw"
        }

        private fun loadPersistedIds(dir: File?) {
            if (dir == null) return
            val f = File(dir, STORE_FILENAME)
            storeFile = f
            if (f.exists()) {
                try {
                    f.readLines(Charsets.UTF_8).forEach { line ->
                        val parts = line.trim().split('|')
                        val id = parts.getOrNull(0)?.toLongOrNull()
                        if (id != null && id != 0L) {
                            deletedSnsIds.add(id)
                            val user = parts.getOrNull(1)?.trim().orEmpty()
                            if (user.isNotEmpty()) {
                                deletedUserById[id] = user
                            }
                        }
                    }
                    DxLog.d(TAG, "Loaded ${deletedSnsIds.size} persisted deleted SNS ID(s)")
                } catch (t: Throwable) {
                    DxLog.w(TAG, "Failed loading persisted SNS IDs: ${t.message}")
                }
            }

            val rf = File(dir, RECOVERED_FILENAME)
            recoveredStoreFile = rf
            if (rf.exists()) {
                try {
                    rf.readLines(Charsets.UTF_8).forEach { line ->
                        val parts = line.trim().split('|')
                        val id = parts.getOrNull(0)?.toLongOrNull()
                        if (id != null && id != 0L) {
                            recoveredSnsIds.add(id)
                            val user = parts.getOrNull(1)?.trim().orEmpty()
                            if (user.isNotEmpty()) {
                                deletedUserById[id] = user
                            }
                        }
                    }
                    DxLog.d(TAG, "Loaded ${recoveredSnsIds.size} persisted recovered historical SNS ID(s)")
                } catch (t: Throwable) {
                    DxLog.w(TAG, "Failed loading recovered SNS IDs: ${t.message}")
                }
            }
        }

        private fun persistDeletedId(snsId: Long, userName: String) {
            if (snsId == 0L) return
            if (userName.isNotBlank()) {
                deletedUserById[snsId] = userName
            }
            val newlyAdded = deletedSnsIds.add(snsId)
            if (!newlyAdded) return
            try {
                val f = storeFile ?: return
                f.parentFile?.mkdirs()
                f.appendText("$snsId|$userName|${System.currentTimeMillis()}\n", Charsets.UTF_8)
            } catch (t: Throwable) {
                DxLog.w(TAG, "Failed persisting deleted SNS ID $snsId: ${t.message}")
            }
        }

        private fun persistRecoveredId(snsId: Long, userName: String) {
            if (snsId == 0L) return
            if (userName.isNotBlank()) {
                deletedUserById[snsId] = userName
            }
            val newlyAdded = recoveredSnsIds.add(snsId)
            if (!newlyAdded) return
            try {
                val f = recoveredStoreFile ?: return
                f.parentFile?.mkdirs()
                f.appendText("$snsId|$userName|${System.currentTimeMillis()}\n", Charsets.UTF_8)
            } catch (t: Throwable) {
                DxLog.w(TAG, "Failed persisting recovered SNS ID $snsId: ${t.message}")
            }
        }
    }

    override fun installHooks(ctx: FeatureContext): Int {
        loadPersistedIds(ctx.dataDir)
        hostClassLoaderRef = ctx.classLoader
        ctx.anchor("sns-no-delete.user-where")?.executable?.declaringClass?.let { storageCls ->
            storageClassRef = storageCls
        }
        var hooks = 0

        ctx.anchor("sns-no-delete.remove-source-flag")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.remove-source-flag", exec) { chain ->
                val snsInfo = chain.thisObject
                val flag = (chain.args.getOrNull(0) as? Number)?.toInt() ?: 0
                if (snsInfo != null && shouldBlockRemoveSourceFlag(snsInfo, flag)) {
                    val snsId = readSnsId(snsInfo)
                    val user = readUserName(snsInfo)
                    recordBlocked(ctx, snsId, user, "SnsInfo.removeSourceFlag(flag=$flag)")
                    return@hook null
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.filter-timeline")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.filter-timeline", exec) { chain ->
                val storage = chain.thisObject
                if (storage != null) storageRef = java.lang.ref.WeakReference(storage)
                val whereClause = chain.args.getOrNull(0) as? String
                if (storage != null && !whereClause.isNullOrBlank()) {
                    val snapshot = queryWindowRows(storage, whereClause)
                    if (snapshot.isNotEmpty()) {
                        pendingWindowRows.set(snapshot)
                    }
                    DxLog.d(TAG, "Blocked updateFilterTimeLine (captured ${snapshot.size} rows in window)")
                } else {
                    DxLog.d(TAG, "Blocked updateFilterTimeLine (empty where)")
                }
                null
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.filter-user")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.filter-user", exec) { chain ->
                val storage = chain.thisObject
                if (storage != null) storageRef = java.lang.ref.WeakReference(storage)
                val user = chain.args.getOrNull(0) as? String ?: ""
                val whereClause = chain.args.getOrNull(2) as? String
                if (storage != null && !whereClause.isNullOrBlank()) {
                    val snapshot = queryWindowRows(storage, whereClause)
                    if (snapshot.isNotEmpty()) {
                        pendingWindowRows.set(snapshot)
                    }
                    ensureProtectedUserPageVisibility(storage, user)
                    if (ctx.config.isSnsCacheRecoverEnabled() && user.isNotBlank()) {
                        autoRecoverFriendAlbumIfNeeded(ctx, storage, user)
                    }
                    DxLog.d(TAG, "Blocked updateFilterUserName(user=$user, captured ${snapshot.size} rows)")
                }
                null
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.user-where")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.user-where", exec) { chain ->
                val storage = chain.thisObject
                val userName = chain.args.getOrNull(0) as? String ?: ""
                val isSelf = (chain.args.getOrNull(1) as? Boolean) == true
                if (storage != null) {
                    storageRef = java.lang.ref.WeakReference(storage)
                    if (!isSelf && userName.isNotBlank()) {
                        if (deletedSnsIds.isNotEmpty() || recoveredSnsIds.isNotEmpty()) {
                            ensureProtectedUserPageVisibility(storage, userName)
                        }
                        if (ctx.config.isSnsCacheRecoverEnabled()) {
                            autoRecoverFriendAlbumIfNeeded(ctx, storage, userName)
                        }
                    }
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.insert-list")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.insert-list", exec) { chain ->
                val serverList = chain.args.getOrNull(2) as? List<*>
                val window = pendingWindowRows.get()
                pendingWindowRows.remove()
                val res = chain.proceed()
                if (!window.isNullOrEmpty() && !serverList.isNullOrEmpty()) {
                    inspectServerDiff(ctx, window, serverList)
                }
                res
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.sync-del-sns")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.sync-del-sns", exec) { chain ->
                val snsId = (chain.args.getOrNull(2) as? Number)?.toLong() ?: 0L
                val talker = (chain.args.getOrNull(4) as? String).orEmpty()
                recordBlocked(ctx, snsId, talker, "NetSceneSnsSync.processSnsDelAction")
                true
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.sync-del-comment")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.sync-del-comment", exec) { chain ->
                val snsId = (chain.args.getOrNull(2) as? Number)?.toLong() ?: 0L
                DxLog.i(TAG, "Blocked real-time SNS comment delete (snsId=$snsId)")
                blockedCount.incrementAndGet()
                lastBlockedSummary = "拦截评论删除 snsId=$snsId"
                true
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.delete")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.delete", exec) { chain ->
                val snsId = (chain.args.firstOrNull() as? Number)?.toLong() ?: 0L
                if (snsId != 0L) {
                    recordBlocked(ctx, snsId, "", "SnsInfoStorage.delete")
                    return@hook true
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.delete-local")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.delete-local", exec) { chain ->
                val storage = chain.thisObject
                val localId = (chain.args.firstOrNull() as? Number)?.toInt() ?: -1
                val existing = if (storage != null && localId > 0) readByLocalId(storage, localId) else null
                val snsId = if (existing != null) readSnsId(existing) else 0L
                if (snsId != 0L && !readIsAd(existing)) {
                    recordBlocked(ctx, snsId, readUserName(existing), "SnsInfoStorage.deleteByLocalId($localId)")
                    return@hook true
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.delete-user")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.delete-user", exec) { chain ->
                val user = chain.args.firstOrNull() as? String ?: ""
                DxLog.i(TAG, "Blocked SnsInfoStorage.deleteByUserName($user)")
                blockedCount.incrementAndGet()
                lastBlockedSummary = "拦截清空相册 user=$user"
                java.lang.Boolean.TRUE
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.update-impl")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.update-impl", exec) { chain ->
                val snsId = (chain.args.getOrNull(0) as? Number)?.toLong() ?: 0L
                val snsObj = chain.args.getOrNull(1)
                if (snsId != 0L && isMarkedDeleted(snsObj)) {
                    recordBlocked(ctx, snsId, readUserName(snsObj), "SnsInfoStorage.A5(sourceType=0)")
                    return@hook true
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.update")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.update", exec) { chain ->
                val snsId = (chain.args.getOrNull(0) as? Number)?.toLong() ?: 0L
                val snsObj = chain.args.getOrNull(1)
                if (snsId != 0L && isMarkedDeleted(snsObj)) {
                    recordBlocked(ctx, snsId, readUserName(snsObj), "SnsInfoStorage.update(sourceType=0)")
                    return@hook true
                }
                chain.proceed()
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.comment-del-sns")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.comment-del-sns", exec) { chain ->
                val snsId = (chain.args.firstOrNull() as? Number)?.toLong() ?: 0L
                DxLog.d(TAG, "Blocked SnsCommentStorage.deleteBySnsId(snsId=$snsId)")
                true
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.comment-del-one")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.comment-del-one", exec) { chain ->
                val snsId = (chain.args.firstOrNull() as? Number)?.toLong() ?: 0L
                DxLog.i(TAG, "Blocked SnsCommentStorage.deleteComment(snsId=$snsId)")
                blockedCount.incrementAndGet()
                lastBlockedSummary = "拦截单条评论删除 snsId=$snsId"
                true
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.improve-timeline-obj")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.improve-timeline-obj", exec) { chain ->
                val tlo = chain.proceed()
                val improveInfo = chain.thisObject
                if (tlo != null && improveInfo != null && (deletedSnsIds.isNotEmpty() || recoveredSnsIds.isNotEmpty())) {
                    val snsId = readImproveSnsId(improveInfo)
                    if (snsId != 0L) {
                        when {
                            snsId in deletedSnsIds -> decorateTimeLineObject(tlo, ctx.config.getSnsNoDeleteTipText())
                            snsId in recoveredSnsIds -> decorateTimeLineObject(tlo, "[缓存恢复]")
                        }
                    }
                }
                tlo
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.improve-content")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.improve-content", exec) { chain ->
                val cs = chain.proceed() as? CharSequence
                val improveInfo = chain.thisObject
                if (improveInfo != null && (deletedSnsIds.isNotEmpty() || recoveredSnsIds.isNotEmpty())) {
                    val snsId = readImproveSnsId(improveInfo)
                    val tip = when {
                        snsId != 0L && snsId in deletedSnsIds -> ctx.config.getSnsNoDeleteTipText().trim().ifEmpty { "[已拦截]" }
                        snsId != 0L && snsId in recoveredSnsIds -> "[缓存恢复]"
                        else -> null
                    }
                    if (tip != null) {
                        val text = cs?.toString().orEmpty()
                        if (!text.startsWith(tip) && !text.contains("$tip ")) {
                            val ssb = SpannableStringBuilder(tip)
                            if (cs != null && cs.isNotEmpty()) {
                                ssb.append(" ")
                                ssb.append(cs)
                            }
                            return@hook ssb
                        }
                    }
                }
                cs
            }
            hooks++
        }

        ctx.anchor("sns-no-delete.snsinfo-timeline-obj")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.sns-no-delete.snsinfo-timeline-obj", exec) { chain ->
                val tlo = chain.proceed()
                val snsInfo = chain.thisObject
                if (tlo != null && snsInfo != null && (deletedSnsIds.isNotEmpty() || recoveredSnsIds.isNotEmpty())) {
                    val snsId = readSnsId(snsInfo)
                    if (snsId != 0L) {
                        when {
                            snsId in deletedSnsIds -> decorateTimeLineObject(tlo, ctx.config.getSnsNoDeleteTipText())
                            snsId in recoveredSnsIds -> decorateTimeLineObject(tlo, "[缓存恢复]")
                        }
                    }
                }
                tlo
            }
            hooks++
        }

        return hooks
    }

    private fun shouldBlockRemoveSourceFlag(snsInfo: Any, flag: Int): Boolean {

        if ((flag and (2 or 4 or 8 or 16)) == 0) return false
        if (readIsAd(snsInfo)) return false
        val snsId = readSnsId(snsInfo)
        return snsId != 0L
    }

    private fun inspectServerDiff(ctx: FeatureContext, window: List<WindowRow>, serverList: List<*>) {
        try {
            val serverIds = HashSet<Long>(serverList.size * 2)
            var minCreateTime = Int.MAX_VALUE
            for (item in serverList) {
                if (item == null) continue
                val id = readSnsObjectId(item)
                if (id != 0L) serverIds.add(id)
                val ct = readSnsObjectCreateTime(item)
                if (ct > 0 && ct < minCreateTime) minCreateTime = ct
            }
            if (serverIds.isEmpty() || minCreateTime == Int.MAX_VALUE) return

            val missing = detectMissingDeletedIds(window, serverIds, minCreateTime)
            for (row in missing) {
                recordBlocked(ctx, row.snsId, row.userName, "TimelineDiff(window=${window.size}, server=${serverIds.size})")
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Timeline diff check failed: ${t.message}")
        }
    }

    private fun recordBlocked(ctx: FeatureContext, snsId: Long, userName: String, source: String) {
        val isNew = (snsId == 0L) || (snsId !in deletedSnsIds)
        if (snsId != 0L) {
            persistDeletedId(snsId, userName)
            storageRef?.get()?.let { storage ->
                ensureVisibilityBitsForIds(storage, listOf(snsId))
            }
        }
        if (isNew) {
            val total = blockedCount.incrementAndGet()
            val who = userName.ifBlank { "id:$snsId" }
            lastBlockedSummary = "$who ($source)"
            DxLog.i(TAG, "BLOCKED #$total via $source | snsId=$snsId user=$userName")
            showToastThrottled(ctx.appContext, "DX已拦截朋友圈删除 ($who)")
        } else {
            DxLog.d(TAG, "Re-blocked already-protected snsId=$snsId via $source")
        }
    }

    private fun ensureProtectedUserPageVisibility(storage: Any, userName: String) {
        val allProtected = HashSet<Long>(deletedSnsIds.size + recoveredSnsIds.size)
        allProtected.addAll(deletedSnsIds)
        allProtected.addAll(recoveredSnsIds)
        val candidates = allProtected.filter { id ->
            if (id in upgradedUserPageIds) return@filter false
            val owner = deletedUserById[id]
            owner.isNullOrBlank() || owner == userName
        }
        if (candidates.isEmpty()) return
        ensureVisibilityBitsForIds(storage, candidates)
    }

    private fun autoRecoverFriendAlbumIfNeeded(ctx: FeatureContext, storage: Any, userName: String) {
        if (dbUpgradeGuard.get() == true) return
        val now = System.currentTimeMillis()
        val prev = lastAutoRecoverByUser[userName] ?: 0L
        if (now - prev < AUTO_RECOVER_USER_COOLDOWN_MS) return
        lastAutoRecoverByUser[userName] = now

        dbUpgradeGuard.set(true)
        try {
            val res = recoverFriendInternal(storage, userName)
            if (res.recoveredCount > 0) {
                blockedCount.addAndGet(res.recoveredCount)
                lastBlockedSummary = "缓存恢复 $userName (${res.recoveredCount}条)"
                showToastThrottled(ctx.appContext, "DX已从本地缓存恢复 ${res.recoveredCount} 条历史朋友圈")
            }
        } finally {
            dbUpgradeGuard.remove()
        }
    }

    private fun ensureVisibilityBitsForIds(storage: Any, ids: List<Long>) {
        if (dbUpgradeGuard.get() == true) return
        val sql = buildEnsureVisibilitySql(ids) ?: return
        dbUpgradeGuard.set(true)
        try {
            val dbField = f2DbField ?: storage.javaClass.getDeclaredField("d").apply {
                isAccessible = true
                f2DbField = this
            }
            val r2 = dbField.get(storage) ?: return
            val execSql = r2ExecSqlMethod ?: r2.javaClass.getDeclaredMethod(
                "A",
                String::class.java,
                String::class.java
            ).apply {
                isAccessible = true
                r2ExecSqlMethod = this
            }
            val ok = (execSql.invoke(r2, "SnsInfo", sql) as? Boolean) == true
            if (ok) {
                upgradedUserPageIds.addAll(ids)
                DxLog.i(TAG, "Ensured Timeline+UserPage visibility bits (2|8) for protected snsIds=$ids")
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "ensureVisibilityBitsForIds failed: ${t.message}")
        } finally {
            dbUpgradeGuard.remove()
        }
    }

    private fun showToastThrottled(context: Context, text: String) {
        val now = System.currentTimeMillis()
        if (now - lastToastAt < TOAST_COOLDOWN_MS) return
        lastToastAt = now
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

    private fun queryWindowRows(storage: Any, whereClause: String): List<WindowRow> {
        return try {
            val dbField = f2DbField ?: storage.javaClass.getDeclaredField("d").apply {
                isAccessible = true
                f2DbField = this
            }
            val r2 = dbField.get(storage) ?: return emptyList()
            val rawQuery = r2RawQueryMethod ?: r2.javaClass.getDeclaredMethod(
                "B",
                String::class.java,
                Array<String>::class.java
            ).apply {
                isAccessible = true
                r2RawQueryMethod = this
            }
            val normalizedWhere = if (whereClause.trimStart().startsWith("where", ignoreCase = true)) {
                " $whereClause"
            } else {
                " WHERE $whereClause"
            }
            val sql = "SELECT snsId, userName, createTime FROM SnsInfo$normalizedWhere"
            val cursor = rawQuery.invoke(r2, sql, null) as? Cursor ?: return emptyList()
            val rows = ArrayList<WindowRow>(24)
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val user = c.getString(1) ?: ""
                    val ct = c.getInt(2)
                    if (id != 0L) {
                        rows.add(WindowRow(id, user, ct))
                    }
                }
            }
            rows
        } catch (t: Throwable) {
            DxLog.d(TAG, "queryWindowRows skipped (${t.message})")
            emptyList()
        }
    }

    private fun readByLocalId(storage: Any, localId: Int): Any? {
        return try {
            val m = f2GetByLocalMethod ?: storage.javaClass.getDeclaredMethod(
                "D2",
                Int::class.javaPrimitiveType
            ).apply {
                isAccessible = true
                f2GetByLocalMethod = this
            }
            m.invoke(storage, localId)
        } catch (_: Throwable) {
            null
        }
    }

    private fun decorateTimeLineObject(tlo: Any, tipText: String) {
        try {
            val f = tloContentDescField ?: tlo.javaClass.getField("ContentDesc").apply {
                isAccessible = true
                tloContentDescField = this
            }
            val cur = f.get(tlo) as? String
            val updated = prependDeletedTip(cur, tipText)
            if (updated != cur) {
                f.set(tlo, updated)
            }
        } catch (_: Throwable) {
        }
    }

    private fun isMarkedDeleted(snsObj: Any?): Boolean {
        if (snsObj == null || readIsAd(snsObj)) return false
        return try {
            val f = sourceTypeFieldSnsInfo ?: findField(snsObj.javaClass, "field_sourceType")?.also {
                sourceTypeFieldSnsInfo = it
            } ?: return false
            val sourceType = (f.get(snsObj) as? Number)?.toInt() ?: return false
            sourceType == 0
        } catch (_: Throwable) {
            false
        }
    }

    private fun readSnsId(snsInfo: Any): Long {
        return try {
            val f = snsIdFieldSnsInfo ?: findField(snsInfo.javaClass, "field_snsId")?.also {
                snsIdFieldSnsInfo = it
            } ?: return 0L
            (f.get(snsInfo) as? Number)?.toLong() ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun readImproveSnsId(improveInfo: Any): Long {
        return try {
            val f = snsIdFieldImprove ?: findField(improveInfo.javaClass, "field_snsId")?.also {
                snsIdFieldImprove = it
            } ?: return 0L
            (f.get(improveInfo) as? Number)?.toLong() ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun readUserName(snsInfo: Any?): String {
        if (snsInfo == null) return ""
        return try {
            val f = userNameFieldSnsInfo ?: findField(snsInfo.javaClass, "field_userName")?.also {
                userNameFieldSnsInfo = it
            } ?: return ""
            (f.get(snsInfo) as? String).orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun readIsAd(snsInfo: Any?): Boolean {
        if (snsInfo == null) return false
        return try {
            val f = isAdFieldSnsInfo ?: findField(snsInfo.javaClass, "isAd")?.also {
                isAdFieldSnsInfo = it
            } ?: return false
            (f.get(snsInfo) as? Boolean) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun readSnsObjectId(snsObj: Any): Long {
        return try {
            val f = snsObjectIdField ?: snsObj.javaClass.getField("Id").apply {
                isAccessible = true
                snsObjectIdField = this
            }
            (f.get(snsObj) as? Number)?.toLong() ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun readSnsObjectCreateTime(snsObj: Any): Int {
        return try {
            val f = snsObjectCreateTimeField ?: snsObj.javaClass.getField("CreateTime").apply {
                isAccessible = true
                snsObjectCreateTimeField = this
            }
            (f.get(snsObj) as? Number)?.toInt() ?: 0
        } catch (_: Throwable) {
            0
        }
    }

    private fun findField(startClass: Class<*>, name: String): Field? {
        var cls: Class<*>? = startClass
        while (cls != null && cls != Any::class.java) {
            try {
                val f = cls.getDeclaredField(name)
                f.isAccessible = true
                return f
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }
}

class BizNoAdFeature : BaseDxFeature() {
    override val key = "biz_no_ad"
    override val displayName = "公众号文章广告拦截"
    override val description = "检测 TransferResultInfo 含 ad_slot_data 时清空广告段响应"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("biz-no-ad.jsapi-result")?.executable ?: return 0
        ctx.hooker.hook(key, "dx.biz-no-ad.jsapi-result", exec) { chain ->
            val resultInfo = chain.args.firstOrNull()
            if (resultInfo != null && stripAdPayloadIfPresent(resultInfo)) {
                DxLog.i("BizNoAd", "Stripped ad_slot_data payload in TransferResultInfo")
            }
            chain.proceed()
        }
        return 1
    }

    private fun stripAdPayloadIfPresent(resultInfo: Any): Boolean {
        return try {
            val respField = resultInfo.javaClass.getDeclaredField("f").apply { isAccessible = true }
            val respObj = respField.get(resultInfo) ?: return false
            val bodyField = respObj.javaClass.getDeclaredField("f").apply { isAccessible = true }
            val body = bodyField.get(respObj) as? String ?: return false
            if (body.contains("ad_slot_data")) {
                bodyField.set(respObj, "")
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }
}

class SnsNoAdFeature : BaseDxFeature() {
    override val key = "sns_no_ad"
    override val displayName = "朋友圈广告拦截"
    override val description = "全链路拦截朋友圈广告写入、数据库读取、时间线数据流与卡片展示（适配分身）"

    companion object {
        private const val TAG = "SnsNoAd"
        private const val TAG_KEY_AD_COLLAPSED = 0x5A584144
        private const val TAG_KEY_AD_ORIG_H = 0x5A584148

        @Volatile
        var active: Boolean = false
            private set

        val blockedCount = AtomicInteger(0)

        private val isAdAccessorCache = ConcurrentHashMap<Class<*>, Any>()
        private val getDataMethodCache = ConcurrentHashMap<Class<*>, Any>()
        private val snsInfoFieldCache = ConcurrentHashMap<Class<*>, Any>()
        private val NONE_SENTINEL = Any()

        fun isAdDataObject(obj: Any?): Boolean {
            if (obj == null) return false
            val cls = obj.javaClass
            val name = cls.name
            if (name.endsWith(".AdSnsInfo") || name == "AdSnsInfo") return true

            val direct = checkDirectIsAd(obj, cls)
            if (direct != null) return direct

            val fields = snsInfoFieldCache.computeIfAbsent(cls) { c ->
                findSnsInfoChildFields(c)
            } as? List<*>
            if (fields != null) {
                for (item in fields) {
                    val f = item as? Field ?: continue
                    val inner = try {
                        f.get(obj)
                    } catch (_: Throwable) {
                        null
                    }
                    if (inner != null && inner !== obj) {
                        if (inner.javaClass.name.endsWith(".AdSnsInfo")) return true
                        val innerRes = checkDirectIsAd(inner, inner.javaClass)
                        if (innerRes != null) return innerRes
                    }
                }
            }
            return false
        }

        private fun checkDirectIsAd(obj: Any, cls: Class<*>): Boolean? {
            val acc = isAdAccessorCache.computeIfAbsent(cls) { c ->
                findNoArgBoolMethod(c, "isAd")
                    ?: findBoolField(c, "isAd")
                    ?: findBoolField(c, "field_isAd")
                    ?: NONE_SENTINEL
            }
            val directBool = try {
                when (acc) {
                    is Method -> (acc.invoke(obj) as? Boolean)
                    is Field -> (acc.get(obj) as? Boolean)
                    else -> null
                }
            } catch (_: Throwable) {
                null
            }
            if (directBool == true) return true

            if (hasAdSourceFlagOrXml(obj, cls)) return true
            return directBool
        }

        private fun hasAdSourceFlagOrXml(obj: Any, cls: Class<*>): Boolean {
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java && !cur.name.startsWith("android.") && !cur.name.startsWith("java.")) {
                try {
                    val fSrc = cur.getDeclaredField("field_sourceType")
                    fSrc.isAccessible = true
                    val src = (fSrc.get(obj) as? Number)?.toInt() ?: 0
                    if ((src and 32) != 0) return true
                } catch (_: Throwable) {
                }
                for (xmlName in arrayOf("field_adxml", "field_adinfo")) {
                    try {
                        val fXml = cur.getDeclaredField(xmlName)
                        fXml.isAccessible = true
                        val v = fXml.get(obj)
                        if (v is String && v.isNotBlank()) return true
                        if (v is ByteArray && v.isNotEmpty()) return true
                    } catch (_: Throwable) {
                    }
                }
                cur = cur.superclass
            }
            return false
        }

        private fun findNoArgBoolMethod(cls: Class<*>, name: String): Method? {
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java) {
                try {
                    val m = cur.getDeclaredMethod(name)
                    if (m.returnType == Boolean::class.javaPrimitiveType || m.returnType == java.lang.Boolean::class.java) {
                        m.isAccessible = true
                        return m
                    }
                } catch (_: Throwable) {
                }
                cur = cur.superclass
            }
            return null
        }

        private fun findBoolField(cls: Class<*>, name: String): Field? {
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java) {
                try {
                    val f = cur.getDeclaredField(name)
                    if (f.type == Boolean::class.javaPrimitiveType || f.type == java.lang.Boolean::class.java) {
                        f.isAccessible = true
                        return f
                    }
                } catch (_: Throwable) {
                }
                cur = cur.superclass
            }
            return null
        }

        private fun findSnsInfoChildFields(cls: Class<*>): List<Field> {
            val out = ArrayList<Field>(4)
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java) {
                for (f in cur.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    val ft = f.type
                    if (ft.isPrimitive || ft == String::class.java || ft.name.startsWith("android.")) {
                        continue
                    }
                    if (ft == Any::class.java ||
                        ft.name.endsWith(".AdSnsInfo") ||
                        ft.name.endsWith(".SnsInfo") ||
                        (!ft.name.startsWith("java.") && findNoArgBoolMethod(ft, "isAd") != null)
                    ) {
                        f.isAccessible = true
                        out.add(f)
                    }
                }
                cur = cur.superclass
            }
            return out
        }

        private fun findGetDataMethod(cls: Class<*>): Method? {
            val cached = getDataMethodCache.computeIfAbsent(cls) { c ->
                var cur: Class<*>? = c
                var found: Method? = null
                while (cur != null && cur != View::class.java && cur != Any::class.java) {
                    try {
                        val m = cur.getDeclaredMethod("getData")
                        m.isAccessible = true
                        found = m
                        break
                    } catch (_: Throwable) {
                    }
                    cur = cur.superclass
                }
                found ?: NONE_SENTINEL
            }
            return cached as? Method
        }

        private fun isAdItemView(row: View): Boolean {
            val cn = row.javaClass.name
            if (cn.contains("AdTimeLine") ||
                cn.contains("FullCardAd") ||
                cn.contains("ImproveAd") ||
                cn.contains("SnsAd") ||
                cn.contains("AdCard") ||
                cn.contains("AdLiving") ||
                cn.contains("AdVideo") ||
                cn.contains("AdPhoto")
            ) {
                return true
            }
            val getData = findGetDataMethod(row.javaClass)
            if (getData != null) {
                val data = try {
                    getData.invoke(row)
                } catch (_: Throwable) {
                    null
                }
                if (isAdDataObject(data)) return true
            }

            if (containsMomentsAdBadge(row, depth = 0)) return true
            return false
        }

        private fun containsMomentsAdBadge(v: View, depth: Int): Boolean {
            if (depth > 7 || v.visibility == View.GONE) return false
            val cn = v.javaClass.name
            if (cn.contains("SnsAd") || cn.contains("AdTag") || cn.contains("AdAction") || cn.contains("AdFeedback") || cn.contains("AdDownload")) {
                return true
            }
            if (v is android.widget.TextView) {
                val t = v.text?.toString()?.trim().orEmpty()
                if (t == "广告" || t == "Sponsored" || t == "广告 ⌄" || t == "广告▾") {
                    val dp = v.resources.displayMetrics.density
                    val maxH = (42f * dp).toInt()
                    val maxW = (110f * dp).toInt()
                    val h = if (v.height > 0) v.height else v.measuredHeight
                    val w = if (v.width > 0) v.width else v.measuredWidth
                    if ((h == 0 || h <= maxH) && (w == 0 || w <= maxW) && !cn.contains("ImproveTextView")) {
                        return true
                    }
                }
                return false
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (containsMomentsAdBadge(c, depth + 1)) return true
                }
            }
            return false
        }

        fun collapseAdTimelineViewIfNeeded(row: View): Boolean {
            if (!active) {
                restoreCollapsedRowIfNeeded(row)
                return false
            }
            if (!isAdItemView(row)) {
                restoreCollapsedRowIfNeeded(row)
                return false
            }
            if (row.getTag(TAG_KEY_AD_COLLAPSED) != true) {
                row.setTag(TAG_KEY_AD_COLLAPSED, true)
                row.layoutParams?.let { row.setTag(TAG_KEY_AD_ORIG_H, it.height) }
                blockedCount.incrementAndGet()
                DxLog.i(TAG, "Collapsed residual Moments Ad view (${row.javaClass.simpleName}, total=${blockedCount.get()})")
            }
            if (row is ViewGroup) {
                for (i in 0 until row.childCount) {
                    val c = row.getChildAt(i) ?: continue
                    if (c.visibility != View.GONE) c.visibility = View.GONE
                }
            }
            if (row.visibility != View.GONE) row.visibility = View.GONE
            val lp = row.layoutParams
            if (lp != null && lp.height != 0) {
                lp.height = 0
                row.layoutParams = lp
            }
            return true
        }

        private fun restoreCollapsedRowIfNeeded(row: View) {
            if (row.getTag(TAG_KEY_AD_COLLAPSED) != true) return
            row.setTag(TAG_KEY_AD_COLLAPSED, null)
            val origH = (row.getTag(TAG_KEY_AD_ORIG_H) as? Int) ?: ViewGroup.LayoutParams.WRAP_CONTENT
            row.setTag(TAG_KEY_AD_ORIG_H, null)
            val lp = row.layoutParams
            if (lp != null && lp.height == 0) {
                lp.height = if (origH == 0) ViewGroup.LayoutParams.WRAP_CONTENT else origH
                row.layoutParams = lp
            }
            if (row.visibility == View.GONE) row.visibility = View.VISIBLE
            if (row is ViewGroup) {
                for (i in 0 until row.childCount) {
                    val c = row.getChildAt(i) ?: continue
                    if (c.visibility == View.GONE) c.visibility = View.VISIBLE
                }
            }
        }
    }

    override fun revert(ctx: FeatureContext) {
        active = false
        super.revert(ctx)
    }

    override fun installHooks(ctx: FeatureContext): Int {
        active = true
        val cl = ctx.classLoader
        var hooks = 0

        val logicCandidates = (
            WeChatRealDataProvider.resolveTagCandidates("MicroMsg.AdSnsInfoStorageLogic") +
                WeChatRealDataProvider.resolveTagCandidates("AdSnsInfoStorageLogic") +
                listOf("com.tencent.mm.plugin.sns.model.x")
            ).distinct()
        for (clsName in logicCandidates) {
            val cls = try {
                Class.forName(clsName, false, cl)
            } catch (_: Throwable) {
                continue
            }
            var matchedHere = 0
            for (m in cls.declaredMethods) {
                if (!Modifier.isStatic(m.modifiers)) continue
                val pt = m.parameterTypes
                val rt = m.returnType
                val isInsertAdList = rt == Void.TYPE && pt.size == 4 &&
                    List::class.java.isAssignableFrom(pt[0]) &&
                    List::class.java.isAssignableFrom(pt[1]) &&
                    pt[2] == Boolean::class.javaPrimitiveType &&
                    pt[3] == Int::class.javaPrimitiveType
                val isMergeAdList = rt == Void.TYPE && pt.size == 2 &&
                    pt[0] == LinkedList::class.java &&
                    pt[1] == LinkedList::class.java
                val isBatchInsertAd = rt == Void.TYPE && pt.size == 1 &&
                    pt[0] == LinkedList::class.java
                val isFilterAdList = rt == LinkedList::class.java && pt.size == 1 &&
                    pt[0] == LinkedList::class.java

                if (isInsertAdList || isMergeAdList || isBatchInsertAd || isFilterAdList) {
                    m.isAccessible = true
                    val hookId = "dx.sns-no-ad.logic-${m.name}-${pt.size}"
                    try {
                        ctx.hooker.hook(key, hookId, m) { chain ->
                            val sz = (chain.args.firstOrNull() as? Collection<*>)?.size ?: 0
                            if (sz > 0) {
                                blockedCount.addAndGet(sz)
                                DxLog.i(TAG, "Blocked server Moments ads via ${cls.simpleName}#${m.name} (count=$sz, total=${blockedCount.get()})")
                            }
                            if (isFilterAdList) LinkedList<Any>() else null
                        }
                        hooks++
                        matchedHere++
                    } catch (t: Throwable) {
                        DxLog.w(TAG, "Hook $hookId skipped: ${t.message}")
                    }
                }
            }
            if (matchedHere > 0) break
        }

        val storageCandidates = (
            WeChatRealDataProvider.resolveTagCandidates("MicroMsg.AdSnsInfoStorage") +
                WeChatRealDataProvider.resolveTagCandidates("AdSnsInfoStorage") +
                listOf("com.tencent.mm.plugin.sns.storage.z0")
            ).distinct()
        for (clsName in storageCandidates) {
            val cls = try {
                Class.forName(clsName, false, cl)
            } catch (_: Throwable) {
                continue
            }
            var matchedHere = 0
            for (m in cls.declaredMethods) {
                if (Modifier.isStatic(m.modifiers)) continue
                val pt = m.parameterTypes
                val rt = m.returnType
                val isCursorQuery = Cursor::class.java.isAssignableFrom(rt) &&
                    ((pt.size == 2 && pt[0] == Int::class.javaPrimitiveType && pt[1] == Int::class.javaPrimitiveType) ||
                        (pt.size == 3 && pt[0] == Int::class.javaPrimitiveType && pt[1] == Int::class.javaPrimitiveType && pt[2] == Int::class.javaPrimitiveType))
                val isAdWrite = rt == Boolean::class.javaPrimitiveType &&
                    pt.size == 2 &&
                    pt[0] == Long::class.javaPrimitiveType &&
                    pt[1].name.endsWith(".AdSnsInfo")

                if (isCursorQuery) {
                    m.isAccessible = true
                    val hookId = "dx.sns-no-ad.storage-cursor-${m.name}-${pt.size}"
                    try {
                        ctx.hooker.hook(key, hookId, m) { chain ->
                            val orig = chain.proceed() as? Cursor ?: return@hook null
                            try {
                                val cols = orig.columnNames ?: emptyArray()
                                val origCount = orig.count
                                orig.close()
                                if (origCount > 0) {
                                    blockedCount.addAndGet(origCount)
                                    DxLog.i(TAG, "Emptied AdSnsInfoStorage cursor via ${cls.simpleName}#${m.name} (suppressed=$origCount, total=${blockedCount.get()})")
                                }
                                MatrixCursor(cols)
                            } catch (_: Throwable) {
                                orig
                            }
                        }
                        hooks++
                        matchedHere++
                    } catch (t: Throwable) {
                        DxLog.w(TAG, "Hook $hookId skipped: ${t.message}")
                    }
                } else if (isAdWrite) {
                    m.isAccessible = true
                    val hookId = "dx.sns-no-ad.storage-write-${m.name}"
                    try {
                        ctx.hooker.hook(key, hookId, m) { _ ->
                            blockedCount.incrementAndGet()
                            false
                        }
                        hooks++
                        matchedHere++
                    } catch (t: Throwable) {
                        DxLog.w(TAG, "Hook $hookId skipped: ${t.message}")
                    }
                }
            }
            if (matchedHere > 0) break
        }

        val dataFlowCandidates = (
            WeChatRealDataProvider.resolveTagCandidates("MicroMsg.Improve.DataFlow") +
                WeChatRealDataProvider.resolveTagCandidates("Improve.DataFlow") +
                listOf("el4.g", "fl4.g", "lp4.g")
            ).distinct()
        for (clsName in dataFlowCandidates) {
            val cls = try {
                Class.forName(clsName, false, cl)
            } catch (_: Throwable) {
                continue
            }
            val hasSnsInfoParam = cls.declaredMethods.any { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.parameterTypes.any { it.name == "com.tencent.mm.plugin.sns.storage.SnsInfo" }
            }
            if (!hasSnsInfoParam) continue
            var matchedHere = 0
            for (m in cls.declaredMethods) {
                if (Modifier.isStatic(m.modifiers)) continue
                if (m.parameterTypes.size == 1 && m.returnType == List::class.java) {
                    m.isAccessible = true
                    val hookId = "dx.sns-no-ad.improve-dataflow-${m.name}"
                    try {
                        ctx.hooker.hook(key, hookId, m) { chain ->
                            val res = chain.proceed()
                            if (res is List<*> && res.isNotEmpty()) {
                                var removed = 0
                                val filtered = ArrayList<Any?>(res.size)
                                for (item in res) {
                                    if (isAdDataObject(item)) {
                                        removed++
                                    } else {
                                        filtered.add(item)
                                    }
                                }
                                if (removed > 0) {
                                    blockedCount.addAndGet(removed)
                                    DxLog.i(TAG, "Filtered $removed ad(s) from Improve.DataFlow (${cls.name}#${m.name}, total=${blockedCount.get()})")
                                    return@hook filtered
                                }
                            }
                            res
                        }
                        hooks++
                        matchedHere++
                    } catch (t: Throwable) {
                        DxLog.w(TAG, "Hook $hookId skipped: ${t.message}")
                    }
                }
            }
            if (matchedHere > 0) break
        }

        try {
            val adSnsInfoCls = Class.forName("com.tencent.mm.plugin.sns.storage.AdSnsInfo", false, cl)
            val isLocalInv = adSnsInfoCls.getDeclaredMethod("isLocalInvisible").apply { isAccessible = true }
            ctx.hooker.hook(key, "dx.sns-no-ad.ad-local-invisible", isLocalInv) { _ -> true }
            hooks++
        } catch (t: Throwable) {
            DxLog.w(TAG, "AdSnsInfo#isLocalInvisible hook skipped: ${t.message}")
        }

        DxLog.i(TAG, "SnsNoAdFeature installed ($hooks hooks across StorageLogic/Storage/DataFlow/AdSnsInfo)")
        return hooks
    }
}
