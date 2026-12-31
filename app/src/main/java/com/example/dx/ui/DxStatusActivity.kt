package com.example.dx.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.infra.DxConstants
import com.example.dx.service.DxHubBridgeStorage
import com.example.dx.service.DxPickupNotificationService
import com.example.dx.service.DxPickupSmsHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DxStatusActivity : Activity() {

    private data class DuoColors(
        val isDark: Boolean,
        val bgCanvas: Int,
        val bgRail: Int,
        val bgCard: Int,
        val bgSurface: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val textTertiary: Int,
        val border: Int,
        val accent: Int,
        val onAccent: Int,
        val accentSoft: Int,
        val ok: Int,
        val okSoft: Int,
        val warn: Int,
        val warnSoft: Int,
        val danger: Int,
        val dangerSoft: Int,
        val consoleBg: Int,
        val consoleFg: Int
    )

    private data class HostInfo(
        val installed: Boolean,
        val pkgName: String?,
        val versionName: String,
        val versionCode: Long
    )

    private data class MountSnapshot(
        val mounted: Boolean,
        val framework: String,
        val moduleVersion: String,
        val hostVersionName: String,
        val hostVersionCode: Long,
        val featuresReady: Int,
        val featuresTotal: Int,
        val resolved: Int,
        val degraded: Int,
        val missing: Int,
        val anchorsTotal: Int,
        val dexProfile: String,
        val generatedAtMs: Long,
        val features: List<FeatureItem>,
        val recentLogs: String
    )

    private data class FeatureItem(
        val name: String,
        val enabled: Boolean,
        val applied: Boolean,
        val status: String
    )

    private enum class Tab(val label: String) {
        OVERVIEW("概览"),
        FEATURES("功能"),
        LOGS("日志"),
        ABOUT("关于")
    }

    private val prefsName = "dx_ui_prefs"
    private val appOnboardingVersion = 1
    private val reqSmsPerms = 0x4401
    private val reqPickV2Pack = 0x4402
    private var darkMode: Boolean = false
    private var railRight: Boolean = false
    private var railCollapsed: Boolean = false
    private var onboardingDismissedVer: Int = 0
    private var activeTab: Tab = Tab.OVERVIEW
    private var logOnlyWarnErr: Boolean = false
    private var verTapCount: Int = 0
    private var verLastTapMs: Long = 0L

    private lateinit var colors: DuoColors
    private var cachedHost: HostInfo = HostInfo(false, null, "未安装", 0L)
    private var cachedSnap: MountSnapshot? = null
    private var v2ScanPerformed: Boolean = false
    private var scannedV2Files: List<DxHubBridgeStorage.ScannedV2Candidate> = emptyList()
    private var liveReceiverRegistered: Boolean = false
    private var stageScrollView: ScrollView? = null
    private var renderedTab: Tab? = null
    private val tabScrollPositions = mutableMapOf<Tab, Int>()
    private var scrollRestorePending = false
    private var renderGeneration = 0L

    private val liveStatusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DxConstants.ACTION_MOUNT_STATUS) return
            val raw = intent.getStringExtra(DxConstants.EXTRA_PAYLOAD_JSON) ?: return
            try {
                val obj = JSONObject(raw)
                if (!DxConstants.isHostPackage(obj.optString("pkg"))) return
                DxMountStatusReceiver.statusFile(this@DxStatusActivity).writeText(obj.toString(), Charsets.UTF_8)
                refreshData()
                renderUi()
            } catch (_: Throwable) {
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val sysDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        darkMode = prefs.getBoolean("dark_mode", sysDark)
        railRight = prefs.getBoolean("rail_right", false)
        railCollapsed = prefs.getBoolean("rail_collapsed", false)
        onboardingDismissedVer = prefs.getInt("onboarding_dismissed_ver", 0)

        initNativeIfAvailable()
        refreshData()
        renderUi()
    }

    override fun onResume() {
        super.onResume()
        registerLiveStatusReceiver()
        DxPickupNotificationService.setConnectionStateListener {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) renderUi()
            }
        }
        val needRebind = DxPickupNotificationService.isPermissionGranted(this) &&
            !DxPickupNotificationService.isEffectivelyConnected()
        if (needRebind) {
            DxPickupNotificationService.forceRebindIfGranted(this, force = false)
            window?.decorView?.postDelayed({
                if (!isFinishing && !isDestroyed) renderUi()
            }, 900L)
        }
        refreshData()
        renderUi()
        requestLiveStatusFromHost()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqPickV2Pack && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Toast.makeText(this, "正在静态预检并导入 V2 主题包…", Toast.LENGTH_SHORT).show()
            Thread({
                val res = DxHubBridgeStorage.importV2PackFromUri(this, uri)
                runOnUiThread {
                    handleV2ImportResult(res)
                }
            }, "dx-v2-pack-import").start()
        }
    }

    private fun handleV2ImportResult(res: DxHubBridgeStorage.V2PackValidationResult) {
        if (isFinishing || isDestroyed) return
        renderUi()
        if (res.valid) {
            AlertDialog.Builder(this)
                .setTitle("V2 主题包导入成功")
                .setMessage(
                    "${res.summary}\n\n" +
                        "SHA-256：${res.sha256.take(16)}…\n" +
                        "请彻底关闭并重启微信，冷启动后即自动接管渲染（若连续两次异常闪退会自动熔断回退默认 DL-UI）。"
                )
                .setPositiveButton("打开微信") { _, _ -> openWeChat() }
                .setNegativeButton("稍后", null)
                .show()
        } else {
            AlertDialog.Builder(this)
                .setTitle("V2 压缩包静态预检未通过")
                .setMessage(res.error ?: "未知格式错误")
                .setPositiveButton("确定", null)
                .show()
        }
    }

    private fun triggerScanV2Directory() {
        Toast.makeText(this, "正在扫描 ${DxHubBridgeStorage.V2_SCAN_DIR_DISPLAY}/ …", Toast.LENGTH_SHORT).show()
        Thread({
            val found = DxHubBridgeStorage.scanV2DirectoryOnly(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                v2ScanPerformed = true
                scannedV2Files = found
                renderUi()
                Toast.makeText(
                    this,
                    if (found.isNotEmpty()) {
                        "在 DX_2 目录扫描到 ${found.size} 个候选包"
                    } else {
                        "未在 DX_2 目录扫描到可见压缩包，可使用左侧「选择文件导入」"
                    },
                    Toast.LENGTH_SHORT
                ).show()
            }
        }, "dx-v2-dir-scan").start()
    }

    private fun importScannedV2Candidate(item: DxHubBridgeStorage.ScannedV2Candidate) {
        Toast.makeText(this, "正在静态预检并导入「${item.displayName}」…", Toast.LENGTH_SHORT).show()
        Thread({
            val res = when {
                item.filePath != null && File(item.filePath).let { it.isFile && it.canRead() } ->
                    DxHubBridgeStorage.importV2PackFromFile(this, File(item.filePath))
                item.contentUri != null ->
                    DxHubBridgeStorage.importV2PackFromUri(this, item.contentUri)
                item.filePath != null ->
                    DxHubBridgeStorage.importV2PackFromFile(this, File(item.filePath))
                else ->
                    DxHubBridgeStorage.V2PackValidationResult(false, "无法访问该候选文件，请使用「选择文件导入」")
            }
            runOnUiThread {
                handleV2ImportResult(res)
            }
        }, "dx-v2-scan-import").start()
    }

    private fun launchV2PackPicker() {
        runCatching {
            val scanDir = File(DxHubBridgeStorage.V2_SCAN_DIR_PATH)
            if (!scanDir.exists()) scanDir.mkdirs()
        }
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching {
                        putExtra(
                            DocumentsContract.EXTRA_INITIAL_URI,
                            Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2FDX_2")
                        )
                    }
                }
            }
            @Suppress("DEPRECATION")
            startActivityForResult(intent, reqPickV2Pack)
        } catch (t: Throwable) {
            Toast.makeText(this, "无法拉起系统文件选择器：${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun formatSizeHuman(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.ROOT, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "${(bytes / 1024L).coerceAtLeast(1L)} KB"
        else -> "$bytes B"
    }

    private fun buildV2PackManagerCard(): LinearLayout {
        val st = DxHubBridgeStorage.readV2PackState(this)
        val card = makeCard().apply {
            background = roundedBg(
                colors.bgCard,
                14,
                if (st.isTripped) colors.danger else colors.border,
                if (st.isTripped) 2 else 1
            )
        }

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        headRow.addView(TextView(this).apply {
            text = "V2 主题 / 框架包管理"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val (pillLabel, pillBg, pillFg) = when {
            !st.installed -> Triple("未导入", colors.bgSurface, colors.textSecondary)
            st.isTripped -> Triple("● 已触发熔断", colors.dangerSoft, colors.danger)
            st.enabled -> Triple("● 已启用 (${st.takeoverMode})", colors.okSoft, colors.ok)
            else -> Triple("● 已停用", colors.warnSoft, colors.warn)
        }
        headRow.addView(TextView(this).apply {
            text = pillLabel
            textSize = 10.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(pillFg)
            background = roundedBg(pillBg, 99)
            setPadding(dp(8), dp(2), dp(8), dp(2))
        })
        card.addView(headRow)

        val pathBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(colors.bgSurface, 10, colors.border, 1)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        pathBox.addView(TextView(this).apply {
            text = "V2 主题 / 框架包存放目录：${DxHubBridgeStorage.V2_SCAN_DIR_DISPLAY}/"
            textSize = 11.2f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
        })
        pathBox.addView(TextView(this).apply {
            text = "V1 轻量主题请放 /sdcard/Download/DX_1/ 并在微信内「DX 设置 → 主题类」导入"
            textSize = 10.3f
            setTextColor(colors.textSecondary)
            setPadding(0, dp(2), 0, 0)
        })
        card.addView(pathBox)

        if (st.installed && st.isTripped) {
            val tripBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(colors.dangerSoft, 10, colors.danger, 1)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            tripBox.addView(TextView(this).apply {
                text = "⚠ 崩溃保护已自动熔断并回退默认 DL-UI"
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(colors.danger)
            })
            tripBox.addView(TextView(this).apply {
                text = st.trippedReason
                textSize = 11f
                setTextColor(colors.textPrimary)
                setPadding(0, dp(3), 0, 0)
            })
            card.addView(tripBox)
        }

        if (st.installed) {
            val infoBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(colors.bgSurface, 10, colors.border, 1)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9) }
            }
            infoBox.addView(TextView(this).apply {
                text = "${st.packName}  v${st.packVersion}"
                textSize = 13f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(colors.textPrimary)
            })
            val modeDesc = when (st.takeoverMode) {
                "headless" -> "headless (全无头深度接管)"
                "slot" -> "slot (槽位接管)"
                else -> "skin (皮肤视觉接管)"
            }
            infoBox.addView(TextView(this).apply {
                text = "模式：$modeDesc · SHA-256：${st.shortSha} · ${formatSizeHuman(st.sizeBytes)}"
                textSize = 10.8f
                setTextColor(colors.textSecondary)
                setPadding(0, dp(3), 0, 0)
            })
            infoBox.addView(TextView(this).apply {
                text = "静态资产：图标 ${st.iconCount} · 气泡 ${st.bubbleCount} · 字体 ${st.fontCount} · 壁纸 ${if (st.hasWallpaper) "含" else "无"}"
                textSize = 10.5f
                setTextColor(colors.textTertiary)
                setPadding(0, dp(2), 0, 0)
            })
            if (st.runtimeDiagSummary.isNotBlank()) {
                infoBox.addView(TextView(this).apply {
                    text = "微信实况：${st.runtimeDiagSummary}"
                    textSize = 10.5f
                    setTextColor(colors.ok)
                    setPadding(0, dp(3), 0, 0)
                })
            }
            card.addView(infoBox)
        } else {
            card.addView(TextView(this).apply {
                text = "当前未导入模块级 V2 主题/框架包（默认使用微信内 DL-UI 4.0 与 V1 轻量主题）。"
                textSize = 11.5f
                setTextColor(colors.textSecondary)
                setPadding(0, 0, 0, dp(8))
            })
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        row1.addView(makeActionBtn("选择文件导入 (SAF)", colors.accent, colors.onAccent, weight = 1.08f) {
            launchV2PackPicker()
        })
        row1.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        row1.addView(makeActionBtn("扫描 DX_2 目录", colors.accentSoft, colors.accent, weight = 0.92f) {
            triggerScanV2Directory()
        })
        card.addView(row1)

        if (v2ScanPerformed) {
            val scanBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(colors.bgSurface, 10, colors.border, 1)
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            if (scannedV2Files.isEmpty()) {
                scanBox.addView(TextView(this).apply {
                    text = "未在 /sdcard/Download/DX_2/ 扫描到 .zip / .dxtheme（若已放入但受 Android 沙箱限制不可见，请点左侧「选择文件导入」直接定位到 Download/DX_2）"
                    textSize = 10.6f
                    setTextColor(colors.textSecondary)
                    setLineSpacing(dp(2).toFloat(), 1f)
                })
            } else {
                scanBox.addView(TextView(this).apply {
                    text = "DX_2 目录扫描结果（仅扫描该目录 · ${scannedV2Files.size} 项）"
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(colors.textSecondary)
                    setPadding(0, 0, 0, dp(5))
                })
                scannedV2Files.forEachIndexed { idx, candidate ->
                    if (idx > 0) {
                        scanBox.addView(View(this).apply {
                            setBackgroundColor(colors.border)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                dp(1)
                            ).apply {
                                topMargin = dp(6)
                                bottomMargin = dp(6)
                            }
                        })
                    }
                    val itemRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val metaCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(8)
                        }
                    }
                    metaCol.addView(TextView(this).apply {
                        text = candidate.displayName
                        textSize = 11.8f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(colors.textPrimary)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.MIDDLE
                    })
                    metaCol.addView(TextView(this).apply {
                        text = "${formatSizeHuman(candidate.sizeBytes)} · ${DxHubBridgeStorage.V2_SCAN_DIR_DISPLAY}/"
                        textSize = 10f
                        setTextColor(colors.textTertiary)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(2), 0, 0)
                    })
                    itemRow.addView(metaCol)
                    itemRow.addView(TextView(this).apply {
                        text = "验证并导入"
                        textSize = 11f
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextColor(colors.onAccent)
                        gravity = Gravity.CENTER
                        background = roundedBg(colors.accent, 8)
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        maxLines = 1
                        setOnClickListener { importScannedV2Candidate(candidate) }
                    }.also { attachBtnPressFeedback(it) })
                    scanBox.addView(itemRow)
                }
            }
            card.addView(scanBox)
        }

        if (st.installed) {
            val row2 = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(7), 0, 0)
            }
            row2.addView(
                makeActionBtn(
                    if (st.enabled) "停用 V2" else "启用 V2",
                    if (st.enabled) colors.warnSoft else colors.okSoft,
                    if (st.enabled) colors.warn else colors.ok,
                    weight = 0.85f
                ) {
                    val next = !st.enabled
                    DxHubBridgeStorage.setV2PackEnabled(this, next)
                    Toast.makeText(
                        this,
                        if (next) "已启用 V2 主题包，重启微信后冷启动生效" else "已停用 V2 主题包，重启微信后恢复默认 DL-UI",
                        Toast.LENGTH_LONG
                    ).show()
                    renderUi()
                }
            )
            row2.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
            row2.addView(makeActionBtn("一键回滚默认 DL-UI", colors.dangerSoft, colors.danger, weight = 1.15f) {
                AlertDialog.Builder(this)
                    .setTitle("确认回滚至默认 DL-UI？")
                    .setMessage("将卸载当前模块级 V2 主题包「${st.packName}」并清理熔断记录，重启微信后即可恢复默认点线 UI。")
                    .setPositiveButton("立即回滚") { _, _ ->
                        DxHubBridgeStorage.removeV2Pack(this)
                        Toast.makeText(this, "已卸载 V2 主题包并回滚默认 DL-UI，请重启微信", Toast.LENGTH_LONG).show()
                        renderUi()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            })
            card.addView(row2)

            if (st.isTripped) {
                val row3 = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(7), 0, 0)
                }
                row3.addView(makeActionBtn("清除熔断标记", colors.accentSoft, colors.accent, weight = 1f) {
                    DxHubBridgeStorage.clearV2Trip(this)
                    Toast.makeText(this, "已清除 V2 崩溃熔断标记，重启微信将重新尝试挂载", Toast.LENGTH_LONG).show()
                    renderUi()
                })
                card.addView(row3)
            }
        }

        card.addView(TextView(this).apply {
            text = "说明：V1 轻量主题放 /sdcard/Download/DX_1/ 并在微信内「DX 设置 → 主题类」热导入；V2 深度包放 /sdcard/Download/DX_2/ 在此导入并于重启微信后冷启动接管（优先级 V2 > V1），崩溃可在此一键急救恢复！"
            textSize = 10.6f
            setTextColor(colors.textTertiary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, dp(8), 0, 0)
        })

        return card
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == reqSmsPerms) {
            val granted = DxPickupSmsHelper.hasReadSmsPermission(this)
            if (granted) {
                Toast.makeText(this, "短信读取权限已授予，正在扫描近 7 天取件短信…", Toast.LENGTH_SHORT).show()
                Thread({
                    val added = DxPickupSmsHelper.scanRecentSmsInbox(this, lookbackDays = 7, force = true)
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (added > 0) "已从短信箱自动识别 $added 条取件码并同步至微信" else "短信箱扫描完成，近 7 天暂无新取件码",
                            Toast.LENGTH_LONG
                        ).show()
                        renderUi()
                    }
                }, "dx-sms-perm-scan").start()
            } else {
                Toast.makeText(this, "未授予短信权限（若选项灰显，请点「应用信息」允许受限制设置后再授权）", Toast.LENGTH_LONG).show()
                renderUi()
            }
        }
    }

    private fun openAppDetailsSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                }
            )
        } catch (_: Throwable) {
            Toast.makeText(this, "请前往系统设置 → 应用管理 → DX 放行受限制设置与短信权限", Toast.LENGTH_LONG).show()
        }
    }

    private fun openAutostartOrBatterySettings() {
        val oemTargets = listOf(

            android.content.ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            android.content.ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),

            android.content.ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),

            android.content.ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            android.content.ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerControlActivity"),

            android.content.ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
        )
        for (cn in oemTargets) {
            try {
                val i = Intent().setComponent(cn)
                if (packageManager.resolveActivity(i, 0) != null) {
                    startActivity(i)
                    Toast.makeText(this, "请在列表中为「DX」开启自启动 / 允许后台运行", Toast.LENGTH_LONG).show()
                    return
                }
            } catch (_: Throwable) {
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                Toast.makeText(this, "请将「DX」设为允许后台高耗电 / 不优化电池", Toast.LENGTH_LONG).show()
                return
            }
        } catch (_: Throwable) {
        }
        openAppDetailsSettings()
    }

    override fun onPause() {
        DxPickupNotificationService.setConnectionStateListener(null)
        unregisterLiveStatusReceiver()
        super.onPause()
    }

    private fun registerLiveStatusReceiver() {
        if (liveReceiverRegistered) return
        try {
            val filter = IntentFilter(DxConstants.ACTION_MOUNT_STATUS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(liveStatusReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                registerReceiver(liveStatusReceiver, filter)
            }
            liveReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun unregisterLiveStatusReceiver() {
        if (!liveReceiverRegistered) return
        try {
            unregisterReceiver(liveStatusReceiver)
        } catch (_: Throwable) {
        }
        liveReceiverRegistered = false
    }

    private fun requestLiveStatusFromHost() {
        val pkg = cachedHost.pkgName ?: return
        try {
            val req = Intent(DxConstants.ACTION_REQUEST_MOUNT_STATUS).apply {
                setPackage(pkg)
            }
            sendBroadcast(req)
        } catch (_: Throwable) {
        }
    }

    private fun initNativeIfAvailable() {
        try {
            val apkPath = applicationInfo?.sourceDir
            val libDir = applicationInfo?.nativeLibraryDir
        } catch (_: Throwable) {
        }
    }

    private fun palette(dark: Boolean): DuoColors = if (dark) {
        DuoColors(
            isDark = true,
            bgCanvas = 0xFF0D0F13.toInt(),
            bgRail = 0xFF12151B.toInt(),
            bgCard = 0xFF181B22.toInt(),
            bgSurface = 0xFF222631.toInt(),
            textPrimary = 0xFFF3F5F8.toInt(),
            textSecondary = 0xFF96A0B0.toInt(),
            textTertiary = 0xFF6B7280.toInt(),
            border = 0xFF2E3442.toInt(),
            accent = 0xFFF2F4F8.toInt(),
            onAccent = 0xFF111318.toInt(),
            accentSoft = 0xFF252A34.toInt(),
            ok = 0xFF4ADE80.toInt(),
            okSoft = 0x264ADE80,
            warn = 0xFFFBBF24.toInt(),
            warnSoft = 0x26FBBF24,
            danger = 0xFFFB7185.toInt(),
            dangerSoft = 0x26FB7185,
            consoleBg = 0xFF0A0C10.toInt(),
            consoleFg = 0xFFDCE3EC.toInt()
        )
    } else {
        DuoColors(
            isDark = false,
            bgCanvas = 0xFFF4F5F7.toInt(),
            bgRail = 0xFFECEFF3.toInt(),
            bgCard = 0xFFFFFFFF.toInt(),
            bgSurface = 0xFFEDF0F5.toInt(),
            textPrimary = 0xFF111318.toInt(),
            textSecondary = 0xFF666E7C.toInt(),
            textTertiary = 0xFF949CA8.toInt(),
            border = 0xFFD8DEE7.toInt(),
            accent = 0xFF14161B.toInt(),
            onAccent = Color.WHITE,
            accentSoft = 0xFFECEFF4.toInt(),
            ok = 0xFF16A34A.toInt(),
            okSoft = 0x1F16A34A,
            warn = 0xFFD97706.toInt(),
            warnSoft = 0x24D97706,
            danger = 0xFFE11D48.toInt(),
            dangerSoft = 0x1FE11D48,
            consoleBg = 0xFF111318.toInt(),
            consoleFg = 0xFFE2E8F0.toInt()
        )
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun roundedBg(fill: Int, radiusDp: Int, strokeColor: Int = Color.TRANSPARENT, strokeDp: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (strokeDp > 0 && strokeColor != Color.TRANSPARENT) {
                setStroke(dp(strokeDp), strokeColor)
            }
        }
    }

    private fun detectHostInfo(): HostInfo {
        var pkgName: String? = null
        try {
            val fromNative = DxConstants.hostPackage()
            if (fromNative.isNotBlank()) pkgName = fromNative
        } catch (_: Throwable) {
        }
        var pi: PackageInfo? = null
        if (!pkgName.isNullOrBlank()) {
            pi = try {
                packageManager.getPackageInfo(pkgName, 0)
            } catch (_: Throwable) {
                null
            }
        }
        if (pi == null) {
            try {
                val pkgs = packageManager.getInstalledPackages(0)
                pi = pkgs.firstOrNull { DxConstants.isHostPackage(it.packageName) }
                if (pi != null) pkgName = pi.packageName
            } catch (_: Throwable) {
            }
        }
        if (pi == null) {
            return HostInfo(false, pkgName, "未检测到", 0L)
        }
        val vc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else {
            @Suppress("DEPRECATION")
            pi.versionCode.toLong()
        }
        return HostInfo(
            installed = true,
            pkgName = pi.packageName,
            versionName = pi.versionName ?: "未知",
            versionCode = vc
        )
    }

    private fun readMountSnapshot(): MountSnapshot? {
        val f = DxMountStatusReceiver.statusFile(this)
        if (!f.isFile) return null
        return try {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            val featArr = obj.optJSONArray("features") ?: JSONArray()
            val feats = ArrayList<FeatureItem>(featArr.length())
            for (i in 0 until featArr.length()) {
                val fo = featArr.optJSONObject(i) ?: continue
                feats.add(
                    FeatureItem(
                        name = fo.optString("name", fo.optString("key", "未知功能")),
                        enabled = fo.optBoolean("enabled", false),
                        applied = fo.optBoolean("applied", false),
                        status = fo.optString("status", "未知")
                    )
                )
            }
            MountSnapshot(
                mounted = true,
                framework = obj.optString("framework", "LSPosed"),
                moduleVersion = obj.optString("moduleVersion", DxConstants.MODULE_VERSION),
                hostVersionName = obj.optString("hostVersionName", ""),
                hostVersionCode = obj.optLong("hostVersionCode", 0L),
                featuresReady = obj.optInt("featuresReady", 0),
                featuresTotal = obj.optInt("featuresTotal", 0),
                resolved = obj.optInt("resolved", 0),
                degraded = obj.optInt("degraded", 0),
                missing = obj.optInt("missing", 0),
                anchorsTotal = obj.optInt("anchorsTotal", 0),
                dexProfile = obj.optString("dexProfile", "内置跨版本预置库"),
                generatedAtMs = obj.optLong("generatedAtMs", 0L),
                features = feats,
                recentLogs = obj.optString("recentLogs", "")
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun refreshData() {
        cachedHost = detectHostInfo()
        cachedSnap = readMountSnapshot()
    }

    private fun renderUi() {
        if (!scrollRestorePending) {
            renderedTab?.let { tab ->
                stageScrollView?.let { tabScrollPositions[tab] = it.scrollY }
            }
        }
        val generation = ++renderGeneration
        colors = palette(darkMode)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bgCanvas)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(colors.bgCanvas)
            setPadding(dp(10), dp(6), dp(10), dp(7))
        }

        topBar.addView(makeHamburgerButton {
            railCollapsed = !railCollapsed
            saveUiPrefs()
            renderUi()
        })

        topBar.addView(TextView(this).apply {
            text = "DX"
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
            setPadding(dp(8), 0, dp(6), 0)
        })

        topBar.addView(TextView(this).apply {
            text = "v${DxConstants.MODULE_VERSION}"
            textSize = 10f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.accent)
            background = roundedBg(colors.accentSoft, 99)
            setPadding(dp(7), dp(2), dp(7), dp(2))
            setOnClickListener {
                val now = System.currentTimeMillis()
                if (now - verLastTapMs > 1500L) verTapCount = 0
                verLastTapMs = now
                verTapCount++
                if (verTapCount >= 7) {
                    verTapCount = 0
                    showSelfCheckDialog()
                }
            }
        })

        val isMounted = cachedSnap?.mounted == true
        topBar.addView(TextView(this).apply {
            text = if (isMounted) "● 已挂载" else "● 待激活"
            textSize = 10f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(if (isMounted) colors.ok else colors.warn)
            background = roundedBg(if (isMounted) colors.okSoft else colors.warnSoft, 99)
            setPadding(dp(7), dp(2), dp(7), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(6)
            }
        })

        topBar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        topBar.addView(makeVectorTopButton(isSwap = true) {
            railRight = !railRight
            saveUiPrefs()
            renderUi()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
        })

        topBar.addView(makeVectorTopButton(isSwap = false) {
            darkMode = !darkMode
            saveUiPrefs()
            renderUi()
        })

        root.addView(topBar)
        root.addView(View(this).apply {
            setBackgroundColor(colors.border)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        val splitBody = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val rail = buildRail()
        val divider = View(this).apply {
            setBackgroundColor(colors.border)
            layoutParams = LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val stageScroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            setBackgroundColor(colors.bgCanvas)
        }
        val stageContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(24))
        }
        when (activeTab) {
            Tab.OVERVIEW -> renderOverviewTab(stageContent)
            Tab.FEATURES -> renderFeaturesTab(stageContent)
            Tab.LOGS -> renderLogsTab(stageContent)
            Tab.ABOUT -> renderAboutTab(stageContent)
        }
        stageScroll.addView(stageContent)
        val curTabIdx = activeTab.ordinal
        val dirSign = if (curTabIdx >= prevTabIndex) 1 else -1
        prevTabIndex = curTabIdx
        if (renderedTab != activeTab) animateStageContent(stageContent, dirSign)

        if (!railCollapsed) {
            if (railRight) {
                splitBody.addView(stageScroll)
                splitBody.addView(divider)
                splitBody.addView(rail)
            } else {
                splitBody.addView(rail)
                splitBody.addView(divider)
                splitBody.addView(stageScroll)
            }
        } else {
            splitBody.addView(stageScroll)
        }

        root.addView(splitBody)
        setContentView(root)
        DxWindowInsets.apply(this, root, colors.isDark, colors.bgCanvas)
        stageScrollView = stageScroll
        renderedTab = activeTab
        val savedScrollY = tabScrollPositions[activeTab] ?: 0
        scrollRestorePending = true
        stageScroll.post {
            if (generation == renderGeneration && stageScrollView === stageScroll) {
                stageScroll.scrollTo(0, savedScrollY)
                scrollRestorePending = false
            }
        }
    }

    private fun buildRail(): LinearLayout {
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colors.bgRail)
            setPadding(dp(6), dp(8), dp(6), dp(14))
            layoutParams = LinearLayout.LayoutParams(dp(92), ViewGroup.LayoutParams.MATCH_PARENT)
        }

        for (tab in Tab.values()) {
            val active = (tab == activeTab)
            val fg = if (active) colors.onAccent else colors.textSecondary
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (active) roundedBg(colors.accent, 10) else null
                setPadding(dp(9), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(4)
                }
                setOnClickListener {
                    if (activeTab != tab) {
                        activeTab = tab
                        renderUi()
                    }
                }
            }.also { attachBtnPressFeedback(it) }
            val iconView = View(this).apply {
                background = makeRailIconDrawable(tab, fg)
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                    marginEnd = dp(7)
                }
            }
            row.addView(iconView)
            row.addView(TextView(this).apply {
                text = tab.label
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(fg)
            })
            rail.addView(row)
        }

        rail.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        rail.addView(TextView(this).apply {
            text = "DX ${DxConstants.MODULE_VERSION}\n阿詀"
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(colors.textTertiary)
            setLineSpacing(dp(2).toFloat(), 1f)
        })

        return rail
    }

    private data class ExportedLogResult(
        val success: Boolean,
        val detail: String,
        val rawPayload: String,
        val contentUri: Uri? = null,
        val fileName: String = ""
    )

    private var prevTabIndex = 0

    private fun animateStageContent(stageContent: LinearLayout, dirSign: Int) {
        stageContent.animate().cancel()
        val shift = dp(18).toFloat() * (if (dirSign >= 0) 1f else -1f)
        stageContent.alpha = 0f
        stageContent.translationY = shift
        stageContent.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(PathInterpolator(0.20f, 0.92f, 0.25f, 1f))
            .start()
        val count = minOf(stageContent.childCount, 5)
        for (i in 0 until count) {
            val child = stageContent.getChildAt(i) ?: continue
            child.animate().cancel()
            child.translationY = dp(8).toFloat() * (if (dirSign >= 0) 1f else -1f)
            child.animate()
                .translationY(0f)
                .setStartDelay(i * 18L)
                .setDuration(210L)
                .setInterpolator(DecelerateInterpolator(2.0f))
                .start()
        }
    }

    private fun attachBtnPressFeedback(view: View) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(0.95f).scaleY(0.95f)
                        .setDuration(85L)
                        .setInterpolator(DecelerateInterpolator(1.8f))
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(155L)
                        .setInterpolator(PathInterpolator(0.22f, 1.25f, 0.36f, 1f))
                        .start()
                }
            }
            false
        }
    }

    private fun renderOverviewTab(container: LinearLayout) {
        val snap = cachedSnap
        container.addView(makeSectionHead("运行概览", if (snap != null) formatTime(snap.generatedAtMs) else "等待同步"))

        if (onboardingDismissedVer < appOnboardingVersion) {
            container.addView(buildOnboardingChecklistCard(snap))
        }

        val hero = makeCard()
        hero.addView(TextView(this).apply {
            text = if (snap != null) "DX 模块运行中" else "等待微信同步状态"
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(if (snap != null) colors.ok else colors.warn)
        })
        hero.addView(TextView(this).apply {
            text = if (snap != null) {
                "运行环境：${snap.framework} · ${snap.dexProfile}"
            } else {
                "请在框架中勾选微信作用域并重启微信，重启后状态与日志会自动同步至此页面。"
            }
            textSize = 11.5f
            setTextColor(colors.textSecondary)
            setPadding(0, dp(4), 0, dp(10))
        })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btnRow.addView(makeActionBtn("打开微信", colors.accent, colors.onAccent, weight = 1f) {
            openWeChat()
        })
        btnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        btnRow.addView(makeActionBtn("刷新状态", colors.accentSoft, colors.accent, weight = 1f) {
            requestLiveStatusFromHost()
            refreshData()
            renderUi()
            Toast.makeText(this, "状态已刷新", Toast.LENGTH_SHORT).show()
        })
        btnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        btnRow.addView(makeActionBtn("导出日志", colors.bgSurface, colors.textPrimary, weight = 1f) {
            exportLogsToDownloads()
        })
        hero.addView(btnRow)
        val shareRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(7), 0, 0)
        }
        shareRow.addView(makeActionBtn("发送日志（QQ / 微信 / 邮件）", colors.accentSoft, colors.accent, weight = 1f) {
            shareLogsViaSystemChooser()
        })
        hero.addView(shareRow)
        container.addView(hero)

        container.addView(makeSectionHead("V2 主题 / 框架包（模块级接管）", "冷启动生效 · 双轨熔断保护"))
        container.addView(buildV2PackManagerCard())

        container.addView(makeSectionHead("课程表与取件码状态", "完整开关见「功能」菜单"))
        val bridgeSummary = makeCard()
        val smsGrantedOv = DxPickupSmsHelper.hasReadSmsPermission(this)
        val smsOnOv = DxPickupSmsHelper.isUserEnabled(this)
        val notifGrantedOv = DxPickupNotificationService.isPermissionGranted(this)
        val notifConnectedOv = DxPickupNotificationService.isEffectivelyConnected()
        val notifOnOv = DxPickupNotificationService.isUserEnabled(this)
        val pendingParcelsOv = DxHubBridgeStorage.countPendingPickups(this)
        val pickupHealthy = (smsGrantedOv && smsOnOv) || (notifGrantedOv && notifConnectedOv && notifOnOv)
        bridgeSummary.addView(TextView(this).apply {
            text = "取件码自动识别：" + when {
                smsGrantedOv && smsOnOv && notifConnectedOv -> "短信 + 通知双通道生效中（待取 $pendingParcelsOv 件）"
                smsGrantedOv && smsOnOv -> "短信读取通道已就绪（待取 $pendingParcelsOv 件）"
                notifGrantedOv && notifConnectedOv && notifOnOv -> "通知监听在线（待取 $pendingParcelsOv 件）"
                notifGrantedOv && !notifConnectedOv -> "通知已授权但未绑定（点下方进入功能页重连或授短信权）"
                else -> "待授权（进入「功能」页开启短信与通知识别）"
            }
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(if (pickupHealthy) colors.ok else colors.warn)
        })
        bridgeSummary.addView(TextView(this).apply {
            text = "课程表教务导入与取件码识别开关/权限诊断已统一收纳至左侧「功能」菜单。"
            textSize = 11.2f
            setTextColor(colors.textSecondary)
            setPadding(0, dp(4), 0, dp(9))
        })
        val sumRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        sumRow.addView(makeActionBtn("前往「功能」配置课表与取件码", colors.accent, colors.onAccent, weight = 1f) {
            activeTab = Tab.FEATURES
            renderUi()
        })
        bridgeSummary.addView(sumRow)
        container.addView(bridgeSummary)

        val hostVer = snap?.hostVersionName?.takeIf { it.isNotBlank() } ?: cachedHost.versionName
        val hostCode = snap?.hostVersionCode?.takeIf { it > 0L } ?: cachedHost.versionCode
        val anchorVal = if (snap != null) "${snap.resolved + snap.degraded}/${snap.anchorsTotal}" else "--"
        val featVal = if (snap != null) "${snap.featuresReady}/${snap.featuresTotal}" else "--"

        container.addView(makeStatRow(
            "挂载状态" to Triple(if (snap != null) "已挂载" else "待激活", if (snap != null) snap.framework else "重启微信生效", if (snap != null) colors.ok else colors.warn),
            "微信版本" to Triple(hostVer, if (hostCode > 0L) "Code $hostCode" else "未检测到", colors.accent)
        ))
        container.addView(makeStatRow(
            "锚点命中" to Triple(anchorVal, if (snap != null) "缺失 ${snap.missing}" else "等待同步", colors.textPrimary),
            "支持版本" to Triple("8.0.79–81+", "就绪 $featVal", colors.textPrimary)
        ))

        val guide = makeCard()
        guide.addView(TextView(this).apply {
            text = "快速使用"
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
            setPadding(0, 0, 0, dp(4))
        })
        guide.addView(TextView(this).apply {
            text = "1. 启用模块并勾选微信作用域，彻底关闭并重启微信。\n" +
                "2. 在微信内打开「我 → 设置 → DX设置」或首页右上角「+」即可管理美化与功能。\n" +
                "3. 如需排查问题，切换左侧「日志」页可一键导出到手机默认下载目录。"
            textSize = 11.5f
            setTextColor(colors.textSecondary)
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        container.addView(guide)
    }

    private fun renderFeaturesTab(container: LinearLayout) {
        val snap = cachedSnap

        container.addView(makeSectionHead("课程表与取件码识别", "短信 + 通知双通道"))
        val hubCard = makeCard()
        val smsReadGranted = DxPickupSmsHelper.hasReadSmsPermission(this)
        val smsRecvGranted = DxPickupSmsHelper.hasReceiveSmsPermission(this)
        val smsEnabled = DxPickupSmsHelper.isUserEnabled(this)
        val notifGranted = DxPickupNotificationService.isPermissionGranted(this)
        val notifConnected = DxPickupNotificationService.isEffectivelyConnected()
        val notifEnabled = DxPickupNotificationService.isUserEnabled(this)
        val sensitiveBlocked = DxPickupNotificationService.isSensitiveNotificationsBlocked(this)
        val pendingParcels = DxHubBridgeStorage.countPendingPickups(this)

        hubCard.addView(TextView(this).apply {
            text = "课程表教务导入"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
        })
        hubCard.addView(TextView(this).apply {
            text = "支持拾光仓库 (175+ 高校) 与 edu-ai-dock 教务网页直连抓取，导入后自动同步至微信个人页。"
            textSize = 11.2f
            setTextColor(colors.textSecondary)
            setPadding(0, dp(3), 0, dp(8))
        })
        val eduRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        eduRow.addView(makeActionBtn("教务课表一键导入（拾光仓库 / edu-ai-dock）", colors.accent, colors.onAccent, weight = 1f) {
            try {
                startActivity(Intent(this, DxEduImportActivity::class.java))
            } catch (t: Throwable) {
                Toast.makeText(this, "打开教务导入页失败：${t.message}", Toast.LENGTH_SHORT).show()
            }
        })
        hubCard.addView(eduRow)

        hubCard.addView(View(this).apply {
            setBackgroundColor(colors.border)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(11)
                bottomMargin = dp(10)
            }
        })

        hubCard.addView(TextView(this).apply {
            text = "通道 ①  系统短信直读（当前待取 $pendingParcels 件）"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
        })
        hubCard.addView(TextView(this).apply {
            text = when {
                smsReadGranted && smsRecvGranted && smsEnabled -> "状态：已授予读取+接收短信权限，自动识别生效中 ✓"
                smsReadGranted && smsEnabled -> "状态：已授予短信箱读取权限（进入微信自动增量同步）✓"
                smsReadGranted -> "状态：已授权但已手动暂停"
                else -> "状态：未授权 ✗（Android 15+ 系统常屏蔽敏感短信通知，建议授予此权限确保 100% 识别）"
            }
            textSize = 11.2f
            setTextColor(if (smsReadGranted && smsEnabled) colors.ok else colors.warn)
            setPadding(0, dp(3), 0, dp(8))
        })
        val smsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        smsRow.addView(makeActionBtn(
            if (!smsReadGranted) "申请短信读取权限" else if (smsEnabled) "暂停短信识别" else "恢复短信识别",
            if (!smsReadGranted) colors.accent else colors.accentSoft,
            if (!smsReadGranted) colors.onAccent else colors.accent,
            weight = 1f
        ) {
            if (!smsReadGranted) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    requestPermissions(arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS), reqSmsPerms)
                }
            } else {
                DxPickupSmsHelper.setUserEnabled(this, !smsEnabled)
                renderUi()
            }
        })
        smsRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        smsRow.addView(makeActionBtn("立即扫描短信箱", colors.bgSurface, colors.textPrimary, weight = 1f) {
            if (!smsReadGranted) {
                Toast.makeText(this, "请先点击左侧「申请短信读取权限」", Toast.LENGTH_SHORT).show()
                return@makeActionBtn
            }
            Thread({
                val added = DxPickupSmsHelper.scanRecentSmsInbox(this, lookbackDays = 7, force = true)
                runOnUiThread {
                    Toast.makeText(
                        this,
                        if (added > 0) "已从短信箱识别 $added 条新取件码并同步至微信" else "扫描完成，近 7 天短信箱无新增取件码",
                        Toast.LENGTH_LONG
                    ).show()
                    renderUi()
                }
            }, "dx-sms-manual-scan").start()
        })
        hubCard.addView(smsRow)

        hubCard.addView(View(this).apply {
            setBackgroundColor(colors.border)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(11)
                bottomMargin = dp(10)
            }
        })

        hubCard.addView(TextView(this).apply {
            text = "通道 ②  系统通知监听（菜鸟 / 丰巢 / 顺丰 App 推送）"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
        })
        hubCard.addView(TextView(this).apply {
            val baseStatus = when {
                notifGranted && notifConnected && notifEnabled -> "状态：已授权且监听服务实时在线 ✓"
                notifGranted && !notifConnected -> "状态：已在系统勾选，但后台连接未绑定 ⚠（点击「强制重连」；如仍未连上请为 DX 开启「自启动 / 后台高耗电」）"
                notifGranted -> "状态：已授权但已手动暂停"
                else -> "状态：未授权 ✗（开启后可捕获菜鸟、丰巢等 App 推送的取件码）"
            }
            val sensHint = if (sensitiveBlocked) {
                "\n提示：系统已拦截敏感短信通知内容，请授予上方「短信读取权限」，或在「应用信息 → 右上角更多 → 允许受限制的设置」放行。"
            } else {
                ""
            }
            text = baseStatus + sensHint
            textSize = 11.2f
            setTextColor(if (notifGranted && notifConnected && notifEnabled && !sensitiveBlocked) colors.ok else colors.warn)
            setPadding(0, dp(3), 0, dp(8))
        })
        val notifRow1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        notifRow1.addView(makeActionBtn(
            when {
                !notifGranted -> "去授权通知使用权"
                !notifConnected -> "强制重连监听服务"
                notifEnabled -> "暂停通知监听"
                else -> "恢复通知监听"
            },
            colors.accentSoft,
            colors.accent,
            weight = 1f
        ) {
            when {
                !notifGranted -> {
                    try {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: Throwable) {
                        Toast.makeText(this, "请在系统设置中搜索「通知使用权」并勾选 DX", Toast.LENGTH_LONG).show()
                    }
                }
                !notifConnected -> {
                    DxPickupNotificationService.forceRebindIfGranted(this, force = true)
                    Toast.makeText(this, "正在切换组件状态强制重连通知监听…", Toast.LENGTH_SHORT).show()
                    window?.decorView?.postDelayed({
                        if (isFinishing || isDestroyed) return@postDelayed
                        val okNow = DxPickupNotificationService.isEffectivelyConnected()
                        renderUi()
                        if (okNow) {
                            Toast.makeText(this, "通知监听重连成功，服务已实时在线 ✓", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "系统拦截了后台绑定，请开启 DX 的「自启动 / 后台高耗电」后再点重连", Toast.LENGTH_LONG).show()
                            openAutostartOrBatterySettings()
                        }
                    }, 1200L)
                }
                else -> {
                    DxPickupNotificationService.setUserEnabled(this, !notifEnabled)
                    renderUi()
                }
            }
        })
        notifRow1.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        notifRow1.addView(makeActionBtn("自启动 / 后台权限", colors.bgSurface, colors.textPrimary, weight = 1f) {
            openAutostartOrBatterySettings()
        })
        hubCard.addView(notifRow1)

        val notifRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(7), 0, 0)
        }
        notifRow2.addView(makeActionBtn("扫描通知栏", colors.bgSurface, colors.textPrimary, weight = 1f) {
            val hit = DxPickupNotificationService.scanActiveNotificationsNow()
            Toast.makeText(
                this,
                if (!DxPickupNotificationService.isEffectivelyConnected()) "通知监听服务未连接，请先开启「自启动」并点「强制重连」"
                else if (hit > 0) "已从当前通知栏捕获 $hit 条取件码"
                else "当前通知栏暂无新取件码",
                Toast.LENGTH_SHORT
            ).show()
            renderUi()
        })
        notifRow2.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        notifRow2.addView(makeActionBtn("应用信息(受限设置)", colors.bgSurface, colors.textPrimary, weight = 1f) {
            openAppDetailsSettings()
        })
        notifRow2.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        notifRow2.addView(makeActionBtn("模拟取件码", colors.bgSurface, colors.textPrimary, weight = 0.85f) {
            val sample = DxHubBridgeStorage.parsePickupText(
                "【菜鸟驿站】您的包裹已到达校园南门菜鸟驿站，请凭取件码 6-2-1048 及时取件。",
                "菜鸟驿站"
            )
            if (sample != null) {
                DxHubBridgeStorage.mergePickupCode(this, sample, source = "notification", allowDuplicatePush = true)
                Toast.makeText(this, "已模拟写入取件码 ${sample.code}，切换回微信即可查看", Toast.LENGTH_SHORT).show()
                renderUi()
            }
        })
        hubCard.addView(notifRow2)
        container.addView(hubCard)

        container.addView(makeSectionHead("功能状态", if (snap != null) "${snap.featuresReady}/${snap.featuresTotal} 就绪" else "未同步"))

        val card = makeCard()
        if (snap == null || snap.features.isEmpty()) {
            card.addView(TextView(this).apply {
                text = "暂无同步的功能列表，请先启动一次微信后返回刷新。"
                textSize = 12f
                setTextColor(colors.textSecondary)
                setPadding(0, dp(4), 0, dp(4))
            })
        } else {
            snap.features.forEachIndexed { idx, f ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(7), 0, dp(7))
                }
                val left = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                left.addView(TextView(this).apply {
                    text = f.name
                    textSize = 12.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(colors.textPrimary)
                })
                left.addView(TextView(this).apply {
                    text = if (f.enabled) "已开启" else "未开启"
                    textSize = 10.5f
                    setTextColor(colors.textSecondary)
                })
                row.addView(left)

                val ok = f.status == "就绪" || f.status == "降级就绪"
                row.addView(TextView(this).apply {
                    text = f.status
                    textSize = 10.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(if (ok) colors.ok else colors.warn)
                    background = roundedBg(if (ok) colors.okSoft else colors.warnSoft, 99)
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                })
                card.addView(row)
                if (idx < snap.features.lastIndex) {
                    card.addView(View(this).apply {
                        setBackgroundColor(colors.border)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                    })
                }
            }
        }
        container.addView(card)

        container.addView(makeSectionHead("新手引导与反馈", "GitHub Issues"))
        val fbCard = makeCard()
        fbCard.addView(TextView(this).apply {
            text = "遇到崩溃、适配异常或界面问题时，可点击「发送日志」拉起安卓原生分享卡，直接发送至 QQ、微信或邮件；亦可随时重新打开首页新手引导卡片。"
            textSize = 11.5f
            setTextColor(colors.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(10))
        })
        val guideReplayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(7))
        }
        guideReplayRow.addView(makeActionBtn("重新显示首页新手引导（3 步清单）", colors.accentSoft, colors.accent, weight = 1f) {
            onboardingDismissedVer = 0
            getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().putInt("onboarding_dismissed_ver", 0).apply()
            activeTab = Tab.OVERVIEW
            renderUi()
            Toast.makeText(this, "已恢复首页新手引导卡片", Toast.LENGTH_SHORT).show()
        })
        fbCard.addView(guideReplayRow)
        val fbRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fbRow.addView(makeActionBtn("复制仓库地址", colors.bgSurface, colors.textPrimary, weight = 1f) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DXWeChat", "https://github.com/FllByx/DXWeChat"))
            Toast.makeText(this, "已复制 GitHub 仓库地址", Toast.LENGTH_SHORT).show()
        })
        fbRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        fbRow.addView(makeActionBtn("发送运行日志", colors.accent, colors.onAccent, weight = 1.25f) {
            shareLogsViaSystemChooser()
        })
        fbCard.addView(fbRow)
        container.addView(fbCard)
    }

    private fun renderLogsTab(container: LinearLayout) {
        container.addView(makeSectionHead("运行日志", "导出至 Download"))

        val card = makeCard()
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        chips.addView(makeChip("全部日志", !logOnlyWarnErr) {
            logOnlyWarnErr = false
            renderUi()
        })
        chips.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        chips.addView(makeChip("仅警告/错误", logOnlyWarnErr) {
            logOnlyWarnErr = true
            renderUi()
        })
        card.addView(chips)

        val logText = buildDisplayLogs(logOnlyWarnErr)
        val consoleBox = ScrollView(this).apply {
            background = roundedBg(colors.consoleBg, 10)
            setPadding(dp(9), dp(8), dp(9), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(290)).apply {
                bottomMargin = dp(9)
            }
        }
        consoleBox.addView(TextView(this).apply {
            text = logText
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(colors.consoleFg)
            setTextIsSelectable(true)
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        card.addView(consoleBox)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btnRow.addView(makeActionBtn("刷新", colors.accentSoft, colors.accent, weight = 1f) {
            requestLiveStatusFromHost()
            refreshData()
            renderUi()
            Toast.makeText(this, "日志已刷新", Toast.LENGTH_SHORT).show()
        })
        btnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(5), 1) })
        btnRow.addView(makeActionBtn("导出到下载", colors.accent, colors.onAccent, weight = 1.2f) {
            exportLogsToDownloads()
        })
        btnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(5), 1) })
        btnRow.addView(makeActionBtn("发送日志", colors.accentSoft, colors.accent, weight = 1.15f) {
            shareLogsViaSystemChooser()
        })
        btnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(5), 1) })
        btnRow.addView(makeActionBtn("复制", colors.bgSurface, colors.textPrimary, weight = 0.8f) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DX Logs", buildExportLogPayload()))
            Toast.makeText(this, "已复制日志到剪贴板", Toast.LENGTH_SHORT).show()
        })
        btnRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(5), 1) })
        btnRow.addView(makeActionBtn("清空", colors.dangerSoft, colors.danger, weight = 0.8f) {
            try {
                DxMountStatusReceiver.statusFile(this).delete()
            } catch (_: Throwable) {
            }
            refreshData()
            renderUi()
            Toast.makeText(this, "已清空本地缓存日志", Toast.LENGTH_SHORT).show()
        })
        card.addView(btnRow)
        container.addView(card)

        container.addView(makeSectionHead("新手引导与反馈", "GitHub Issues"))
        val fbCard = makeCard()
        fbCard.addView(TextView(this).apply {
            text = "遇到崩溃、适配异常或界面问题时，可点击「发送日志」拉起安卓原生分享卡，直接发送至 QQ、微信或邮件；亦可随时重新打开首页新手引导卡片。"
            textSize = 11.5f
            setTextColor(colors.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(10))
        })
        val guideReplayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(7))
        }
        guideReplayRow.addView(makeActionBtn("重新显示首页新手引导（3 步清单）", colors.accentSoft, colors.accent, weight = 1f) {
            onboardingDismissedVer = 0
            getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().putInt("onboarding_dismissed_ver", 0).apply()
            activeTab = Tab.OVERVIEW
            renderUi()
            Toast.makeText(this, "已恢复首页新手引导卡片", Toast.LENGTH_SHORT).show()
        })
        fbCard.addView(guideReplayRow)
        val fbRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fbRow.addView(makeActionBtn("复制仓库地址", colors.bgSurface, colors.textPrimary, weight = 1f) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DXWeChat", "https://github.com/FllByx/DXWeChat"))
            Toast.makeText(this, "已复制 GitHub 仓库地址", Toast.LENGTH_SHORT).show()
        })
        fbRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        fbRow.addView(makeActionBtn("发送运行日志", colors.accent, colors.onAccent, weight = 1.25f) {
            shareLogsViaSystemChooser()
        })
        fbCard.addView(fbRow)
        container.addView(fbCard)
    }

    private fun buildOnboardingChecklistCard(snap: MountSnapshot?): LinearLayout {
        val card = makeCard().apply {
            background = roundedBg(colors.bgCard, 16, colors.accent, 1)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        topRow.addView(TextView(this).apply {
            text = "● LSPosed · 新手 3 步快速就绪"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topRow.addView(TextView(this).apply {
            text = "不再提示 ×"
            textSize = 11f
            setTextColor(colors.textTertiary)
            setPadding(dp(8), dp(3), dp(2), dp(3))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                onboardingDismissedVer = appOnboardingVersion
                getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                    .edit()
                    .putInt("onboarding_dismissed_ver", appOnboardingVersion)
                    .apply()
                renderUi()
            }
        })
        card.addView(topRow)

        card.addView(TextView(this).apply {
            text = "独立 App 负责教务课表桥接与系统通知取件码监听；打开微信后还将进入 5 步点线交互引导。"
            textSize = 11f
            setTextColor(colors.textSecondary)
            setPadding(0, 0, 0, dp(8))
        })

        fun addStepRow(
            num: Int,
            title: String,
            desc: String,
            done: Boolean,
            btnLabel: String,
            onClick: () -> Unit
        ) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundedBg(colors.bgSurface, 11, colors.border, 1)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            row.addView(TextView(this).apply {
                text = if (done) "✓" else "$num"
                textSize = 11f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(if (done) Color.WHITE else colors.textPrimary)
                background = roundedBg(
                    if (done) colors.ok else colors.bgCard,
                    99,
                    if (done) colors.ok else colors.accent,
                    1
                )
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(9) }
            })
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            col.addView(TextView(this).apply {
                text = title
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(colors.textPrimary)
            })
            col.addView(TextView(this).apply {
                text = desc
                textSize = 10.5f
                setTextColor(colors.textSecondary)
            })
            row.addView(col)
            row.addView(TextView(this).apply {
                text = btnLabel
                textSize = 10.8f
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setTextColor(if (done) colors.ok else colors.onAccent)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                background = roundedBg(
                    if (done) colors.okSoft else colors.accent,
                    99,
                    if (done) colors.ok else Color.TRANSPARENT,
                    if (done) 1 else 0
                )
                isClickable = true
                isFocusable = true
                setOnClickListener { onClick() }
            })
            card.addView(row)
        }

        val scopeOk = snap != null
        val smsOk = DxPickupSmsHelper.hasReadSmsPermission(this)
        val notifOk = DxPickupNotificationService.isPermissionGranted(this) && DxPickupNotificationService.isEffectivelyConnected()
        val pickupReady = smsOk || notifOk
        addStepRow(
            1,
            "LSPosed 勾选微信作用域",
            if (scopeOk) "模块已激活 · ${snap?.framework ?: "API 102"} 就绪" else "勾选微信后重启微信即可自动同步",
            scopeOk,
            if (scopeOk) "已激活" else "打开微信"
        ) { openWeChat() }

        addStepRow(
            2,
            "开启短信与通知取件码权限",
            when {
                smsOk && notifOk -> "短信读取 + 通知监听均在线 ✓"
                smsOk -> "短信读取已就绪（可到功能页补充通知权限）"
                notifOk -> "通知监听在线（建议再授短信读取防系统屏蔽）"
                else -> "前往「功能」页授予短信读取与通知使用权"
            },
            pickupReady,
            if (pickupReady) "已就绪" else "去配置"
        ) {
            activeTab = Tab.FEATURES
            renderUi()
        }

        addStepRow(
            3,
            "导入高校课程表（拾光仓库）",
            "支持 175+ 高校教务直连与 .wakeup_schedule",
            false,
            "去导入"
        ) {
            try {
                startActivity(Intent(this, DxEduImportActivity::class.java))
            } catch (t: Throwable) {
                Toast.makeText(this, "打开教务导入页失败：${t.message}", Toast.LENGTH_SHORT).show()
            }
        }
        return card
    }

    private fun renderAboutTab(container: LinearLayout) {
        container.addView(makeSectionHead("关于 DX", "版本与环境"))

        val card = makeCard()
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(10))
        }
        hero.addView(TextView(this).apply {
            text = "DX"
            textSize = 17f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.onAccent)
            gravity = Gravity.CENTER
            background = roundedBg(colors.accent, 12)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply {
                marginEnd = dp(10)
            }
        })
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "DX · 点线 UI"
            textSize = 16f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(colors.textPrimary)
        })
        titleCol.addView(TextView(this).apply {
            text = "通过简单的卡片，线条布局框架，来实现界面的美化与提高可读性"
            textSize = 11f
            setTextColor(colors.textSecondary)
        })
        hero.addView(titleCol)
        card.addView(hero)

        val hostLabel = if (cachedHost.installed) {
            "${cachedHost.versionName} (${cachedHost.versionCode})"
        } else {
            "未检测到"
        }
        val rows = listOf(
            "名称" to "DX",
            "版本" to DxConstants.MODULE_VERSION,
            "作者" to "阿詀",
            "兼容微信" to "8.0.79 / 8.0.80 / 8.0.81+",
            "当前微信" to hostLabel,
            "系统环境" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        )
        rows.forEachIndexed { idx, (k, v) ->
            card.addView(makeKvRow(k, v))
            if (idx < rows.lastIndex) {
                card.addView(View(this).apply {
                    setBackgroundColor(colors.border)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                })
            }
        }
        container.addView(card)

        container.addView(makeSectionHead("新手引导与反馈", "GitHub Issues"))
        val fbCard = makeCard()
        fbCard.addView(TextView(this).apply {
            text = "遇到崩溃、适配异常或界面问题时，可点击「发送日志」拉起安卓原生分享卡，直接发送至 QQ、微信或邮件；亦可随时重新打开首页新手引导卡片。"
            textSize = 11.5f
            setTextColor(colors.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(10))
        })
        val guideReplayRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(7))
        }
        guideReplayRow.addView(makeActionBtn("重新显示首页新手引导（3 步清单）", colors.accentSoft, colors.accent, weight = 1f) {
            onboardingDismissedVer = 0
            getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit().putInt("onboarding_dismissed_ver", 0).apply()
            activeTab = Tab.OVERVIEW
            renderUi()
            Toast.makeText(this, "已恢复首页新手引导卡片", Toast.LENGTH_SHORT).show()
        })
        fbCard.addView(guideReplayRow)
        val fbRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fbRow.addView(makeActionBtn("复制仓库地址", colors.bgSurface, colors.textPrimary, weight = 1f) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DXWeChat", "https://github.com/FllByx/DXWeChat"))
            Toast.makeText(this, "已复制 GitHub 仓库地址", Toast.LENGTH_SHORT).show()
        })
        fbRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        fbRow.addView(makeActionBtn("发送运行日志", colors.accent, colors.onAccent, weight = 1.25f) {
            shareLogsViaSystemChooser()
        })
        fbCard.addView(fbRow)
        container.addView(fbCard)

        container.addView(makeSectionHead("开源仓库调用与致谢", "感谢开源社区"))
        val ossCard = makeCard()
        ossCard.addView(TextView(this).apply {
            text = "DX 遵循极简公益理念，衷心感谢以下 GitHub 开源仓库与原作者的启发和底层支持（点击可复制仓库链接）："
            textSize = 11.2f
            setTextColor(colors.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(8))
        })
        val ossList = listOf(
            Triple("libxposed/api", "LSPosed 团队", "Xposed API 102 标准模块接口"),
            Triple("LSPosed/LSPlant", "LSPosed 团队", "ART 运行时 Java 方法 Hook 引擎"),
            Triple("jmpews/Dobby", "jmpews", "轻量级跨平台 Native Inline Hook"),
            Triple("LuckyPray/DexKit", "LuckyPray", "高性能跨版本 DEX 字节码检索库"),
            Triple("topjohnwu/zygisk-module-sample", "topjohnwu & KernelSU/ReZygisk 社区", "Zygisk 模块注入规范"),
            Triple("ShiGuangSchedule/shiguang_warehouse", "拾光课程表团队", "175+ 高校教务课表适配仓库与 JS Bridge 协议"),
            Triple("HaoZai000/edu-ai-dock", "HaoZai000", "高校教务课表抓取兼容协议与索引"),
            Triple("emilkowalski/sonner", "Emil Kowalski", "堆叠轻提示动效设计参考"),
            Triple("pacocoursey/cmdk", "Paco Coursey", "命令面板模糊搜索评分交互参考"),
            Triple("barvian/number-flow", "Maxwell Barvian", "数字平滑滚动加载动效参考"),
            Triple("gpbl/react-day-picker", "Giampaolo Bellavite", "极简日历单日点选交互参考"),
            Triple("clauderic/dnd-kit", "Clauderic Demers", "卡片自由拖拽排序交互参考"),
            Triple("floating-ui/floating-ui", "Floating UI 团队", "悬浮气泡菜单锚点定位思想"),
            Triple("davidjerleke/embla-carousel", "David Jerleke", "平滑物理惯性轮播曲线参考"),
            Triple("react-dropzone/react-dropzone", "react-dropzone 团队", "文件选取与导入交互参考")
        )
        ossList.forEachIndexed { idx, (repo, author, usage) ->
            if (idx > 0) {
                ossCard.addView(View(this).apply {
                    setBackgroundColor(colors.border)
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                })
            }
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(7), 0, dp(7))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val url = "https://github.com/$repo"
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText(repo, url))
                    Toast.makeText(this@DxStatusActivity, "已复制：$url", Toast.LENGTH_SHORT).show()
                }
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = repo
                textSize = 11.8f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(colors.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            top.addView(TextView(this).apply {
                text = "致谢 $author"
                textSize = 10.2f
                setTextColor(colors.textTertiary)
            })
            item.addView(top)
            item.addView(TextView(this).apply {
                text = usage
                textSize = 10.8f
                setTextColor(colors.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
            ossCard.addView(item)
        }
        container.addView(ossCard)
    }

    private fun buildDisplayLogs(onlyWarnErr: Boolean): String {
        val snap = cachedSnap
        val sb = StringBuilder()
        sb.appendLine("===== DX ${DxConstants.MODULE_VERSION} 状态快照 =====")
        sb.appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        sb.appendLine("微信: ${cachedHost.versionName} (${cachedHost.versionCode})")
        if (snap != null) {
            sb.appendLine("挂载: ${snap.framework} | 锚点 ${snap.resolved + snap.degraded}/${snap.anchorsTotal} (缺失 ${snap.missing})")
            sb.appendLine("预置库: ${snap.dexProfile}")
            sb.appendLine("同步时间: ${formatTime(snap.generatedAtMs)}")
            sb.appendLine()
            sb.appendLine("===== 最近运行日志 =====")
            val lines = snap.recentLogs.lines().filter { it.isNotBlank() }
            val filtered = if (onlyWarnErr) {
                lines.filter {
                    it.contains("[W]") || it.contains("[E]") || it.contains("WARN", true) ||
                        it.contains("ERR", true) || it.contains("FAIL", true)
                }
            } else {
                lines
            }
            if (filtered.isEmpty()) {
                sb.appendLine(if (onlyWarnErr) "(暂无警告或错误日志)" else "(暂无运行日志)")
            } else {
                for (l in filtered) sb.appendLine(l)
            }
        } else {
            sb.appendLine("挂载: 尚未收到微信运行快照（请启用模块并重启微信）")
        }
        return sb.toString().trimEnd()
    }

    private fun buildExportLogPayload(): String {
        val sb = StringBuilder(4096)
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())
        sb.appendLine("===== DX ${DxConstants.MODULE_VERSION} Exported Log =====")
        sb.appendLine("ExportedAt: $now")
        sb.appendLine("Author: 阿詀")
        sb.appendLine("AppPackage: $packageName")
        sb.appendLine()
        sb.appendLine(buildDisplayLogs(onlyWarnErr = false))
        val snap = cachedSnap
        if (snap != null && snap.features.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("===== Feature Status =====")
            for (f in snap.features) {
                sb.appendLine("- ${f.name}: enabled=${f.enabled}, applied=${f.applied}, status=${f.status}")
            }
        }
        return sb.toString()
    }

    private fun exportLogsToStorage(): ExportedLogResult {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
        val fileName = "DX_log_${ts}.txt"
        val payload = buildExportLogPayload()
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val errors = ArrayList<String>(5)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relPath = Environment.DIRECTORY_DOWNLOADS + "/"
            val uris = listOf(
                "Downloads(primary)" to MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                "Downloads(external)" to MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "Files(external)" to MediaStore.Files.getContentUri("external")
            )
            for ((tag, collection) in uris) {
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(collection, values)
                    if (uri == null) {
                        errors.add("$tag: insert=null")
                        continue
                    }
                    try {
                        contentResolver.openOutputStream(uri, "w")?.use { out ->
                            out.write(bytes)
                            out.flush()
                        } ?: throw IllegalStateException("openOutputStream returned null")
                        val done = ContentValues().apply {
                            put(MediaStore.MediaColumns.IS_PENDING, 0)
                        }
                        try { contentResolver.update(uri, done, null, null) } catch (_: Throwable) {}
                        return ExportedLogResult(
                            success = true,
                            detail = "/sdcard/Download/$fileName",
                            rawPayload = payload,
                            contentUri = uri,
                            fileName = fileName
                        )
                    } catch (t: Throwable) {
                        try { contentResolver.delete(uri, null, null) } catch (_: Throwable) {}
                        throw t
                    }
                } catch (t: Throwable) {
                    errors.add("$tag: ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        }

        val fallbackDirs = ArrayList<File>(4)
        try {
            @Suppress("DEPRECATION")
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let { fallbackDirs.add(it) }
        } catch (_: Throwable) {
        }
        try {
            getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { fallbackDirs.add(it) }
        } catch (_: Throwable) {
        }
        fallbackDirs.add(File(filesDir, "dx_logs"))

        for (dir in fallbackDirs) {
            try {
                if (!dir.exists()) dir.mkdirs()
                val outFile = File(dir, fileName)
                outFile.writeBytes(bytes)
                if (outFile.exists() && outFile.length() > 0L) {
                    return ExportedLogResult(
                        success = true,
                        detail = outFile.absolutePath,
                        rawPayload = payload,
                        contentUri = null,
                        fileName = fileName
                    )
                }
            } catch (t: Throwable) {
                errors.add("${dir.name}: ${t.javaClass.simpleName}: ${t.message}")
            }
        }

        return ExportedLogResult(
            success = false,
            detail = errors.take(4).joinToString("\n").ifBlank { "导出失败" },
            rawPayload = payload,
            contentUri = null,
            fileName = fileName
        )
    }

    private fun exportLogsToDownloads() {
        val res = exportLogsToStorage()
        showExportResultDialog(res)
    }

    private fun shareLogsViaSystemChooser(preExported: ExportedLogResult? = null) {
        val res = preExported ?: exportLogsToStorage()
        try {
            val fileName = res.fileName.ifBlank { "DX_log.txt" }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "DX 运行与错误日志 ($fileName)")
                if (res.contentUri != null) {
                    putExtra(Intent.EXTRA_STREAM, res.contentUri)
                    putExtra(Intent.EXTRA_TEXT, "DX v${DxConstants.MODULE_VERSION} 运行日志（附件：$fileName）")
                    clipData = ClipData.newRawUri(fileName, res.contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else {
                    putExtra(Intent.EXTRA_TEXT, res.rawPayload.take(90_000).ifBlank { "(暂无日志)" })
                }
            }
            startActivity(Intent.createChooser(sendIntent, "发送 DX 日志至..."))
        } catch (t: Throwable) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DX 运行日志", res.rawPayload))
            Toast.makeText(this, "无法拉起分享卡片，已自动复制日志到剪贴板", Toast.LENGTH_LONG).show()
        }
    }

    private fun showExportResultDialog(res: ExportedLogResult) {
        val builder = AlertDialog.Builder(this)
            .setTitle(if (res.success) "日志已导出" else "导出失败")
            .setMessage(if (res.success) "已保存至：\n${res.detail}" else "无法写入下载目录（可直接点击「发送日志」或「复制全文」）：\n${res.detail}")
            .setPositiveButton("发送日志") { _, _ ->
                shareLogsViaSystemChooser(res)
            }
            .setNegativeButton("确定", null)
        if (res.rawPayload.isNotEmpty()) {
            builder.setNeutralButton("复制全文") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("DX 运行日志", res.rawPayload))
                Toast.makeText(this, "已复制日志全文到剪贴板", Toast.LENGTH_SHORT).show()
            }
        }
        builder.show()
    }

    private fun openWeChat() {
        val pkg = cachedHost.pkgName
        if (pkg.isNullOrBlank()) {
            Toast.makeText(this, "未检测到微信客户端", Toast.LENGTH_SHORT).show()
            return
        }
        val launch = packageManager.getLaunchIntentForPackage(pkg)
        if (launch != null) {
            startActivity(launch)
        } else {
            Toast.makeText(this, "无法启动微信", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showSelfCheckDialog() {
        Toast.makeText(this, "DX ${DxConstants.MODULE_VERSION} 团队开发版运行正常", Toast.LENGTH_SHORT).show()
    }

    private fun saveUiPrefs() {
        getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit()
            .putBoolean("dark_mode", darkMode)
            .putBoolean("rail_right", railRight)
            .putBoolean("rail_collapsed", railCollapsed)
            .apply()
    }

    private fun formatTime(ms: Long): String {
        if (ms <= 0L) return "--"
        return SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(ms))
    }

    private fun makeHamburgerButton(onClick: () -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = roundedBg(colors.bgCard, 9, colors.border, 1)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setOnClickListener { onClick() }
        }
        box.addView(View(this).apply {
            background = object : Drawable() {
                private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors.textPrimary
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    style = Paint.Style.STROKE
                }
                private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors.textPrimary
                    style = Paint.Style.FILL
                }
                override fun draw(canvas: Canvas) {
                    val b = bounds
                    val u = minOf(b.width(), b.height()).toFloat() / 24f
                    if (u <= 0f) return
                    stroke.strokeWidth = 1.85f * u
                    canvas.save()
                    canvas.translate(b.left.toFloat(), b.top.toFloat())
                    canvas.drawLine(4.2f * u, 7f * u, 19.8f * u, 7f * u, stroke)
                    canvas.drawLine(4.2f * u, 12f * u, 19.8f * u, 12f * u, stroke)
                    canvas.drawLine(4.2f * u, 17f * u, 15.6f * u, 17f * u, stroke)
                    canvas.drawCircle(19.0f * u, 17f * u, 1.25f * u, fill)
                    canvas.restore()
                }
                override fun setAlpha(alpha: Int) { stroke.alpha = alpha; fill.alpha = alpha }
                override fun setColorFilter(cf: ColorFilter?) { stroke.colorFilter = cf; fill.colorFilter = cf }
                @Deprecated("Deprecated in Java")
                override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
            }
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
        })
        return box
    }

    private fun makeVectorTopButton(isSwap: Boolean, onClick: () -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            background = roundedBg(colors.bgCard, 9, colors.border, 1)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setOnClickListener { onClick() }
        }
        box.addView(View(this).apply {
            background = object : Drawable() {
                private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors.textPrimary
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                    style = Paint.Style.STROKE
                }
                private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = colors.textPrimary
                    style = Paint.Style.FILL
                }
                override fun draw(canvas: Canvas) {
                    val b = bounds
                    val u = minOf(b.width(), b.height()).toFloat() / 24f
                    if (u <= 0f) return
                    stroke.strokeWidth = 1.85f * u
                    canvas.save()
                    canvas.translate(b.left.toFloat(), b.top.toFloat())
                    if (isSwap) {

                        canvas.drawLine(5.0f * u, 8.8f * u, 18.8f * u, 8.8f * u, stroke)
                        canvas.drawLine(15.4f * u, 5.6f * u, 18.8f * u, 8.8f * u, stroke)
                        canvas.drawLine(15.4f * u, 12.0f * u, 18.8f * u, 8.8f * u, stroke)
                        canvas.drawLine(19.0f * u, 15.2f * u, 5.2f * u, 15.2f * u, stroke)
                        canvas.drawLine(8.6f * u, 12.0f * u, 5.2f * u, 15.2f * u, stroke)
                        canvas.drawLine(8.6f * u, 18.4f * u, 5.2f * u, 15.2f * u, stroke)
                    } else {

                        canvas.drawCircle(12f * u, 12f * u, 8.2f * u, stroke)
                        canvas.drawLine(12f * u, 4.2f * u, 12f * u, 19.8f * u, stroke)
                        canvas.drawCircle(15.6f * u, 12f * u, 1.55f * u, fill)
                    }
                    canvas.restore()
                }
                override fun setAlpha(alpha: Int) { stroke.alpha = alpha; fill.alpha = alpha }
                override fun setColorFilter(cf: ColorFilter?) { stroke.colorFilter = cf; fill.colorFilter = cf }
                @Deprecated("Deprecated in Java")
                override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
            }
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
        })
        return box
    }

    private fun makeRailIconDrawable(tab: Tab, tint: Int): Drawable = object : Drawable() {
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            style = Paint.Style.STROKE
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.FILL
        }
        override fun draw(canvas: Canvas) {
            val b = bounds
            val u = minOf(b.width(), b.height()).toFloat() / 24f
            if (u <= 0f) return
            stroke.strokeWidth = 1.85f * u
            canvas.save()
            canvas.translate(b.left.toFloat(), b.top.toFloat())
            when (tab) {
                Tab.OVERVIEW -> {

                    stroke.strokeWidth = 1.7f * u
                    canvas.drawRoundRect(4.0f * u, 4.0f * u, 10.6f * u, 10.6f * u, 2.0f * u, 2.0f * u, stroke)
                    canvas.drawRoundRect(13.4f * u, 4.0f * u, 20.0f * u, 10.6f * u, 2.0f * u, 2.0f * u, stroke)
                    canvas.drawRoundRect(4.0f * u, 13.4f * u, 10.6f * u, 20.0f * u, 2.0f * u, 2.0f * u, stroke)
                    canvas.drawCircle(16.7f * u, 16.7f * u, 2.8f * u, stroke)
                    canvas.drawCircle(16.7f * u, 16.7f * u, 1.0f * u, fill)
                }
                Tab.FEATURES -> {

                    canvas.drawLine(4f * u, 7f * u, 20f * u, 7f * u, stroke)
                    canvas.drawLine(4f * u, 12f * u, 20f * u, 12f * u, stroke)
                    canvas.drawLine(4f * u, 17f * u, 20f * u, 17f * u, stroke)
                    canvas.drawCircle(9.0f * u, 7f * u, 2.1f * u, fill)
                    canvas.drawCircle(15.5f * u, 12f * u, 2.1f * u, fill)
                    canvas.drawCircle(10.5f * u, 17f * u, 2.1f * u, fill)
                }
                Tab.LOGS -> {

                    canvas.drawCircle(5.4f * u, 7f * u, 1.25f * u, fill)
                    canvas.drawLine(9.0f * u, 7f * u, 19.8f * u, 7f * u, stroke)
                    canvas.drawLine(4.4f * u, 12f * u, 19.8f * u, 12f * u, stroke)
                    canvas.drawLine(4.4f * u, 17f * u, 14.8f * u, 17f * u, stroke)
                }
                Tab.ABOUT -> {

                    canvas.drawCircle(12f * u, 12f * u, 8.6f * u, stroke)
                    canvas.drawLine(12f * u, 11.2f * u, 12f * u, 16.4f * u, stroke)
                    canvas.drawCircle(12f * u, 7.9f * u, 1.15f * u, fill)
                }
            }
            canvas.restore()
        }
        override fun setAlpha(alpha: Int) { stroke.alpha = alpha; fill.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { stroke.colorFilter = cf; fill.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun makeSectionHead(title: String, sub: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(2), 0, dp(2), dp(7))
            addView(TextView(this@DxStatusActivity).apply {
                text = title
                textSize = 15.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(colors.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(TextView(this@DxStatusActivity).apply {
                text = sub
                textSize = 10.5f
                setTextColor(colors.textTertiary)
            })
        }
    }

    private fun makeCard(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(colors.bgCard, 13, colors.border, 1)
            setPadding(dp(11), dp(10), dp(11), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
    }

    private fun makeStatRow(
        left: Pair<String, Triple<String, String, Int>>,
        right: Pair<String, Triple<String, String, Int>>
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
            addView(makeStatCard(left.first, left.second.first, left.second.second, left.second.third))
            addView(View(this@DxStatusActivity).apply { layoutParams = LinearLayout.LayoutParams(dp(7), 1) })
            addView(makeStatCard(right.first, right.second.first, right.second.second, right.second.third))
        }
    }

    private fun makeStatCard(label: String, value: String, sub: String, valColor: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(colors.bgCard, 13, colors.border, 1)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@DxStatusActivity).apply {
                text = label
                textSize = 10.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(colors.textSecondary)
            })
            addView(TextView(this@DxStatusActivity).apply {
                text = value
                textSize = 14.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(valColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3), 0, dp(2))
            })
            addView(TextView(this@DxStatusActivity).apply {
                text = sub
                textSize = 10f
                setTextColor(colors.textTertiary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    private fun makeActionBtn(label: String, bg: Int, fg: Int, weight: Float, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(fg)
            gravity = Gravity.CENTER
            background = roundedBg(bg, 9)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
            setOnClickListener { onClick() }
        }
    }

    private fun makeChip(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(if (selected) colors.onAccent else colors.textSecondary)
            background = roundedBg(
                if (selected) colors.accent else colors.bgSurface,
                99,
                if (selected) Color.TRANSPARENT else colors.border,
                if (selected) 0 else 1
            )
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener { onClick() }
        }
    }

    private fun makeKvRow(k: String, v: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
            addView(TextView(this@DxStatusActivity).apply {
                text = k
                textSize = 11.5f
                setTextColor(colors.textSecondary)
            })
            addView(TextView(this@DxStatusActivity).apply {
                text = v
                textSize = 11.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(colors.textPrimary)
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
    }
}
