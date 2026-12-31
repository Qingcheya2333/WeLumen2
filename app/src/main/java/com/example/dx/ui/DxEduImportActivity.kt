package com.example.dx.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.http.SslError
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.service.DxHubBridgeStorage
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class DxEduImportActivity : Activity() {

    companion object {
        const val ACTION_EDU_IMPORT = "io.github.fllbyx.dxwechat.ACTION_EDU_IMPORT"
        private const val PREFS_NAME = "dx_edu_prefs"
        private const val KEY_REPO_MODE = "edu_repo_mode"
        private const val KEY_CUSTOM_BASE = "edu_custom_base"

        private const val MODE_SHIGUANG = "shiguang"
        private const val MODE_EDU_DOCK = "edu_dock"
        private const val MODE_CUSTOM = "custom"

        private const val SHIGUANG_JSDELIVR = "https://cdn.jsdelivr.net/gh/ShiGuangSchedule/shiguang_warehouse@main"
        private const val SHIGUANG_GITHUB_RAW = "https://raw.githubusercontent.com/ShiGuangSchedule/shiguang_warehouse/main"
        private const val SHIGUANG_GHPROXY = "https://gh-proxy.com/https://raw.githubusercontent.com/ShiGuangSchedule/shiguang_warehouse/main"

        private const val EDUDOCK_GITEE_RAW = "https://gitee.com/com_haooz_account/edu-ai-dock/raw/main"
        private const val EDUDOCK_GITHUB_RAW = "https://raw.githubusercontent.com/HaoZai000/edu-ai-dock/main"
    }

    private data class SchoolEntry(
        val id: String,
        val name: String,
        val initial: String,
        val resourceFolder: String,
        val preloadedAdapters: List<AdapterEntry> = emptyList()
    )

    private data class AdapterEntry(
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

    private val mainHandler = Handler(Looper.getMainLooper())
    private var allSchools: List<SchoolEntry> = emptyList()
    private var repoMode: String = MODE_SHIGUANG
    private var customBaseUrl: String = SHIGUANG_JSDELIVR
    private var activeBaseUrl: String = SHIGUANG_JSDELIVR
    private var activeAdapter: AdapterEntry? = null
    private var pendingConfigJson: String? = null
    private var pendingTimeSlotsJson: String? = null

    private lateinit var rootBox: LinearLayout
    private lateinit var schoolListContainer: LinearLayout
    private lateinit var statusTv: TextView
    private var webView: WebView? = null
    private var webTitleTv: TextView? = null

    private val dp: Float get() = resources.displayMetrics.density
    private fun dpPx(v: Int): Int = (v * dp + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        repoMode = prefs.getString(KEY_REPO_MODE, MODE_SHIGUANG) ?: MODE_SHIGUANG
        customBaseUrl = prefs.getString(KEY_CUSTOM_BASE, SHIGUANG_JSDELIVR).orEmpty().ifBlank { SHIGUANG_JSDELIVR }

        rootBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF4F5F7.toInt())
            setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(14))
        }
        setContentView(rootBox)
        DxWindowInsets.apply(this, rootBox, dark = false, background = 0xFFF4F5F7.toInt())
        buildSchoolBrowserUi()
        loadSchoolIndexAsync()
    }

    private fun roundedBg(fill: Int, stroke: Int = 0xFFD5DCE6.toInt(), rDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = rDp * dp
            setColor(fill)
            setStroke(dpPx(1), stroke)
        }

    private fun buildSchoolBrowserUi() {
        rootBox.removeAllViews()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(10))
        }
        val backBtn = TextView(this).apply {
            text = "‹"
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(0xFF14161B.toInt())
            background = roundedBg(Color.WHITE, rDp = 16)
            layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(34)).apply { marginEnd = dpPx(10) }
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "教务课表一键导入"
            textSize = 18f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xFF14161B.toInt())
        })
        titleCol.addView(TextView(this).apply {
            text = "兼容 拾光仓库 (shiguang_warehouse) & edu-ai-dock"
            textSize = 11.2f
            setTextColor(0xFF666E7C.toInt())
        })
        val repoBtn = TextView(this).apply {
            text = "切换源"
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xFF14161B.toInt())
            setPadding(dpPx(10), dpPx(6), dpPx(10), dpPx(6))
            background = roundedBg(Color.WHITE, rDp = 11)
            setOnClickListener { showRepoConfigDialog() }
        }
        header.addView(backBtn)
        header.addView(titleCol)
        header.addView(repoBtn)
        rootBox.addView(header)

        val sourceRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dpPx(8))
        }
        fun addSourceChip(label: String, mode: String) {
            val selected = repoMode == mode
            sourceRow.addView(TextView(this).apply {
                text = label
                textSize = 11.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(if (selected) Color.WHITE else 0xFF3A4150.toInt())
                setPadding(dpPx(11), dpPx(6), dpPx(11), dpPx(6))
                background = roundedBg(
                    fill = if (selected) 0xFF14161B.toInt() else Color.WHITE,
                    stroke = if (selected) 0xFF14161B.toInt() else 0xFFD5DCE6.toInt(),
                    rDp = 999
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dpPx(6) }
                setOnClickListener {
                    if (repoMode != mode) {
                        repoMode = mode
                        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_REPO_MODE, mode).apply()
                        buildSchoolBrowserUi()
                        loadSchoolIndexAsync()
                    }
                }
            })
        }
        addSourceChip("拾光官方仓库", MODE_SHIGUANG)
        addSourceChip("edu-ai-dock", MODE_EDU_DOCK)
        if (repoMode == MODE_CUSTOM) addSourceChip("自定义源", MODE_CUSTOM)
        rootBox.addView(sourceRow)

        val searchEt = EditText(this).apply {
            hint = "搜索高校名称、通用教务或口令导入（如：正方 / WakeUp / 北邮）…"
            textSize = 13.5f
            setTextColor(0xFF14161B.toInt())
            setHintTextColor(0xFF8A94A6.toInt())
            setSingleLine(true)
            setPadding(dpPx(13), dpPx(10), dpPx(13), dpPx(10))
            background = roundedBg(Color.WHITE, 0xFF14161B.toInt(), rDp = 14)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(8)
            }
        }
        rootBox.addView(searchEt)

        statusTv = TextView(this).apply {
            text = "正在加载学校适配索引…"
            textSize = 11.5f
            setTextColor(0xFF666E7C.toInt())
            setPadding(dpPx(4), 0, dpPx(4), dpPx(8))
        }
        rootBox.addView(statusTv)

        schoolListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(schoolListContainer)
        }
        rootBox.addView(scroll)

        searchEt.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderSchoolList(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun candidateBasesForCurrentMode(): List<String> = when (repoMode) {
        MODE_SHIGUANG -> listOf(SHIGUANG_JSDELIVR, SHIGUANG_GITHUB_RAW, SHIGUANG_GHPROXY)
        MODE_EDU_DOCK -> listOf(EDUDOCK_GITEE_RAW, EDUDOCK_GITHUB_RAW)
        else -> listOf(customBaseUrl, SHIGUANG_JSDELIVR, EDUDOCK_GITEE_RAW).distinct()
    }

    private fun loadSchoolIndexAsync() {
        statusTv.text = if (repoMode == MODE_SHIGUANG) {
            "正在同步拾光仓库索引 (shiguang_warehouse)…"
        } else {
            "正在同步学校适配索引…"
        }
        Thread({
            val bases = candidateBasesForCurrentMode()
            var loaded: List<SchoolEntry>? = null
            var usedBase = bases.first()
            var lastErr = ""

            for (base in bases) {
                val cleanBase = base.trimEnd('/')

                if (repoMode != MODE_EDU_DOCK) {
                    try {
                        val yaml = httpGetText("$cleanBase/index/root_index.yaml")
                        val parsed = parseShiGuangRootIndexYaml(yaml)
                        if (parsed.isNotEmpty()) {
                            loaded = parsed
                            usedBase = cleanBase
                            break
                        }
                    } catch (t: Throwable) {
                        lastErr = t.message ?: "网络异常"
                    }
                }

                if (repoMode != MODE_SHIGUANG) {
                    try {
                        val body = httpGetText("$cleanBase/index/school_index.json")
                        val parsed = parseEduDockSchoolIndexJson(body)
                        if (parsed.isNotEmpty()) {
                            loaded = parsed
                            usedBase = cleanBase
                            break
                        }
                    } catch (t: Throwable) {
                        lastErr = t.message ?: "网络异常"
                    }
                }
            }

            mainHandler.post {
                if (loaded != null) {
                    activeBaseUrl = usedBase
                    allSchools = loaded
                    val srcName = if (repoMode == MODE_SHIGUANG) "拾光官方仓库" else "edu-ai-dock"
                    statusTv.text = "[$srcName] 已加载 ${loaded.size} 所高校/通用工具（点击选择适配器即可导入）"
                    renderSchoolList("")
                } else {
                    statusTv.text = "索引加载失败：$lastErr（可点击右上角「切换源」或切换上方仓库）"
                }
            }
        }, "dx-edu-index").start()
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
            id = ""
            name = ""
            initial = ""
            folder = ""
        }

        for (rawLine in yaml.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val isNewItem = trimmed.startsWith("- ")
            val kvLine = if (isNewItem) {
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
            adapterId = ""
            adapterName = ""
            category = ""
            jsPath = ""
            importUrl = ""
            maintainer = ""
            desc = ""
        }

        for (rawLine in yaml.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val isNewItem = trimmed.startsWith("- ")
            val kvLine = if (isNewItem) {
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
                val url = ad.optString("import_url", "").trim()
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
                        importUrl = url,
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

    private fun renderSchoolList(query: String) {
        schoolListContainer.removeAllViews()
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            allSchools.take(60)
        } else {
            allSchools.filter {
                it.name.lowercase().contains(q) ||
                    it.id.lowercase().contains(q) ||
                    it.initial.lowercase() == q ||
                    it.preloadedAdapters.any { ad -> ad.adapterName.lowercase().contains(q) }
            }.take(80)
        }
        if (filtered.isEmpty()) {
            schoolListContainer.addView(TextView(this).apply {
                text = if (allSchools.isEmpty()) "暂无数据" else "未找到匹配「$query」的学校或工具"
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(0xFF666E7C.toInt())
                setPadding(0, dpPx(32), 0, dpPx(32))
            })
            return
        }
        for (sc in filtered) {
            val isGeneric = sc.id == "GLOBAL_TOOLS" || sc.id.endsWith("_jiaowu")
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(14), dpPx(12), dpPx(14), dpPx(12))
                background = roundedBg(Color.WHITE, if (isGeneric) 0xFF14161B.toInt() else 0xFFD5DCE6.toInt(), rDp = 15)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dpPx(8)
                }
                setOnClickListener { openSchoolAdapters(sc) }
            }
            val badge = TextView(this).apply {
                text = if (isGeneric) "通" else sc.initial.take(1).uppercase()
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(if (isGeneric) Color.WHITE else 0xFF14161B.toInt())
                background = roundedBg(
                    fill = if (isGeneric) 0xFF14161B.toInt() else 0xFFF0F2F5.toInt(),
                    stroke = if (isGeneric) 0xFF14161B.toInt() else 0xFFD5DCE6.toInt(),
                    rDp = 10
                )
                layoutParams = LinearLayout.LayoutParams(dpPx(32), dpPx(32)).apply { marginEnd = dpPx(10) }
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                text = sc.name
                textSize = 14.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(0xFF14161B.toInt())
            })
            infoCol.addView(TextView(this).apply {
                val hint = when {
                    sc.id == "GLOBAL_TOOLS" -> "含 WakeUp 口令 / 星链分享码等免登录导入工具"
                    sc.id.endsWith("_jiaowu") -> "通用教务适配 · 适用于同系统高校"
                    sc.preloadedAdapters.isNotEmpty() -> "${sc.id} · ${sc.preloadedAdapters.size} 个可用适配器"
                    else -> "${sc.id} · 点击查看教务适配脚本"
                }
                text = hint
                textSize = 11.2f
                setTextColor(0xFF758093.toInt())
                setPadding(0, dpPx(2), 0, 0)
            })
            card.addView(badge)
            card.addView(infoCol)
            card.addView(TextView(this).apply {
                text = "›"
                textSize = 18f
                setTextColor(0xFF8A94A6.toInt())
            })
            schoolListContainer.addView(card)
        }
    }

    private fun openSchoolAdapters(school: SchoolEntry) {
        if (school.preloadedAdapters.isNotEmpty()) {
            promptOrLaunchAdapters(school.name, school.preloadedAdapters)
            return
        }
        Toast.makeText(this, "正在获取「${school.name}」适配器列表…", Toast.LENGTH_SHORT).show()
        Thread({
            val bases = listOf(activeBaseUrl) + candidateBasesForCurrentMode().filter { it != activeBaseUrl }
            var adapters: List<AdapterEntry>? = null
            var lastErr = ""
            for (b in bases) {
                try {
                    val yaml = httpGetText("${b.trimEnd('/')}/resources/${school.resourceFolder}/adapters.yaml")
                    val parsed = parseShiGuangAdaptersYaml(school, yaml)
                    if (parsed.isNotEmpty()) {
                        adapters = parsed
                        activeBaseUrl = b.trimEnd('/')
                        break
                    }
                } catch (t: Throwable) {
                    lastErr = t.message ?: "读取失败"
                }
            }
            mainHandler.post {
                val res = adapters
                if (res != null && res.isNotEmpty()) {
                    promptOrLaunchAdapters(school.name, res)
                } else {
                    Toast.makeText(this, "未找到「${school.name}」的适配脚本：$lastErr", Toast.LENGTH_LONG).show()
                }
            }
        }, "dx-edu-adapters").start()
    }

    private fun promptOrLaunchAdapters(schoolName: String, adapters: List<AdapterEntry>) {
        val usable = adapters.filter { it.adapterId != "GENERAL_TOOL_01" && it.adapterId != "GENERAL_TOOL_02" }
            .ifEmpty { adapters }
        if (usable.size == 1) {
            openAdapterWebView(usable.first())
            return
        }
        val labels = usable.map { ad ->
            val catTag = when (ad.category) {
                "BACHELOR_AND_ASSOCIATE" -> "[本专科] "
                "POSTGRADUATE" -> "[研究生] "
                "GENERAL_TOOL" -> "[工具] "
                else -> ""
            }
            val descPart = if (ad.description.isNotBlank()) "\n${ad.description.take(48)}" else ""
            "$catTag${ad.adapterName}$descPart"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("$schoolName · 选择适配器")
            .setItems(labels) { _, which ->
                openAdapterWebView(usable[which])
            }
            .setNegativeButton("取消", null)
            .show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openAdapterWebView(adapter: AdapterEntry) {
        activeAdapter = adapter
        pendingConfigJson = null
        pendingTimeSlotsJson = null
        rootBox.removeAllViews()

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(8))
        }
        val backBtn = TextView(this).apply {
            text = "‹"
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(0xFF14161B.toInt())
            background = roundedBg(Color.WHITE, rDp = 16)
            layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(34)).apply { marginEnd = dpPx(8) }
            setOnClickListener {
                webView?.destroy()
                webView = null
                buildSchoolBrowserUi()
                renderSchoolList("")
            }
        }
        webTitleTv = TextView(this).apply {
            text = adapter.adapterName
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xFF14161B.toInt())
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val runBtn = TextView(this).apply {
            text = "执行导入"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(dpPx(13), dpPx(8), dpPx(13), dpPx(8))
            background = roundedBg(0xFF14161B.toInt(), 0xFF14161B.toInt(), rDp = 12)
            setOnClickListener { runAdapterScript(adapter) }
        }
        topBar.addView(backBtn)
        topBar.addView(webTitleTv)
        topBar.addView(runBtn)
        rootBox.addView(topBar)

        val tipText = if (adapter.description.isNotBlank()) {
            "${adapter.description} · 准备好后点击右上角「执行导入」。"
        } else {
            "登录教务系统并进入课表页后，点击右上角「执行导入」即可自动同步至微信个人页。"
        }
        rootBox.addView(TextView(this).apply {
            text = tipText
            textSize = 11.2f
            setTextColor(0xFF666E7C.toInt())
            setPadding(dpPx(2), 0, dpPx(2), dpPx(6))
        })

        val urlBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dpPx(6))
        }
        val urlEt = EditText(this).apply {
            setText(adapter.importUrl.trim())
            hint = "输入教务或校园 WebVPN 网址（https://...）"
            textSize = 11.8f
            setTextColor(0xFF14161B.toInt())
            setHintTextColor(0xFF8A94A6.toInt())
            setSingleLine(true)
            setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
            background = roundedBg(Color.WHITE, 0xFFD5DCE6.toInt(), rDp = 10)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(6)
            }
        }
        val goBtn = TextView(this).apply {
            text = "前往"
            textSize = 11.8f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xFF14161B.toInt())
            setPadding(dpPx(10), dpPx(7), dpPx(10), dpPx(7))
            background = roundedBg(Color.WHITE, 0xFF14161B.toInt(), rDp = 10)
        }
        urlBar.addView(urlEt)
        urlBar.addView(goBtn)
        rootBox.addView(urlBar)

        val errBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
            background = roundedBg(0xFFFFF7ED.toInt(), 0xFFF59E0B.toInt(), rDp = 12)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dpPx(6)
            }
        }
        val errMsgTv = TextView(this).apply {
            textSize = 11.5f
            setTextColor(0xFF92400E.toInt())
        }
        val errBtns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dpPx(7), 0, 0)
        }
        val retryBtn = TextView(this).apply {
            text = "重试加载"
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            setPadding(dpPx(10), dpPx(5), dpPx(10), dpPx(5))
            background = roundedBg(0xFF14161B.toInt(), 0xFF14161B.toInt(), rDp = 8)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dpPx(8)
            }
        }
        val useToolBtn = TextView(this).apply {
            text = "改用 WakeUp / 星链免校园网导入"
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(0xFF14161B.toInt())
            setPadding(dpPx(10), dpPx(5), dpPx(10), dpPx(5))
            background = roundedBg(Color.WHITE, 0xFFD5DCE6.toInt(), rDp = 8)
        }
        errBtns.addView(retryBtn)
        errBtns.addView(useToolBtn)
        errBanner.addView(errMsgTv)
        errBanner.addView(errBtns)
        rootBox.addView(errBanner)

        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(ShiguangJsBridge(), "__dxShiguangBridge")
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (!url.isNullOrBlank() && !url.startsWith("data:") && !url.startsWith("about:")) {
                        urlEt.setText(url)
                    }
                    injectShiguangBridgeShim(view)
                }

                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {

                    AlertDialog.Builder(this@DxEduImportActivity)
                        .setTitle("校园网 SSL 证书提示")
                        .setMessage("该教务网站使用了自签或未受系统信任的 SSL 证书，是否继续访问？")
                        .setPositiveButton("继续访问") { _, _ -> handler?.proceed() }
                        .setNegativeButton("取消") { _, _ -> handler?.cancel() }
                        .setOnCancelListener { handler?.cancel() }
                        .show()
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString().orEmpty()
                        errMsgTv.text = "网页无法访问（$desc）：多数高校教务系统仅限校园网或学校 WebVPN 访问。可在上方地址栏输入 WebVPN 入口地址，或改用免校园网口令导入。"
                        errBanner.visibility = View.VISIBLE
                    }
                }
            }
        }
        webView = wv
        rootBox.addView(wv)

        fun navigateToInputUrl() {
            val raw = urlEt.text?.toString()?.trim().orEmpty()
            if (raw.isEmpty()) return
            val target = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
            errBanner.visibility = View.GONE
            wv.loadUrl(target)
        }
        goBtn.setOnClickListener { navigateToInputUrl() }
        retryBtn.setOnClickListener { navigateToInputUrl() }
        useToolBtn.setOnClickListener {
            val globalTools = allSchools.firstOrNull { it.id == "GLOBAL_TOOLS" }
            webView?.destroy()
            webView = null
            buildSchoolBrowserUi()
            renderSchoolList("")
            if (globalTools != null) openSchoolAdapters(globalTools)
        }

        val url = adapter.importUrl.trim()
        if (url.startsWith("http://") || url.startsWith("https://")) {
            wv.loadUrl(url)
        } else {
            wv.loadDataWithBaseURL(
                "https://localhost/",
                "<html><body style='font-family:sans-serif;padding:24px;color:#333;background:#f7f8fa'><h3>${adapter.adapterName}</h3><p>点击右上角「执行导入」开始按提示导入课表。</p></body></html>",
                "text/html",
                "UTF-8",
                null
            )
        }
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

    private fun resolveJsPromise(id: Int, ok: Boolean, jsonValue: String) {
        mainHandler.post {
            webView?.evaluateJavascript(
                "window.__dxResolvePromise && window.__dxResolvePromise($id, $ok, ${JSONObject.quote(jsonValue)});",
                null
            )
        }
    }

    private fun runAdapterScript(adapter: AdapterEntry) {
        Toast.makeText(this, "正在拉取并执行适配脚本…", Toast.LENGTH_SHORT).show()
        Thread({
            val relPath = if (adapter.isShiGuangLayout) {
                val p = adapter.assetJsPath.trimStart('/')
                if (p.startsWith("resources/")) p else "resources/${adapter.resourceFolder}/$p"
            } else {
                adapter.assetJsPath.trimStart('/')
            }
            val bases = listOf(activeBaseUrl) + candidateBasesForCurrentMode().filter { it != activeBaseUrl }
            var script: String? = null
            var lastErr = ""
            for (b in bases) {
                try {
                    script = httpGetText("${b.trimEnd('/')}/$relPath")
                    if (!script.isNullOrBlank()) break
                } catch (t: Throwable) {
                    lastErr = t.message ?: "网络异常"
                }
            }
            mainHandler.post {
                val s = script
                if (s.isNullOrBlank()) {
                    Toast.makeText(this, "下载适配脚本失败：$lastErr", Toast.LENGTH_LONG).show()
                    return@post
                }
                val wv = webView ?: return@post
                injectShiguangBridgeShim(wv)
                wv.evaluateJavascript(s, null)
            }
        }, "dx-edu-script").start()
    }

    private inner class ShiguangJsBridge {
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
            val (ok, msg) = DxHubBridgeStorage.saveEduImportedSchedule(
                applicationContext,
                coursesJson = coursesJson,
                configJson = pendingConfigJson,
                schoolLabel = label,
                presetTimeSlotsJson = pendingTimeSlotsJson
            )
            mainHandler.post {
                Toast.makeText(this@DxEduImportActivity, msg, Toast.LENGTH_LONG).show()
            }
            return ok
        }

        @JavascriptInterface
        fun notifyTaskCompletion() {
            mainHandler.post {
                Toast.makeText(this@DxEduImportActivity, "课表导入任务已完成，可返回微信查看", Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun toast(msg: String?) {
            if (msg.isNullOrBlank()) return
            mainHandler.post {
                Toast.makeText(this@DxEduImportActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }

        @JavascriptInterface
        fun showAlert(cbId: Int, title: String, content: String, confirmText: String) {
            mainHandler.post {
                if (isFinishing || isDestroyed) {
                    resolveJsPromise(cbId, true, "false")
                    return@post
                }
                AlertDialog.Builder(this@DxEduImportActivity)
                    .setTitle(title.ifBlank { "提示" })
                    .setMessage(content)
                    .setPositiveButton(confirmText.ifBlank { "确定" }) { _, _ ->
                        resolveJsPromise(cbId, true, "true")
                    }
                    .setNegativeButton("取消") { _, _ ->
                        resolveJsPromise(cbId, true, "false")
                    }
                    .setOnCancelListener {
                        resolveJsPromise(cbId, true, "false")
                    }
                    .show()
            }
        }

        @JavascriptInterface
        fun showPrompt(cbId: Int, title: String, tip: String, defaultText: String, validatorFn: String) {
            mainHandler.post {
                if (isFinishing || isDestroyed) {
                    resolveJsPromise(cbId, true, "null")
                    return@post
                }
                val et = EditText(this@DxEduImportActivity).apply {
                    setText(defaultText)
                    hint = tip.ifBlank { "请输入内容" }
                    setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
                }
                AlertDialog.Builder(this@DxEduImportActivity)
                    .setTitle(title.ifBlank { "请输入" })
                    .setMessage(tip)
                    .setView(et)
                    .setPositiveButton("确定") { _, _ ->
                        val text = et.text?.toString().orEmpty()
                        resolveJsPromise(cbId, true, JSONObject.quote(text))
                    }
                    .setNegativeButton("取消") { _, _ ->
                        resolveJsPromise(cbId, true, "null")
                    }
                    .setOnCancelListener {
                        resolveJsPromise(cbId, true, "null")
                    }
                    .show()
            }
        }

        @JavascriptInterface
        fun showSingleSelection(cbId: Int, title: String, itemsJson: String, defaultIdx: Int) {
            mainHandler.post {
                if (isFinishing || isDestroyed) {
                    resolveJsPromise(cbId, true, "null")
                    return@post
                }
                val items = try {
                    val arr = JSONArray(itemsJson)
                    Array(arr.length()) { i -> arr.optString(i, "") }
                } catch (_: Throwable) {
                    emptyArray()
                }
                if (items.isEmpty()) {
                    resolveJsPromise(cbId, true, "null")
                    return@post
                }
                var chosen = defaultIdx.coerceIn(0, items.lastIndex)
                AlertDialog.Builder(this@DxEduImportActivity)
                    .setTitle(title.ifBlank { "请选择" })
                    .setSingleChoiceItems(items, chosen) { _, which -> chosen = which }
                    .setPositiveButton("确定") { _, _ ->
                        resolveJsPromise(cbId, true, chosen.toString())
                    }
                    .setNegativeButton("取消") { _, _ ->
                        resolveJsPromise(cbId, true, "null")
                    }
                    .setOnCancelListener {
                        resolveJsPromise(cbId, true, "null")
                    }
                    .show()
            }
        }
    }

    private fun showRepoConfigDialog() {
        val et = EditText(this).apply {
            setText(customBaseUrl)
            hint = "自定义 shiguang_warehouse 或 edu-ai-dock Raw 根地址"
        }
        AlertDialog.Builder(this)
            .setTitle("自定义脚本仓库源")
            .setMessage("默认使用拾光官方仓库 (ShiGuangSchedule/shiguang_warehouse，自动多镜像容灾)，也可配置自定义仓库根地址。")
            .setView(et)
            .setPositiveButton("使用自定义源") { _, _ ->
                val v = et.text?.toString()?.trim().orEmpty().ifBlank { SHIGUANG_JSDELIVR }
                customBaseUrl = v
                repoMode = MODE_CUSTOM
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(KEY_REPO_MODE, MODE_CUSTOM)
                    .putString(KEY_CUSTOM_BASE, v)
                    .apply()
                buildSchoolBrowserUi()
                loadSchoolIndexAsync()
            }
            .setNeutralButton("恢复拾光官方源") { _, _ ->
                repoMode = MODE_SHIGUANG
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(KEY_REPO_MODE, MODE_SHIGUANG)
                    .apply()
                buildSchoolBrowserUi()
                loadSchoolIndexAsync()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun httpGetText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 9000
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

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        super.onDestroy()
    }
}
