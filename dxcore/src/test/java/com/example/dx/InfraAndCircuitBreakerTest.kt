package com.example.dx

import com.example.dx.anchor.AnchorResolutionResult
import com.example.dx.anchor.AnchorSpec
import com.example.dx.anchor.AnchorStatus
import com.example.dx.anchor.ResolutionTier
import com.example.dx.infra.Diagnostics
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxLog
import com.example.dx.infra.FeatureState
import com.example.dx.infra.InMemoryConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InfraAndCircuitBreakerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `all v022 feature toggles default to false on first install`() {
        val config = DxConfig(InMemoryConfigStore())
        config.ensureSchemaInitialized()
        assertEquals(16, DxConfig.ALL_FEATURE_KEYS.size)
        for (key in DxConfig.ALL_FEATURE_KEYS) {
            assertFalse("Feature $key must default to false", config.isFeatureEnabled(key))
        }
        assertEquals(35, config.getGlobalBgVeilPercent())
        assertEquals(999, config.getForwardLimitMax())
        assertEquals("[已拦截]", config.getSnsNoDeleteTipText())
        assertEquals(500, config.getKeepLogs())
        assertTrue(config.isAntiRevokeGrayTipEnabled())
        assertFalse(config.isAntiRevokeBlockSelfEnabled())
        assertEquals(85, config.getAvatarTimeSizeTenthsDp())
        assertEquals(-1, config.getAvatarTimeExtraTopDp())
    }

    @Test
    fun `sns_no_ad migrates on upgrade when biz_no_ad enabled and identifies ad objects`() {
        val store = InMemoryConfigStore()
        store.putBoolean("feature.biz_no_ad.enabled", true)
        val cfg = DxConfig(store)
        cfg.ensureSchemaInitialized()
        assertTrue("Existing biz_no_ad users should inherit sns_no_ad", cfg.isFeatureEnabled("sns_no_ad"))

        cfg.setFeatureEnabled("sns_no_ad", false)
        cfg.ensureSchemaInitialized()
        assertFalse(cfg.isFeatureEnabled("sns_no_ad"))

        class FakeAdPost { fun isAd(): Boolean = true }
        class FakeFriendPost { fun isAd(): Boolean = false }
        class FakeWrapper(val info: Any)

        assertTrue(com.example.dx.feature.sns.SnsNoAdFeature.isAdDataObject(FakeAdPost()))
        assertFalse(com.example.dx.feature.sns.SnsNoAdFeature.isAdDataObject(FakeFriendPost()))
        assertTrue(com.example.dx.feature.sns.SnsNoAdFeature.isAdDataObject(FakeWrapper(FakeAdPost())))
        assertFalse(com.example.dx.feature.sns.SnsNoAdFeature.isAdDataObject(FakeWrapper(FakeFriendPost())))
        assertTrue(com.example.dx.infra.PrivacyBlurEngine.isTargetWeChatActivityName("com.tencent.mm.ui.contact.OpenIMAddressUI"))
        assertTrue(com.example.dx.infra.PrivacyBlurEngine.isTargetWeChatActivityName("com.tencent.mm.ui.contact.ChatroomContactUI"))
    }

    @Test
    fun `avatar time formatter and top spacing helper prevent clipping cleanly`() {
        assertEquals("", com.example.dx.feature.avatarTime.AvatarTimeFeature.formatTime(0L))
        assertEquals("", com.example.dx.feature.avatarTime.AvatarTimeFeature.formatTime(-1L))
        val formatted = com.example.dx.feature.avatarTime.AvatarTimeFeature.formatTime(1700000000000L)
        assertTrue("Expected HH:mm:ss format, got $formatted", formatted.matches(Regex("^\\d{2}:\\d{2}:\\d{2}$")))

        assertEquals(
            0,
            com.example.dx.feature.avatarTime.AvatarTimeFeature.computeExtraTopPaddingPx(
                hasTimeHeader = true, sizeDp = 8.5f, extraTopDpMode = -1, visibleInsetTopPx = 22f, density = 3.6f
            )
        )

        val autoPad = com.example.dx.feature.avatarTime.AvatarTimeFeature.computeExtraTopPaddingPx(
            hasTimeHeader = false, sizeDp = 8.5f, extraTopDpMode = -1, visibleInsetTopPx = 22f, density = 3.6f
        )
        assertTrue("Expected autoPad in [14..32]px on 3.6x screen, got $autoPad", autoPad in 14..32)
        assertEquals(
            29,
            com.example.dx.feature.avatarTime.AvatarTimeFeature.computeExtraTopPaddingPx(
                hasTimeHeader = false, sizeDp = 8.5f, extraTopDpMode = 8, visibleInsetTopPx = 22f, density = 3.6f
            )
        )
    }

    @Test
    fun `nine patch codec parses default bubble asset borders builds valid chunk and mirrors cleanly`() {

        val rawW = 130
        val rawH = 114
        val contentW = rawW - 2
        val contentH = rawH - 2
        val black = 0xFF000000.toInt()

        val top = IntArray(contentW)
        top[63] = black; top[64] = black
        val left = IntArray(contentH)
        left[39] = black; left[40] = black
        val bottom = IntArray(contentW)
        for (i in 53..79) bottom[i] = black
        val right = IntArray(contentH)
        for (i in 44..62) right[i] = black

        val spec = com.example.dx.feature.bubbleTheme.NinePatchCodec.parseRawBorder(
            rawW, rawH, top, left, bottom, right
        )
        assertNotNull(spec)
        assertEquals(128, spec!!.contentWidth)
        assertEquals(112, spec.contentHeight)
        assertEquals(listOf(63, 65), spec.xDivs.toList())
        assertEquals(listOf(39, 41), spec.yDivs.toList())
        assertEquals(53, spec.padLeft)
        assertEquals(44, spec.padTop)
        assertEquals(48, spec.padRight)
        assertEquals(49, spec.padBottom)

        val chunk = com.example.dx.feature.bubbleTheme.NinePatchCodec.buildNinePatchChunk(spec)

        assertEquals(84, chunk.size)
        assertEquals(1, chunk[0].toInt())
        assertEquals(2, chunk[1].toInt())
        assertEquals(2, chunk[2].toInt())
        assertEquals(9, chunk[3].toInt())

        val mirrored = com.example.dx.feature.bubbleTheme.NinePatchCodec.mirrorSpecHorizontally(spec)
        assertEquals(48, mirrored.padLeft)
        assertEquals(53, mirrored.padRight)
        assertEquals(listOf(63, 65), mirrored.xDivs.toList())

        val cwd = File(System.getProperty("user.dir") ?: ".")
        val root = if (File(cwd, "targets.json").exists()) cwd else cwd.parentFile
        assertTrue(File(root, "app/src/main/assets/bubbles/default_from.9.png").exists())
        assertTrue(File(root, "app/src/main/assets/bubbles/default_to.9.png").exists())

        assertTrue(com.example.dx.feature.bubbleTheme.BubbleThemeFeature.shouldSkipMsgType(10000))
        assertTrue(com.example.dx.feature.bubbleTheme.BubbleThemeFeature.shouldSkipMsgType(3))
        assertFalse(com.example.dx.feature.bubbleTheme.BubbleThemeFeature.shouldSkipMsgType(1))
        assertFalse(com.example.dx.feature.bubbleTheme.BubbleThemeFeature.shouldSkipMsgType(34))
        assertFalse(com.example.dx.feature.bubbleTheme.BubbleThemeFeature.shouldSkipMsgType(49))
    }

    @Test
    fun `miui hyperos light and dark palettes provide distinct accessible colors`() {
        val light = com.example.dx.ui.panel.MiuiPalette.light()
        val dark = com.example.dx.ui.panel.MiuiPalette.dark()
        assertFalse(light.isDark)
        assertTrue(dark.isDark)
        assertEquals(0xFF3482FF.toInt(), light.primary)
        assertEquals(0xFF277AF7.toInt(), dark.primary)
        assertEquals(0xFFF7F7F7.toInt(), light.surface)
        assertEquals(0xFF000000.toInt(), dark.surface)
        assertTrue(light.cardBg != light.surface)
        assertTrue(dark.cardBg != dark.surface)
    }

    @Test
    fun `sns no delete diff detects only deleted feeds within server time window without false positives`() {
        val w = listOf(
            com.example.dx.feature.sns.SnsNoDeleteFeature.WindowRow(1001L, "friend_a", 2000),
            com.example.dx.feature.sns.SnsNoDeleteFeature.WindowRow(1002L, "test_acc", 1950),
            com.example.dx.feature.sns.SnsNoDeleteFeature.WindowRow(1003L, "friend_b", 1500)
        )
        val serverIds = setOf(1001L, 1004L)
        val deleted = com.example.dx.feature.sns.SnsNoDeleteFeature.detectMissingDeletedIds(
            windowRows = w,
            serverIds = serverIds,
            minServerCreateTime = 1800
        )
        assertEquals(1, deleted.size)
        assertEquals(1002L, deleted.single().snsId)
        assertEquals("test_acc", deleted.single().userName)

        val t1 = com.example.dx.feature.sns.SnsNoDeleteFeature.prependDeletedTip("今天天气不错", "[对方已删除]")
        assertEquals("[对方已删除] 今天天气不错", t1)
        assertEquals(t1, com.example.dx.feature.sns.SnsNoDeleteFeature.prependDeletedTip(t1, "[对方已删除]"))
        assertEquals("[已拦截]", com.example.dx.feature.sns.SnsNoDeleteFeature.prependDeletedTip("", "[已拦截]"))

        val sql = com.example.dx.feature.sns.SnsNoDeleteFeature.buildEnsureVisibilitySql(listOf(-3376802037843226075L))
        assertNotNull(sql)
        assertTrue(sql!!.contains("sourceType | 2 | 8"))
        assertTrue(sql.contains("-3376802037843226075"))
    }

    @Test
    fun `anti revoke helpers detect revoke wording and strip xml links`() {
        assertTrue(com.example.dx.feature.antiRevoke.AntiRevokeFeature.looksLikeRevokeContent("\"张三\"撤回了一条消息"))
        assertTrue(com.example.dx.feature.antiRevoke.AntiRevokeFeature.looksLikeRevokeContent("Alice recalled a message"))
        assertFalse(com.example.dx.feature.antiRevoke.AntiRevokeFeature.looksLikeRevokeContent("你好，今晚吃饭吗"))
        assertEquals(
            "\"测试号\"撤回了一条消息",
            com.example.dx.feature.antiRevoke.AntiRevokeFeature.sanitizeReplaceMsg("<_wc_custom_link_>\"测试号\"</_wc_custom_link_>撤回了一条消息")
        )
    }

    @Test
    fun `two phase commit circuit breaker auto disables lingering pending feature on next boot`() {
        val stateDir = File(tmp.root, "state")
        val state = FeatureState(stateDir)
        val config = DxConfig(InMemoryConfigStore())

        config.setFeatureEnabled("forward_limit", true)
        state.beginApply("forward_limit", nowMs = 1000L)
        state.commitApply("forward_limit", installed = true, nowMs = 1050L)

        config.setFeatureEnabled("no_hotpatch", true)
        state.beginApply("no_hotpatch", nowMs = 2000L)

        val stateAfterFirstRestart = FeatureState(stateDir)
        val firstRecoveries = stateAfterFirstRestart.recoverPendingFeatures(
            DxConfig.ALL_FEATURE_KEYS,
            config,
            nowMs = 5000L
        )
        assertTrue(firstRecoveries.isEmpty())
        assertTrue(config.isFeatureEnabled("no_hotpatch"))

        stateAfterFirstRestart.beginApply("no_hotpatch", nowMs = 6000L)
        val stateAfterSecondRestart = FeatureState(stateDir)
        val recoveries = stateAfterSecondRestart.recoverPendingFeatures(
            DxConfig.ALL_FEATURE_KEYS,
            config,
            nowMs = 9000L
        )

        assertEquals(1, recoveries.size)
        assertEquals("no_hotpatch", recoveries.single().featureKey)
        assertEquals(FeatureState.CIRCUIT_BREAKER_MSG, recoveries.single().reason)

        assertFalse(config.isFeatureEnabled("no_hotpatch"))
        assertTrue(config.isFeatureEnabled("forward_limit"))

        val snap = stateAfterSecondRestart.readState("no_hotpatch")
        assertFalse(snap.pending)
        assertFalse(snap.installed)
        assertEquals(false, snap.enabled)
        assertEquals(FeatureState.CIRCUIT_BREAKER_MSG, snap.failure)
        assertEquals(9000L, snap.failureAt)
    }

    @Test
    fun `diagnostics builds json and copyable text report and writes to disk`() {
        val diag = Diagnostics("com.tencent.mm", "8.0.80", 3220L, "0.1.0-8.0.80")
        val specOk = AnchorSpec("anti-revoke.status", "anti_revoke", "com.tencent.mm.storage.g9", "dd", "(Lcom/tencent/mm/storage/f9;)V")
        val specMiss = AnchorSpec("no-hotpatch.tinker-flags", "no_hotpatch", "com.tencent.tinker.loader.app.TinkerApplication", "getTinkerFlags", "()I")

        val anchors = listOf(
            AnchorResolutionResult(specOk, AnchorStatus.RESOLVED, ResolutionTier.STATIC, resolvedClass = specOk.cls, resolvedMethod = specOk.method, resolvedDesc = specOk.desc, reason = "ok", elapsedMs = 2),
            AnchorResolutionResult(specMiss, AnchorStatus.MISSING, ResolutionTier.NONE, reason = "not found", elapsedMs = 4)
        )
        val features = listOf(
            Diagnostics.FeatureHealth("anti_revoke", "消息防撤回", false, false, 1, 1, "就绪", null),
            Diagnostics.FeatureHealth("no_hotpatch", "阻止微信热更新", false, false, 1, 0, "锚点缺失", null)
        )

        val report = diag.buildReport(anchors, features, emptyList(), nowMs = 1700000000000L)
        assertEquals(1, report.featureAnchorsResolvedCount)
        assertEquals(1, report.countsByStatus[AnchorStatus.RESOLVED])
        assertEquals(1, report.countsByStatus[AnchorStatus.MISSING])

        val copyText = report.toCopyableText()
        assertTrue(copyText.contains("RESOLVED=1"))
        assertTrue(copyText.contains("MISSING=1"))
        assertTrue(copyText.contains("anti-revoke.status"))

        val written = diag.writeReportToDisk(report, tmp.root)
        assertNotNull(written)
        assertTrue(written!!.exists())
        assertTrue(File(tmp.root, "dx-report.txt").exists())
    }

    @Test
    fun `ring buffer logger enforces max capacity`() {
        DxLog.clear()
        DxLog.configure(level = DxLog.Level.DEBUG, keepLogs = 50)
        for (i in 1..80) {
            DxLog.i("Test", "entry-$i")
        }
        val snap = DxLog.snapshot()
        assertEquals(50, snap.size)
        assertEquals("entry-31", snap.first().message)
        assertEquals("entry-80", snap.last().message)
        DxLog.clear()
        DxLog.configure(level = DxLog.Level.INFO, keepLogs = 500)
    }

    @Suppress("unused")
    class CrossVersionTargetSample {
        fun renamedObfMethod(input: String, count: Int): Boolean = input.length == count
    }

    @Test
    fun `dex profile store persists scanned anchors and rescues mismatched obfuscation without rescanning`() {
        val fakeApk = File(tmp.root, "wechat_8055.apk").apply {
            writeBytes(ByteArray(128 * 1024) { (it * 31).toByte() })
        }
        val fp = com.example.dx.anchor.DexProfileStore.computeHostFingerprint(fakeApk.absolutePath, "8.0.55", 2720L)
        assertEquals(2720L, fp.versionCode)
        assertEquals(fakeApk.length(), fp.apkSize)
        assertEquals(8, fp.quickHash.length)

        val profilesDir = File(tmp.root, "dex_profiles")
        val store = com.example.dx.anchor.DexProfileStore(
            profilesDir = profilesDir,
            hostFingerprint = fp,
            builtinLibrary = com.example.dx.anchor.BuiltinDexLibrary.EMPTY
        )

        val spec = AnchorSpec(
            id = "test.cross-version",
            feature = "anti_revoke",
            cls = "com.tencent.mm.obf.MissingIn8055",
            method = "oldName",
            desc = "(Ljava/lang/String;I)Z",
            required = true,
            shapes = listOf(com.example.dx.anchor.AnchorShape(params = 2, ret = "Z"))
        )

        val mockSearcher = object : com.example.dx.anchor.ShapeSearcher {
            var searchCalls = 0
            override fun search(
                spec: AnchorSpec,
                restrictToClasses: Set<String>
            ): List<com.example.dx.anchor.ShapeCandidate> {
                searchCalls++
                return listOf(
                    com.example.dx.anchor.ShapeCandidate(
                        className = CrossVersionTargetSample::class.java.name,
                        methodName = "renamedObfMethod",
                        descriptor = "(Ljava/lang/String;I)Z"
                    )
                )
            }
            override fun close() = Unit
        }

        val resolver = com.example.dx.anchor.AnchorResolver(
            classLoader = CrossVersionTargetSample::class.java.classLoader!!,
            shapeSearcher = mockSearcher,
            retryAttempts = 1,
            retryDelayMs = 0L,
            profileStore = store
        )
        val fastRes = resolver.resolveAll(listOf(spec), allowDexKitFallback = false).single()
        assertEquals(AnchorStatus.MISSING, fastRes.status)
        assertEquals(0, mockSearcher.searchCalls)

        val scanSummary = resolver.fullDexScan(listOf(spec))
        assertEquals(1, scanSummary.resolvedCount)
        assertEquals(1, mockSearcher.searchCalls)
        assertNotNull(scanSummary.savedProfileFile)
        assertTrue(scanSummary.savedProfileFile!!.isFile)
        assertEquals(AnchorStatus.RESOLVED_DEGRADED, scanSummary.results.single().status)
        assertEquals(ResolutionTier.DEXKIT_SHAPE, scanSummary.results.single().tier)

        val nextBootResolver = com.example.dx.anchor.AnchorResolver(
            classLoader = CrossVersionTargetSample::class.java.classLoader!!,
            shapeSearcher = com.example.dx.anchor.NoOpShapeSearcher,
            retryAttempts = 1,
            retryDelayMs = 0L,
            profileStore = store
        )
        val cachedRes = nextBootResolver.resolveAll(listOf(spec), allowDexKitFallback = false).single()
        assertEquals(AnchorStatus.RESOLVED_DEGRADED, cachedRes.status)
        assertEquals("renamedObfMethod", cachedRes.resolvedMethod)
        assertNotNull(cachedRes.executable)
    }

    @Test
    fun `dx hooker enforces non blank hook id and tracks unhook cleanly across backends`() {
        var unhookedCount = 0
        val fakeBackend = object : com.example.dx.infra.DxHookBackend {
            override val backendName = "TestBackend"
            override fun hook(
                executable: java.lang.reflect.Executable,
                hookId: String,
                priority: Int,
                callback: com.example.dx.infra.DxHookCallback
            ): com.example.dx.infra.DxHookHandle {
                return object : com.example.dx.infra.DxHookHandle {
                    override val id = hookId
                    override fun unhook() {
                        unhookedCount++
                    }
                }
            }
        }
        val hooker = com.example.dx.infra.DxHooker(fakeBackend)
        val m = CrossVersionTargetSample::class.java.getDeclaredMethod("renamedObfMethod", String::class.java, Int::class.javaPrimitiveType)
        hooker.hook("feat_a", "dx.test.hook1", m) { it.proceed() }
        assertEquals(1, hooker.activeHookCount("feat_a"))
        assertEquals(1, hooker.unhookOwner("feat_a"))
        assertEquals(1, unhookedCount)
        assertEquals(0, hooker.totalActiveHooks())
    }
}
