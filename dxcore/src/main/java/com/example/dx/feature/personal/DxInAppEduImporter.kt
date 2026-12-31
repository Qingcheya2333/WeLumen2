package com.example.dx.feature.personal

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.DxRuntimeBootstrap
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.globalBg.MaterialMonetPalette
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxConstants
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxLog
import com.example.dx.ui.panel.MiuiPalette
import com.example.dx.ui.panel.MiuiWidgets
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object DxInAppEduImporter {
    private const val TAG = "DxInAppEdu"
    private val mainHandler = Handler(Looper.getMainLooper())

    private const val MODE_SHIGUANG = "shiguang"
    private const val MODE_EDU_DOCK = "edu_dock"

    private val SHIGUANG_BASES = listOf(
        "https://cdn.jsdelivr.net/gh/ShiGuangSchedule/shiguang_warehouse@main",
        "https://ghfast.top/https://raw.githubusercontent.com/ShiGuangSchedule/shiguang_warehouse/main",
        "https://gh-proxy.com/https://raw.githubusercontent.com/ShiGuangSchedule/shiguang_warehouse/main",
        "https://raw.githubusercontent.com/ShiGuangSchedule/shiguang_warehouse/main"
    )

    private val EDUDOCK_BASES = listOf(
        "https://gitee.com/com_haooz_account/edu-ai-dock/raw/main",
        "https://cdn.jsdelivr.net/gh/HaoZai000/edu-ai-dock@main",
        "https://raw.githubusercontent.com/HaoZai000/edu-ai-dock/main"
    )

    data class SchoolEntry(
        val id: String,
        val name: String,
        val initial: String,
        val resourceFolder: String,
        val preloadedAdapters: List<AdapterEntry> = emptyList()
    )

    data class AdapterEntry(
        val schoolId: String,
        val schoolName: String,
        val resourceFolder: String,
        val adapterId: String,
        val adapterName: String,
        val category: String,
        val assetJsPath: String,
        val importUrl: String,
        val description: String,
        val maintainer: String,
        val isShiGuangLayout: Boolean
    )

    @Volatile private var cachedShiGuangSchools: List<SchoolEntry> = emptyList()
    @Volatile private var cachedEduDockSchools: List<SchoolEntry> = emptyList()
    @Volatile private var lastWorkingShiGuangBase: String = SHIGUANG_BASES.first()
    @Volatile private var lastWorkingEduDockBase: String = EDUDOCK_BASES.first()

    private fun resolveCompanionEduImportIntent(activity: Activity): Intent? {
        val pm = activity.packageManager
        val candidatePackages = listOf(DxConstants.MODULE_PACKAGE, "io.github.fllbyx.dxwechat").distinct()
        for (pkg in candidatePackages) {
            val actions = listOf("$pkg.ACTION_EDU_IMPORT", "io.github.fllbyx.dxwechat.ACTION_EDU_IMPORT").distinct()
            for (action in actions) {
                try {
                    val intent = Intent(action).apply {
                        setPackage(pkg)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (pm.resolveActivity(intent, 0) != null) {
                        return intent
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    fun isZygiskStandaloneRuntime(activity: Activity): Boolean {
        val fw = DxRuntimeBootstrap.activeFrameworkLabel
        if (fw.contains("Zygisk", ignoreCase = true)) return true
        return resolveCompanionEduImportIntent(activity) == null
    }

    fun launchEduImport(
        activity: Activity,
        forceInApp: Boolean = false,
        onImported: () -> Unit = {}
    ) {
        if (forceInApp || isZygiskStandaloneRuntime(activity)) {
            show(activity, onImported)
            return
        }
        try {
            val intent = resolveCompanionEduImportIntent(activity)
            if (intent != null) {
                activity.startActivity(intent)
                return
            }
        } catch (_: Throwable) {
        }
        show(activity, onImported)
    }

    private fun canShowDialog(activity: Activity): Boolean =
        !activity.isFinishing && !activity.isDestroyed && activity.window?.decorView?.windowToken != null

    private fun safeShowDialog(activity: Activity, dialog: Dialog): Boolean {
        if (!canShowDialog(activity)) return false
        return try {
            dialog.show()
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun buildThemedModal(
        activity: Activity,
        scheme: MaterialMonetScheme,
        cfg: DxConfig,
        title: String,
        subtitle: String = ""
    ): Pair<Dialog, LinearLayout> {
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val strokeColor = DxUnifiedCardKit.resolveDotLineStrokeColor(scheme, cfg)
        val strokePx = DxUnifiedCardKit.resolveDotLineStrokePx(dp, cfg)
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCanceledOnTouchOutside(true)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = DxUnifiedCardKit.roundBg(scheme.cardSurface, dpPx(24).toFloat(), strokeColor, strokePx)
            setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(16))
        }

        val titleLine = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(View(activity).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(scheme.primary)
            }
            layoutParams = LinearLayout.LayoutParams(dpPx(6), dpPx(6)).apply { marginEnd = dpPx(8) }
        })
        titleLine.addView(TextView(activity).apply {
            text = title
            textSize = 16.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(scheme.onSurface)
            includeFontPadding = false
        })
        root.addView(titleLine)
        if (subtitle.isNotBlank()) {
            root.addView(TextView(activity).apply {
                text = subtitle
                textSize = 12.5f
                setTextColor(scheme.onSurfaceVariant)
                setLineSpacing(dp * 2f, 1f)
                setPadding(dpPx(14), dpPx(6), 0, dpPx(10))
            })
        } else {
            root.addView(View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(1, dpPx(10))
            })
        }

        dialog.setContentView(root)
        dialog.setOnShowListener {
            DxFontManager.applyToViewTree(root)
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.44f)
            val dm = activity.resources.displayMetrics
            val targetW = kotlin.math.min((dm.widthPixels * 0.90f).toInt(), (410f * dp).toInt())
            setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.CENTER)
        }
        return dialog to root
    }

    private fun showDotLineAlert(
        activity: Activity,
        scheme: MaterialMonetScheme,
        palette: MiuiPalette,
        cfg: DxConfig,
        title: String,
        content: String,
        confirmText: String,
        onResult: (Boolean) -> Unit
    ) {
        if (!canShowDialog(activity)) {
            onResult(false)
            return
        }
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = buildThemedModal(activity, scheme, cfg, title.ifBlank { "提示" }, content)
        var resolved = false
        fun finishWith(value: Boolean) {
            if (resolved) return
            resolved = true
            onResult(value)
        }
        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dpPx(8)
            }
        }
        btnRow.addView(TextView(activity).apply {
            text = "取消"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(999).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(8)
            }
            setOnClickListener {
                dialog.dismiss()
                finishWith(false)
            }
        })
        btnRow.addView(TextView(activity).apply {
            text = confirmText.ifBlank { "确定" }
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
            background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                dialog.dismiss()
                finishWith(true)
            }
        })
        root.addView(btnRow)
        dialog.setOnCancelListener { finishWith(false) }
        dialog.setOnDismissListener { finishWith(false) }
        if (!safeShowDialog(activity, dialog)) {
            finishWith(false)
        }
    }

    private fun showDotLinePrompt(
        activity: Activity,
        scheme: MaterialMonetScheme,
        palette: MiuiPalette,
        cfg: DxConfig,
        title: String,
        tip: String,
        defaultText: String,
        onResult: (String?) -> Unit
    ) {
        if (!canShowDialog(activity)) {
            onResult(null)
            return
        }
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val (dialog, root) = buildThemedModal(activity, scheme, cfg, title.ifBlank { "请输入" }, tip)
        var resolved = false
        fun finishWith(value: String?) {
            if (resolved) return
            resolved = true
            onResult(value)
        }
        val et = EditText(activity).apply {
            setText(defaultText)
            hint = tip.ifBlank { "请输入内容" }
            textSize = 13.5f
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setPadding(dpPx(13), dpPx(10), dpPx(13), dpPx(10))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(14).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(12)
            }
        }
        root.addView(et)

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(TextView(activity).apply {
            text = "取消"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(999).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(8)
            }
            setOnClickListener {
                dialog.dismiss()
                finishWith(null)
            }
        })
        btnRow.addView(TextView(activity).apply {
            text = "确定"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.onPrimary)
            setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
            background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                val txt = et.text?.toString().orEmpty()
                dialog.dismiss()
                finishWith(txt)
            }
        })
        root.addView(btnRow)
        dialog.setOnCancelListener { finishWith(null) }
        dialog.setOnDismissListener { finishWith(null) }
        if (!safeShowDialog(activity, dialog)) {
            finishWith(null)
        }
    }

    private fun showDotLineSingleChoice(
        activity: Activity,
        scheme: MaterialMonetScheme,
        palette: MiuiPalette,
        cfg: DxConfig,
        title: String,
        items: Array<String>,
        defaultIdx: Int,
        immediateSelect: Boolean,
        onResult: (Int?) -> Unit
    ) {
        if (!canShowDialog(activity) || items.isEmpty()) {
            onResult(null)
            return
        }
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }
        val strokeColor = DxUnifiedCardKit.resolveDotLineStrokeColor(scheme, cfg)
        val strokePx = DxUnifiedCardKit.resolveDotLineStrokePx(dp, cfg)
        val (dialog, root) = buildThemedModal(activity, scheme, cfg, title.ifBlank { "请选择" })
        var chosen = defaultIdx.coerceIn(0, items.lastIndex)
        var resolved = false
        fun finishWith(value: Int?) {
            if (resolved) return
            resolved = true
            onResult(value)
        }

        val listBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val maxListH = (activity.resources.displayMetrics.heightPixels * 0.48f).toInt()
        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (items.size > 5) maxListH else ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(10) }
            addView(listBox)
        }

        fun renderItems() {
            listBox.removeAllViews()
            items.forEachIndexed { idx, label ->
                val selected = !immediateSelect && idx == chosen
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpPx(12), dpPx(11), dpPx(12), dpPx(11))
                    background = DxUnifiedCardKit.roundBg(
                        if (selected) scheme.primaryContainer else DxUnifiedCardKit.withAlpha(scheme.searchPillSurface, if (scheme.isDark) 0x98 else 0xC4),
                        dpPx(14).toFloat(),
                        if (selected) scheme.primary else DxUnifiedCardKit.withAlpha(strokeColor, 0x95),
                        strokePx
                    )
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpPx(7)
                    }
                    setOnClickListener {
                        chosen = idx
                        if (immediateSelect) {
                            dialog.dismiss()
                            finishWith(idx)
                        } else {
                            renderItems()
                        }
                    }
                }
                row.addView(TextView(activity).apply {
                    text = label
                    textSize = 13.2f
                    setTypeface(if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
                    setTextColor(if (selected) scheme.onPrimaryContainer else scheme.onSurface)
                    setLineSpacing(dp * 1.5f, 1f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (!immediateSelect) {
                    row.addView(TextView(activity).apply {
                        text = if (selected) "✓" else "○"
                        textSize = 14f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(if (selected) scheme.primary else scheme.onSurfaceVariant)
                        setPadding(dpPx(8), 0, 0, 0)
                    })
                }
                listBox.addView(row)
            }
        }
        renderItems()
        root.addView(scroll)

        val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(TextView(activity).apply {
            text = "取消"
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
            background = MiuiWidgets.roundedBg(palette.secondaryBtnBg, dpPx(999).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (!immediateSelect) marginEnd = dpPx(8)
            }
            setOnClickListener {
                dialog.dismiss()
                finishWith(null)
            }
        })
        if (!immediateSelect) {
            btnRow.addView(TextView(activity).apply {
                text = "确定"
                textSize = 13.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(palette.onPrimary)
                setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
                background = MiuiWidgets.rippleRoundedBg(palette.primary, palette.ripple, dpPx(999).toFloat())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    dialog.dismiss()
                    finishWith(chosen)
                }
            })
        }
        root.addView(btnRow)
        dialog.setOnCancelListener { finishWith(null) }
        dialog.setOnDismissListener { finishWith(null) }
        if (!safeShowDialog(activity, dialog)) {
            finishWith(null)
        }
    }

    fun show(activity: Activity, onImported: () -> Unit) {
        if (!canShowDialog(activity)) return
        val cfg = DxConfig.fromContext(activity)
        val isDark = try {
            GlobalBgFeature.isEffectiveDarkMode(activity, cfg)
        } catch (_: Throwable) {
            DxHostBaseSdk.isEffectiveDarkMode(activity)
        }
        val scheme = MaterialMonetPalette.resolve(activity, cfg.getDotLineAccent(), isDark, cfg.getDotLineCustomAccentRgb())
        val palette = MiuiPalette.fromMonet(scheme)
        val dp = activity.resources.displayMetrics.density
        val dpPx = { v: Int -> (v * dp + 0.5f).toInt() }

        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        var repoMode = MODE_SHIGUANG
        var activeAdapter: AdapterEntry? = null
        var pendingConfigJson: String? = null
        var pendingTimeSlotsJson: String? = null
        var activeBaseUrl = lastWorkingShiGuangBase

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = MiuiWidgets.roundedBg(palette.surface, dpPx(20).toFloat(), palette.divider, dpPx(1))
            setPadding(dpPx(14), dpPx(14), dpPx(14), dpPx(14))
        }

        val hdr = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(8))
        }
        val titleTv = TextView(activity).apply {
            text = "独立教务课表导入"
            textSize = 16.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        }
        val subTv = TextView(activity).apply {
            text = "内置拾光仓库 (175+高校) & edu-ai-dock · 无需独立 App"
            textSize = 11f
            setTextColor(palette.textSecondary)
        }
        hdr.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(titleTv)
            addView(subTv)
        })
        hdr.addView(MiuiWidgets.makeChip(activity, "关闭", false, palette, dpPx) { dlg.dismiss() })
        root.addView(hdr)

        val sourceBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(6))
        }
        root.addView(sourceBar)

        val urlBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(10), dpPx(4), dpPx(6), dpPx(4))
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(12).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(6)
            }
        }
        val urlEt = EditText(activity).apply {
            hint = "输入高校教务 / WebVPN 网址，或下方搜索学校"
            textSize = 12.2f
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setSingleLine(true)
            background = null
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val goBtn = MiuiWidgets.makeChip(activity, "前往", true, palette, dpPx, solidPrimary = true) {}
        urlBar.addView(urlEt)
        urlBar.addView(goBtn)
        root.addView(urlBar)

        val statusTv = TextView(activity).apply {
            text = "正在加载拾光高校仓库（175+ 高校）…"
            textSize = 11.2f
            setTextColor(palette.textSecondary)
            setPadding(dpPx(2), 0, dpPx(2), dpPx(6))
        }
        root.addView(statusTv)

        val schoolSearchEt = EditText(activity).apply {
            hint = "搜索高校 / 通用教务 / WakeUp 口令（如 正方 / 北邮）"
            textSize = 12.5f
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setSingleLine(true)
            setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
            background = MiuiWidgets.roundedBg(palette.cardBg, dpPx(11).toFloat(), palette.divider, dpPx(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(6)
            }
        }
        root.addView(schoolSearchEt)

        val dm = activity.resources.displayMetrics
        val bodyH = (dm.heightPixels * 0.50f).toInt()

        val schoolListBox = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val schoolScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bodyH)
            addView(schoolListBox)
        }
        root.addView(schoolScroll)

        val errBanner = TextView(activity).apply {
            visibility = View.GONE
            textSize = 11.2f
            setTextColor(0xFF92400E.toInt())
            setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
            background = MiuiWidgets.roundedBg(0xFFFFF7ED.toInt(), dpPx(10).toFloat(), 0xFFF59E0B.toInt(), dpPx(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(6)
            }
        }

        val webWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bodyH)
        }
        webWrap.addView(errBanner)

        var webViewRef: WebView? = null

        fun resolveJsPromise(id: Int, ok: Boolean, jsonValue: String) {
            mainHandler.post {
                webViewRef?.evaluateJavascript(
                    "window.__dxResolvePromise && window.__dxResolvePromise($id, $ok, ${JSONObject.quote(jsonValue)});",
                    null
                )
            }
        }

        fun persistImportedCourses(coursesJson: String, schoolLabel: String): Boolean {
            val curSnap = PersonalDataStore.load(activity, forceDiskCheck = true)
            val parsed = parseShiGuangCoursesJson(coursesJson)
            if (parsed.isEmpty()) return false
            val nextMeta = mergeMetaFromJs(curSnap.timetableMeta, pendingConfigJson, pendingTimeSlotsJson, schoolLabel)
            PersonalDataStore.replaceSchedule(activity, parsed, nextMeta)
            cfg.setMeHubEnabled(true)
            cfg.setMeHubScheduleEnabled(true)
            mainHandler.post {
                Toast.makeText(activity, "成功导入 ${parsed.size} 节课程至个人空间！", Toast.LENGTH_LONG).show()
                MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true)
                onImported()
            }
            return true
        }

        @SuppressLint("SetJavaScriptEnabled")
        fun createFullBridgeWebView(): WebView {
            val wv = WebView(activity)
            wv.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                userAgentString = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            }
            try {
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
            } catch (_: Throwable) {
            }

            val fullBridge = object {
                @JavascriptInterface
                fun saveCourseConfig(configJson: String?) {
                    pendingConfigJson = configJson
                }

                @JavascriptInterface
                fun savePresetTimeSlots(slotsJson: String?) {
                    pendingTimeSlotsJson = slotsJson
                }

                @JavascriptInterface
                fun saveComboSchedule(comboJson: String?) {
                    if (comboJson.isNullOrBlank()) return
                    try {
                        val obj = JSONObject(comboJson)
                        val slots = obj.optJSONArray("timeSlots")
                            ?: obj.optJSONArray("presetTimeSlots")
                            ?: obj.optJSONArray("nodeTimes")
                        if (slots != null && slots.length() >= 4) {
                            pendingTimeSlotsJson = slots.toString()
                        }
                    } catch (_: Throwable) {
                    }
                }

                @JavascriptInterface
                fun saveImportedCourses(coursesJson: String?): Boolean {
                    if (coursesJson.isNullOrBlank()) return false
                    val label = activeAdapter?.schoolName ?: "教务课表"
                    val ok = persistImportedCourses(coursesJson, label)
                    if (!ok) {
                        mainHandler.post {
                            Toast.makeText(activity, "脚本未解析到有效课程，请确认已进入「我的课表」页", Toast.LENGTH_LONG).show()
                        }
                    }
                    return ok
                }

                @JavascriptInterface
                fun saveCourses(coursesJson: String?) {
                    if (coursesJson.isNullOrBlank()) return
                    val ok = persistImportedCourses(coursesJson, activeAdapter?.schoolName ?: "教务课表")
                    mainHandler.post {
                        if (ok) {
                            dlg.dismiss()
                        } else {
                            Toast.makeText(activity, "当前页面未识别到课表，请先登录并打开课表页再抓取", Toast.LENGTH_LONG).show()
                        }
                    }
                }

                @JavascriptInterface
                fun postCourses(coursesJson: String?) = saveCourses(coursesJson)

                @JavascriptInterface
                fun notifyTaskCompletion() {
                    mainHandler.post {
                        Toast.makeText(activity, "课表导入已完成", Toast.LENGTH_SHORT).show()
                        dlg.dismiss()
                    }
                }

                @JavascriptInterface
                fun toast(msg: String?) {
                    if (msg.isNullOrBlank()) return
                    mainHandler.post { Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show() }
                }

                @JavascriptInterface
                fun showAlert(cbId: Int, title: String, content: String, confirmText: String) {
                    mainHandler.post {
                        showDotLineAlert(activity, scheme, palette, cfg, title, content, confirmText) { ok ->
                            resolveJsPromise(cbId, true, if (ok) "true" else "false")
                        }
                    }
                }

                @JavascriptInterface
                fun showPrompt(cbId: Int, title: String, tip: String, defaultText: String, validatorFn: String) {
                    mainHandler.post {
                        showDotLinePrompt(activity, scheme, palette, cfg, title, tip, defaultText) { result ->
                            val payload = if (result != null) JSONObject.quote(result) else "null"
                            resolveJsPromise(cbId, true, payload)
                        }
                    }
                }

                @JavascriptInterface
                fun showSingleSelection(cbId: Int, title: String, itemsJson: String, defaultIdx: Int) {
                    mainHandler.post {
                        val items = try {
                            val arr = JSONArray(itemsJson)
                            Array(arr.length()) { i -> arr.optString(i, "") }
                        } catch (_: Throwable) {
                            emptyArray()
                        }
                        showDotLineSingleChoice(
                            activity = activity,
                            scheme = scheme,
                            palette = palette,
                            cfg = cfg,
                            title = title,
                            items = items,
                            defaultIdx = defaultIdx,
                            immediateSelect = false
                        ) { chosen ->
                            resolveJsPromise(cbId, true, chosen?.toString() ?: "null")
                        }
                    }
                }
            }

            wv.addJavascriptInterface(fullBridge, "__dxShiguangBridge")
            wv.addJavascriptInterface(fullBridge, "dxEduBridge")
            wv.webChromeClient = WebChromeClient()
            wv.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank() && !url.startsWith("data:") && !url.startsWith("about:")) {
                        urlEt.setText(url)
                    }
                    injectShiguangBridgeShim(view)
                }

                @SuppressLint("WebViewClientOnReceivedSslError")
                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    handler?.proceed()
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString().orEmpty()
                        errBanner.text = "网页无法访问（$desc）：多数高校教务仅限校园网或 WebVPN 访问，可在上方输入 WebVPN 网址，或切回列表搜索「通用工具」使用 WakeUp / 星链口令免校园网导入。"
                        errBanner.visibility = View.VISIBLE
                    }
                }
            }
            return wv
        }

        val webView = createFullBridgeWebView()
        webViewRef = webView
        webWrap.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(webWrap)

        val bottomBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dpPx(8), 0, 0)
        }
        val switchModeBtn = MiuiWidgets.makeChip(activity, "高校列表", false, palette, dpPx) {
            if (webWrap.visibility == View.VISIBLE) {
                webWrap.visibility = View.GONE
                schoolScroll.visibility = View.VISIBLE
                schoolSearchEt.visibility = View.VISIBLE
            } else {
                schoolScroll.visibility = View.GONE
                schoolSearchEt.visibility = View.GONE
                webWrap.visibility = View.VISIBLE
            }
        }
        val genericExtractBtn = MiuiWidgets.makeChip(activity, "通用抓取", false, palette, dpPx) {
            if (webWrap.visibility != View.VISIBLE) {
                Toast.makeText(activity, "请先选择学校或输入教务网址打开课表页", Toast.LENGTH_SHORT).show()
                return@makeChip
            }
            injectShiguangBridgeShim(webView)
            webView.evaluateJavascript(GENERIC_SCHEDULE_EXTRACTOR_JS, null)
        }
        val runAdapterBtn = MiuiWidgets.makeChip(activity, "执行导入", true, palette, dpPx, solidPrimary = true) {
            if (webWrap.visibility != View.VISIBLE) {
                Toast.makeText(activity, "请先选择学校适配器或输入教务网址", Toast.LENGTH_SHORT).show()
                return@makeChip
            }
            val ad = activeAdapter
            if (ad == null || ad.assetJsPath.isBlank()) {
                injectShiguangBridgeShim(webView)
                webView.evaluateJavascript(GENERIC_SCHEDULE_EXTRACTOR_JS, null)
                return@makeChip
            }
            Toast.makeText(activity, "正在拉取并执行「${ad.adapterName}」脚本…", Toast.LENGTH_SHORT).show()
            Thread({
                val relPath = if (ad.isShiGuangLayout) {
                    val p = ad.assetJsPath.trimStart('/')
                    if (p.startsWith("resources/")) p else "resources/${ad.resourceFolder}/$p"
                } else {
                    ad.assetJsPath.trimStart('/')
                }
                val bases = if (ad.isShiGuangLayout) {
                    (listOf(activeBaseUrl) + SHIGUANG_BASES).distinct()
                } else {
                    (listOf(activeBaseUrl) + EDUDOCK_BASES).distinct()
                }
                var script: String? = null
                var lastErr = ""
                for (b in bases) {
                    try {
                        script = httpGetText("${b.trimEnd('/')}/$relPath")
                        if (!script.isNullOrBlank()) {
                            activeBaseUrl = b.trimEnd('/')
                            break
                        }
                    } catch (t: Throwable) {
                        lastErr = t.message ?: "网络异常"
                    }
                }
                mainHandler.post {
                    val s = script
                    if (s.isNullOrBlank()) {
                        Toast.makeText(activity, "适配脚本下载失败（$lastErr），已尝试通用网页抓取", Toast.LENGTH_LONG).show()
                        injectShiguangBridgeShim(webView)
                        webView.evaluateJavascript(GENERIC_SCHEDULE_EXTRACTOR_JS, null)
                    } else {
                        injectShiguangBridgeShim(webView)
                        webView.evaluateJavascript(s, null)
                    }
                }
            }, "dx-inapp-edu-script").start()
        }
        bottomBar.addView(switchModeBtn)
        bottomBar.addView(genericExtractBtn)
        bottomBar.addView(runAdapterBtn)
        root.addView(bottomBar)

        fun openUrlInWebView(rawUrl: String, label: String = "", adapter: AdapterEntry? = null) {
            activeAdapter = adapter
            pendingConfigJson = null
            pendingTimeSlotsJson = null
            errBanner.visibility = View.GONE
            schoolScroll.visibility = View.GONE
            schoolSearchEt.visibility = View.GONE
            webWrap.visibility = View.VISIBLE

            val u = rawUrl.trim()
            if (u.startsWith("http://") || u.startsWith("https://")) {
                urlEt.setText(u)
                statusTv.text = if (label.isNotEmpty()) {
                    "已加载：$label（登录并进入课表页后点右下角「执行导入」）"
                } else {
                    "登录后进入课表页，点击右下角「执行导入」或「通用抓取」"
                }
                webView.loadUrl(u)
            } else if (adapter != null) {
                urlEt.setText("")
                statusTv.text = "工具模式：${adapter.adapterName}（直接点击右下角「执行导入」按提示操作）"
                webView.loadDataWithBaseURL(
                    "https://localhost/",
                    "<html><body style='font-family:sans-serif;padding:24px;color:#222;background:#f7f8fa'><h3>${adapter.adapterName}</h3><p>${adapter.description.ifBlank { "点击右下角「执行导入」开始按提示导入课表。" }}</p></body></html>",
                    "text/html",
                    "UTF-8",
                    null
                )
            } else if (u.isNotEmpty()) {
                val fixed = "https://$u"
                urlEt.setText(fixed)
                statusTv.text = "登录后进入课表页，点击右下角「通用抓取」"
                webView.loadUrl(fixed)
            }
        }

        goBtn.setOnClickListener {
            openUrlInWebView(urlEt.text?.toString().orEmpty(), adapter = activeAdapter)
        }

        fun promptOrLaunchAdapters(schoolName: String, adapters: List<AdapterEntry>) {
            val usable = adapters.filter { it.adapterId != "GENERAL_TOOL_01" && it.adapterId != "GENERAL_TOOL_02" }
                .ifEmpty { adapters }
            if (usable.size == 1) {
                val ad = usable.first()
                openUrlInWebView(ad.importUrl, "${schoolName} · ${ad.adapterName}", ad)
                return
            }
            val labels = usable.map { ad ->
                val catTag = when (ad.category) {
                    "BACHELOR_AND_ASSOCIATE" -> "[本专科] "
                    "POSTGRADUATE" -> "[研究生] "
                    "GENERAL_TOOL" -> "[工具] "
                    else -> ""
                }
                val descPart = if (ad.description.isNotBlank()) "\n${ad.description.take(44)}" else ""
                "$catTag${ad.adapterName}$descPart"
            }.toTypedArray()
            showDotLineSingleChoice(
                activity = activity,
                scheme = scheme,
                palette = palette,
                cfg = cfg,
                title = "$schoolName · 选择教务适配器",
                items = labels,
                defaultIdx = 0,
                immediateSelect = true
            ) { which ->
                if (which != null && which in usable.indices) {
                    val ad = usable[which]
                    openUrlInWebView(ad.importUrl, "${schoolName} · ${ad.adapterName}", ad)
                }
            }
        }

        fun openSchoolAdapters(sc: SchoolEntry) {
            if (sc.preloadedAdapters.isNotEmpty()) {
                promptOrLaunchAdapters(sc.name, sc.preloadedAdapters)
                return
            }
            statusTv.text = "正在获取「${sc.name}」教务适配脚本…"
            Thread({
                val bases = (listOf(activeBaseUrl) + SHIGUANG_BASES).distinct()
                var adapters: List<AdapterEntry>? = null
                var lastErr = ""
                for (b in bases) {
                    try {
                        val yaml = httpGetText("${b.trimEnd('/')}/resources/${sc.resourceFolder}/adapters.yaml")
                        val parsed = parseShiGuangAdaptersYaml(sc, yaml)
                        if (parsed.isNotEmpty()) {
                            adapters = parsed
                            activeBaseUrl = b.trimEnd('/')
                            lastWorkingShiGuangBase = activeBaseUrl
                            break
                        }
                    } catch (t: Throwable) {
                        lastErr = t.message ?: "读取失败"
                    }
                }
                mainHandler.post {
                    val res = adapters
                    if (res != null && res.isNotEmpty()) {
                        promptOrLaunchAdapters(sc.name, res)
                    } else {
                        statusTv.text = "未获取到「${sc.name}」脚本（$lastErr），可在上方直接输入贵校教务网址"
                        Toast.makeText(activity, "拉取适配器失败，可直接输入教务网址后点「通用抓取」", Toast.LENGTH_LONG).show()
                    }
                }
            }, "dx-inapp-edu-adapters").start()
        }

        fun currentSchools(): List<SchoolEntry> =
            if (repoMode == MODE_SHIGUANG) cachedShiGuangSchools else cachedEduDockSchools

        fun renderSchools(query: String) {
            schoolListBox.removeAllViews()
            val all = currentSchools()
            val q = query.trim().lowercase()
            val matches = if (q.isEmpty()) all.take(50) else all.filter {
                it.name.lowercase().contains(q) ||
                    it.id.lowercase().contains(q) ||
                    it.resourceFolder.lowercase().contains(q) ||
                    it.preloadedAdapters.any { ad -> ad.adapterName.lowercase().contains(q) }
            }.take(60)
            if (matches.isEmpty()) {
                schoolListBox.addView(TextView(activity).apply {
                    text = if (all.isEmpty()) {
                        "暂未拉取到高校目录，可切换上方仓库源、点「文件导入」，或直接输入贵校教务/WebVPN 网址抓取"
                    } else {
                        "未匹配到「$query」，可尝试搜索「正方 / 强智 / 通用工具」或直接输入教务网址"
                    }
                    textSize = 12.2f
                    setTextColor(palette.textSecondary)
                    setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
                })
                return
            }
            for (sc in matches) {
                val isGeneric = sc.id == "GLOBAL_TOOLS" || sc.id.endsWith("_jiaowu")
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dpPx(12), dpPx(9), dpPx(12), dpPx(9))
                    background = MiuiWidgets.roundedBg(
                        palette.cardBg,
                        dpPx(12).toFloat(),
                        if (isGeneric) palette.primary else palette.divider,
                        dpPx(1)
                    )
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dpPx(6)
                    }
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(activity).apply {
                        text = sc.name
                        textSize = 13.5f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(palette.textPrimary)
                    })
                    col.addView(TextView(activity).apply {
                        text = when {
                            sc.id == "GLOBAL_TOOLS" -> "WakeUp 口令 / 星链分享码等免校园网工具"
                            sc.id.endsWith("_jiaowu") -> "通用教务适配 · 同系统高校直接可用"
                            sc.preloadedAdapters.isNotEmpty() -> "${sc.preloadedAdapters.size} 个可用适配器"
                            else -> "拾光仓库适配 · 点击选择教务脚本"
                        }
                        textSize = 10.8f
                        setTextColor(palette.textSecondary)
                    })
                    addView(col)
                    addView(TextView(activity).apply {
                        text = "选择 ›"
                        textSize = 12f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(palette.primary)
                    })
                    setOnClickListener { openSchoolAdapters(sc) }
                }
                schoolListBox.addView(row)
            }
        }

        fun loadCatalogForCurrentMode() {
            val cached = currentSchools()
            if (cached.isNotEmpty()) {
                val srcLabel = if (repoMode == MODE_SHIGUANG) "拾光官方仓库" else "edu-ai-dock"
                statusTv.text = "[$srcLabel] 已加载 ${cached.size} 所高校/通用工具 · 点击学校即可直连导入"
                renderSchools(schoolSearchEt.text?.toString().orEmpty())
                return
            }
            statusTv.text = if (repoMode == MODE_SHIGUANG) "正在同步拾光仓库索引…" else "正在同步 edu-ai-dock 索引…"
            Thread({
                var loaded: List<SchoolEntry> = emptyList()
                var usedBase = ""
                var lastErr = ""
                if (repoMode == MODE_SHIGUANG) {
                    for (b in (listOf(lastWorkingShiGuangBase) + SHIGUANG_BASES).distinct()) {
                        try {
                            val yaml = httpGetText("${b.trimEnd('/')}/index/root_index.yaml")
                            val parsed = parseShiGuangRootIndexYaml(yaml)
                            if (parsed.isNotEmpty()) {
                                loaded = parsed
                                usedBase = b.trimEnd('/')
                                cachedShiGuangSchools = parsed
                                lastWorkingShiGuangBase = usedBase
                                break
                            }
                        } catch (t: Throwable) {
                            lastErr = t.message ?: "网络异常"
                        }
                    }
                } else {
                    for (b in (listOf(lastWorkingEduDockBase) + EDUDOCK_BASES).distinct()) {
                        try {
                            val json = httpGetText("${b.trimEnd('/')}/index/school_index.json")
                            val parsed = parseEduDockSchoolIndexJson(json)
                            if (parsed.isNotEmpty()) {
                                loaded = parsed
                                usedBase = b.trimEnd('/')
                                cachedEduDockSchools = parsed
                                lastWorkingEduDockBase = usedBase
                                break
                            }
                        } catch (t: Throwable) {
                            lastErr = t.message ?: "网络异常"
                        }
                    }
                }
                mainHandler.post {
                    if (loaded.isNotEmpty()) {
                        activeBaseUrl = usedBase
                        val srcLabel = if (repoMode == MODE_SHIGUANG) "拾光官方仓库" else "edu-ai-dock"
                        statusTv.text = "[$srcLabel] 已加载 ${loaded.size} 所高校/通用工具 · 点击学校即可直连导入"
                    } else {
                        statusTv.text = "目录拉取失败（$lastErr），可切换源或直接在上方输入教务网址"
                    }
                    renderSchools(schoolSearchEt.text?.toString().orEmpty())
                }
            }, "dx-inapp-edu-index").start()
        }

        fun renderSourceBar() {
            sourceBar.removeAllViews()
            sourceBar.addView(
                MiuiWidgets.makeChip(activity, "拾光仓库", repoMode == MODE_SHIGUANG, palette, dpPx, solidPrimary = repoMode == MODE_SHIGUANG) {
                    if (repoMode != MODE_SHIGUANG) {
                        repoMode = MODE_SHIGUANG
                        activeBaseUrl = lastWorkingShiGuangBase
                        webWrap.visibility = View.GONE
                        schoolScroll.visibility = View.VISIBLE
                        schoolSearchEt.visibility = View.VISIBLE
                        renderSourceBar()
                        loadCatalogForCurrentMode()
                    }
                }
            )
            sourceBar.addView(
                MiuiWidgets.makeChip(activity, "edu-ai-dock", repoMode == MODE_EDU_DOCK, palette, dpPx, solidPrimary = repoMode == MODE_EDU_DOCK) {
                    if (repoMode != MODE_EDU_DOCK) {
                        repoMode = MODE_EDU_DOCK
                        activeBaseUrl = lastWorkingEduDockBase
                        webWrap.visibility = View.GONE
                        schoolScroll.visibility = View.VISIBLE
                        schoolSearchEt.visibility = View.VISIBLE
                        renderSourceBar()
                        loadCatalogForCurrentMode()
                    }
                }
            )
            sourceBar.addView(
                MiuiWidgets.makeChip(activity, "本地文件导入", false, palette, dpPx) {
                    dlg.dismiss()
                    MePersonalHubEngine.launchScheduleImportPicker(activity) {
                        onImported()
                    }
                }
            )
        }
        renderSourceBar()

        schoolSearchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                renderSchools(s?.toString().orEmpty())
            }
        })

        loadCatalogForCurrentMode()

        dlg.setOnDismissListener {
            try {
                webView.stopLoading()
                webView.destroy()
            } catch (_: Throwable) {
            }
            webViewRef = null
        }

        dlg.setContentView(root)
        dlg.setOnShowListener {
            DxFontManager.applyToViewTree(root)
        }
        dlg.window?.setLayout((dm.widthPixels * 0.94).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        safeShowDialog(activity, dlg)
    }

    private fun injectShiguangBridgeShim(wv: WebView?) {
        val shim = """
            (function(){
              if (window.__dxBridgeInstalled) return;
              window.__dxBridgeInstalled = true;
              var seq = 1;
              var pending = {};
              window.__dxResolvePromise = function(id, ok, payloadJson) {
                var cb = pending[id];
                if (!cb) return;
                delete pending[id];
                try {
                  var val = payloadJson === undefined ? undefined : JSON.parse(payloadJson);
                  if (ok) cb.resolve(val); else cb.reject(new Error(String(val || 'failed')));
                } catch(e) {
                  if (ok) cb.resolve(payloadJson); else cb.reject(e);
                }
              };
              function callAsync(fn) {
                return new Promise(function(resolve, reject) {
                  var id = seq++;
                  pending[id] = { resolve: resolve, reject: reject };
                  try { fn(id); } catch(e) { delete pending[id]; reject(e); }
                });
              }
              var syncBridge = {
                showToast: function(m) { __dxShiguangBridge.toast(String(m || '')); },
                toast: function(m) { __dxShiguangBridge.toast(String(m || '')); },
                notifyTaskCompletion: function() { __dxShiguangBridge.notifyTaskCompletion(); }
              };
              var promiseBridge = {
                saveCourseConfig: function(j) {
                  __dxShiguangBridge.saveCourseConfig(typeof j === 'string' ? j : JSON.stringify(j));
                  return Promise.resolve(true);
                },
                savePresetTimeSlots: function(j) {
                  __dxShiguangBridge.savePresetTimeSlots(typeof j === 'string' ? j : JSON.stringify(j));
                  return Promise.resolve(true);
                },
                saveComboSchedule: function(j) {
                  __dxShiguangBridge.saveComboSchedule(typeof j === 'string' ? j : JSON.stringify(j));
                  return Promise.resolve(true);
                },
                saveImportedCourses: function(j) {
                  var ok = __dxShiguangBridge.saveImportedCourses(typeof j === 'string' ? j : JSON.stringify(j));
                  return Promise.resolve(!!ok);
                },
                toast: function(m) {
                  __dxShiguangBridge.toast(String(m || ''));
                  return Promise.resolve(true);
                },
                showToast: function(m) {
                  __dxShiguangBridge.toast(String(m || ''));
                  return Promise.resolve(true);
                },
                showAlert: function(title, content, confirmText) {
                  return callAsync(function(id) {
                    __dxShiguangBridge.showAlert(id, String(title || '提示'), String(content || ''), String(confirmText || '确定'));
                  });
                },
                showPrompt: function(title, tip, defaultText, validatorFn) {
                  return callAsync(function(id) {
                    __dxShiguangBridge.showPrompt(id, String(title || '请输入'), String(tip || ''), String(defaultText || ''), String(validatorFn || ''));
                  });
                },
                showSingleSelection: function(title, itemsJson, defaultIdx) {
                  var jsonStr = typeof itemsJson === 'string' ? itemsJson : JSON.stringify(itemsJson || []);
                  return callAsync(function(id) {
                    __dxShiguangBridge.showSingleSelection(id, String(title || '请选择'), jsonStr, Number(defaultIdx || 0));
                  });
                }
              };
              window.shiguangBridge = syncBridge;
              window.shiguangBridgePromise = promiseBridge;
              window.AndroidBridge = syncBridge;
              window.AndroidBridgePromise = promiseBridge;
            })();
        """.trimIndent()
        wv?.evaluateJavascript(shim, null)
    }

    private fun httpGetText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 9000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "DX-EduBridge/1.0")
        }
        try {
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${conn.responseCode}")
            }
            return BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun stripYamlComment(value: String): String {
        var inSingle = false
        var inDouble = false
        for (i in value.indices) {
            val c = value[i]
            if (c == '\'' && !inDouble) inSingle = !inSingle
            else if (c == '"' && !inSingle && (i == 0 || value[i - 1] != '\\')) inDouble = !inDouble
            else if (c == '#' && !inSingle && !inDouble) return value.substring(0, i)
        }
        return value
    }

    private fun unquoteYaml(raw: String): String {
        val noComment = stripYamlComment(raw).trim()
        if (noComment.length >= 2 &&
            ((noComment.startsWith("\"") && noComment.endsWith("\"")) ||
                (noComment.startsWith("'") && noComment.endsWith("'")))
        ) {
            return noComment.substring(1, noComment.length - 1).replace("\\\"", "\"")
        }
        return noComment
    }

    private fun parseShiGuangRootIndexYaml(yaml: String): List<SchoolEntry> {
        val list = ArrayList<SchoolEntry>(256)
        var id = ""
        var name = ""
        var initial = ""
        var folder = ""
        fun flush() {
            if (id.isNotBlank() && name.isNotBlank()) {
                list.add(
                    SchoolEntry(
                        id = id,
                        name = name,
                        initial = initial.ifBlank { id.first().uppercaseChar().toString() },
                        resourceFolder = folder.ifBlank { id }
                    )
                )
            }
            id = ""; name = ""; initial = ""; folder = ""
        }
        for (rawLine in yaml.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val kvLine = if (trimmed.startsWith("- ")) {
                flush()
                trimmed.removePrefix("- ").trim()
            } else {
                trimmed
            }
            val colon = kvLine.indexOf(':')
            if (colon <= 0) continue
            val key = kvLine.substring(0, colon).trim()
            val valStr = unquoteYaml(kvLine.substring(colon + 1))
            when (key) {
                "id" -> id = valStr
                "name" -> name = valStr
                "initial" -> initial = valStr
                "resource_folder" -> folder = valStr
            }
        }
        flush()
        return list
    }

    private fun parseShiGuangAdaptersYaml(school: SchoolEntry, yaml: String): List<AdapterEntry> {
        val list = ArrayList<AdapterEntry>(8)
        var adapterId = ""
        var adapterName = ""
        var category = ""
        var jsPath = ""
        var importUrl = ""
        var maintainer = ""
        var desc = ""
        fun flush() {
            if (adapterName.isNotBlank() && jsPath.isNotBlank()) {
                list.add(
                    AdapterEntry(
                        schoolId = school.id,
                        schoolName = school.name,
                        resourceFolder = school.resourceFolder,
                        adapterId = adapterId.ifBlank { "${school.id}_${list.size}" },
                        adapterName = adapterName,
                        category = category,
                        assetJsPath = jsPath,
                        importUrl = importUrl,
                        description = desc,
                        maintainer = maintainer,
                        isShiGuangLayout = true
                    )
                )
            }
            adapterId = ""; adapterName = ""; category = ""; jsPath = ""; importUrl = ""; maintainer = ""; desc = ""
        }
        for (rawLine in yaml.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val kvLine = if (trimmed.startsWith("- ")) {
                flush()
                trimmed.removePrefix("- ").trim()
            } else {
                trimmed
            }
            val colon = kvLine.indexOf(':')
            if (colon <= 0) continue
            val key = kvLine.substring(0, colon).trim()
            val valStr = unquoteYaml(kvLine.substring(colon + 1))
            when (key) {
                "adapter_id" -> adapterId = valStr
                "adapter_name" -> adapterName = valStr
                "category" -> category = valStr
                "asset_js_path" -> jsPath = valStr
                "import_url" -> importUrl = valStr
                "maintainer" -> maintainer = valStr
                "description" -> desc = valStr
            }
        }
        flush()
        return list
    }

    private fun parseEduDockSchoolIndexJson(body: String): List<SchoolEntry> {
        val root = JSONObject(body)
        val schools = root.optJSONArray("schools") ?: return emptyList()
        val out = ArrayList<SchoolEntry>(schools.length())
        for (i in 0 until schools.length()) {
            val sc = schools.optJSONObject(i) ?: continue
            val sid = sc.optString("id", "")
            val sname = sc.optString("name", "")
            val adArr = sc.optJSONArray("adapters") ?: continue
            val adapters = ArrayList<AdapterEntry>(adArr.length())
            for (j in 0 until adArr.length()) {
                val ad = adArr.optJSONObject(j) ?: continue
                val jsPath = ad.optString("asset_js_path", "").trim()
                if (jsPath.isEmpty()) continue
                adapters.add(
                    AdapterEntry(
                        schoolId = sid,
                        schoolName = sname,
                        resourceFolder = sid,
                        adapterId = ad.optString("adapter_id", "${sid}_$j"),
                        adapterName = ad.optString("adapter_name", sname),
                        category = ad.optString("category", ""),
                        assetJsPath = jsPath,
                        importUrl = ad.optString("import_url", "").trim(),
                        description = ad.optString("description", ""),
                        maintainer = ad.optString("maintainer", ""),
                        isShiGuangLayout = false
                    )
                )
            }
            if (adapters.isNotEmpty()) {
                out.add(
                    SchoolEntry(
                        id = sid,
                        name = sname,
                        initial = sc.optString("initial", sid.take(1)),
                        resourceFolder = sid,
                        preloadedAdapters = adapters
                    )
                )
            }
        }
        return out
    }

    private fun parseShiGuangCoursesJson(rawJson: String): List<PersonalDataStore.CourseItem> {
        val out = ArrayList<PersonalDataStore.CourseItem>()
        val colorMap = HashMap<String, Int>()
        try {
            val arr = JSONArray(rawJson)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name", o.optString("courseName", "")).trim()
                if (name.isEmpty()) continue
                val room = o.optString("position", o.optString("room", o.optString("location", ""))).trim()
                val teacher = o.optString("teacher", "").trim()
                val day = o.optInt("day", o.optInt("dayOfWeek", 1)).coerceIn(1, 7)
                val startSec = o.optInt("startSection", o.optInt("startNode", 1)).coerceIn(1, 14)
                val endSec = o.optInt("endSection", startSec + o.optInt("step", 2) - 1).coerceAtLeast(startSec)
                val step = (endSec - startSec + 1).coerceIn(1, 8)

                var startW = o.optInt("startWeek", 1).coerceIn(1, 30)
                var endW = o.optInt("endWeek", 20).coerceIn(startW, 30)
                var weekType = o.optInt("type", o.optInt("weekType", 0)).coerceIn(0, 2)
                val weeksArr = o.optJSONArray("weeks")
                if (weeksArr != null && weeksArr.length() > 0) {
                    val ws = ArrayList<Int>(weeksArr.length())
                    for (k in 0 until weeksArr.length()) {
                        val w = weeksArr.optInt(k, -1)
                        if (w in 1..30) ws.add(w)
                    }
                    if (ws.isNotEmpty()) {
                        ws.sort()
                        startW = ws.first()
                        endW = ws.last()
                        weekType = when {
                            ws.size >= 2 && ws.all { it % 2 == 1 } -> 1
                            ws.size >= 2 && ws.all { it % 2 == 0 } -> 2
                            else -> 0
                        }
                    }
                }
                val accent = colorMap.getOrPut(name) { colorMap.size % 6 }
                out.add(
                    PersonalDataStore.CourseItem(
                        id = "edu_${day}_${startSec}_${i}_${System.currentTimeMillis() and 0xFFFF}",
                        name = name,
                        room = room,
                        teacher = teacher,
                        dayOfWeek = day,
                        startNode = startSec,
                        step = step,
                        startWeek = startW,
                        endWeek = endW,
                        weekType = weekType,
                        accentIndex = accent
                    )
                )
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "parseShiGuangCoursesJson error: ${t.message}")
        }
        return out
    }

    private fun mergeMetaFromJs(
        base: PersonalDataStore.TimetableMeta,
        configJson: String?,
        presetTimeSlotsJson: String?,
        schoolLabel: String
    ): PersonalDataStore.TimetableMeta {
        var name = schoolLabel.ifBlank { base.semesterName }
        var startIso = base.semesterStartIso
        var totalWeeks = base.totalWeeks
        var nodeTimes = base.nodeTimes

        fun parseSlots(arr: JSONArray?): List<Pair<String, String>>? {
            if (arr == null || arr.length() < 4) return null
            val list = ArrayList<Pair<String, String>>(arr.length())
            for (k in 0 until arr.length()) {
                val sObj = arr.optJSONObject(k) ?: continue
                val st = sObj.optString("startTime", sObj.optString("s", ""))
                val et = sObj.optString("endTime", sObj.optString("e", ""))
                if (st.contains(":") && et.contains(":")) list.add(st to et)
            }
            return if (list.size >= 4) list else null
        }

        if (!configJson.isNullOrBlank()) {
            try {
                val cfgObj = JSONObject(configJson)
                val sd = cfgObj.optString("semesterStartDate", cfgObj.optString("startDate", "")).trim()
                if (sd.length >= 8) startIso = sd.take(10)
                val tw = cfgObj.optInt("semesterTotalWeeks", cfgObj.optInt("maxWeek", totalWeeks))
                if (tw in 1..30) totalWeeks = tw
                parseSlots(cfgObj.optJSONArray("timeSlots") ?: cfgObj.optJSONArray("nodeTimes"))?.let { nodeTimes = it }
            } catch (_: Throwable) {
            }
        }
        if (!presetTimeSlotsJson.isNullOrBlank()) {
            try {
                parseSlots(JSONArray(presetTimeSlotsJson))?.let { nodeTimes = it }
            } catch (_: Throwable) {
            }
        }
        return PersonalDataStore.TimetableMeta(
            semesterName = name,
            semesterStartIso = startIso,
            totalWeeks = totalWeeks,
            nodeTimes = nodeTimes
        )
    }

    private const val GENERIC_SCHEDULE_EXTRACTOR_JS = """
        (function() {
          try {
            var res = [];
            var seen = {};
            function scanDoc(doc) {
              if (!doc) return;
              var tables = doc.querySelectorAll('table');
              for (var t = 0; t < tables.length; t++) {
                var rows = tables[t].rows;
                if (!rows || rows.length < 4) continue;
                var headerText = (rows[0].innerText || '') + (rows[1] ? rows[1].innerText : '');
                if (headerText.indexOf('星期') < 0 && headerText.indexOf('周一') < 0) continue;
                for (var r = 1; r < rows.length; r++) {
                  var cells = rows[r].cells;
                  if (!cells || cells.length < 5) continue;
                  var nodeMatch = (cells[0].innerText || '').match(/\d+/);
                  var startNode = nodeMatch ? parseInt(nodeMatch[0], 10) : r;
                  if (startNode < 1 || startNode > 12) startNode = Math.min(12, Math.max(1, r));
                  var offset = (cells.length >= 8) ? 1 : 0;
                  for (var c = offset; c < cells.length && (c - offset) < 7; c++) {
                    var txt = (cells[c].innerText || '').trim();
                    if (!txt || txt.length < 2) continue;
                    var lines = txt.split(/\n+/).map(function(s){return s.trim();}).filter(Boolean);
                    if (!lines.length) continue;
                    var day = (c - offset) + 1;
                    var name = lines[0].slice(0, 28);
                    var room = lines.length >= 3 ? lines[2].slice(0, 24) : (lines.length >= 2 ? lines[1].slice(0, 24) : '');
                    var teacher = lines.length >= 4 ? lines[3].slice(0, 16) : '';
                    var wMatch = txt.match(/(\d+)\s*[-~至]\s*(\d+)\s*周/);
                    var sw = wMatch ? parseInt(wMatch[1], 10) : 1;
                    var ew = wMatch ? parseInt(wMatch[2], 10) : 18;
                    var key = day + ':' + startNode + ':' + name;
                    if (seen[key]) continue;
                    seen[key] = true;
                    res.push({name: name, day: day, startNode: startNode, step: Math.min(4, Math.max(1, cells[c].rowSpan || 2)), startWeek: sw, endWeek: ew, position: room, teacher: teacher, weekType: 0});
                  }
                }
              }
              var frames = doc.querySelectorAll('iframe, frame');
              for (var i = 0; i < frames.length; i++) {
                try { scanDoc(frames[i].contentDocument); } catch (e) {}
              }
            }
            scanDoc(document);
            if (window.dxEduBridge) window.dxEduBridge.saveCourses(JSON.stringify(res));
          } catch (err) {
            if (window.dxEduBridge) window.dxEduBridge.saveCourses('[]');
          }
        })();
    """
}
