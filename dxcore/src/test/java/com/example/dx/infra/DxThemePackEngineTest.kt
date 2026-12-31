package com.example.dx.infra

import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DxThemePackEngineTest {

    @After
    fun tearDownSdk() {
        DxHostBaseSdk.resetAllForTesting()
    }

    private fun buildZipBytes(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun builtInPacksAreValidDistinctAndLookupWorks() {
        val packs = DxThemePackEngine.listBuiltInPacks()
        assertEquals(3, packs.size)
        assertNotNull(DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_DEFAULT_ID))
        assertNotNull(DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_MINIMAL_INK_ID))
        assertNotNull(DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_SOFT_AURORA_ID))
        assertNull(DxThemePackEngine.findBuiltInPack("non_existent_pack"))

        val minimal = DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_MINIMAL_INK_ID)!!
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, minimal.layout.momentsPhotoLayout)

        val aurora = DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_SOFT_AURORA_ID)!!
        assertEquals(DxConfig.RED_PACKET_STYLE_TRANSPARENT, aurora.tokens.redPacketCardStyle)
        assertEquals(DxConfig.BANNER_STYLE_CAPSULE, aurora.layout.bannerStyle)
    }

    @Test
    fun parsesUnifiedJsonManifestAndAppliesToConfig() {
        val json = """
            {
              "manifest": {
                "id": "nordic_paper_v1",
                "name": "北欧纸感 · Nordic Paper",
                "author": "Alice",
                "version": "1.2.0",
                "description": "柔和暖灰极简主题",
                "minDxCoreVersion": "1.0.0",
                "engineSchema": 1,
                "tags": ["极简", "暖灰"],
                "previewAccentHex": "#0EA5E9"
              },
              "tokens": {
                "appearanceMode": "light",
                "accentPreset": "dotline_custom_rgb",
                "customAccentRgbHex": "#0EA5E9",
                "strokeLevel": 2,
                "cardRadiusDp": 20,
                "cardOpacityPct": 85,
                "avatarRadiusPct": 35,
                "uiScalePct": 96,
                "fontScalePct": 108,
                "redPacketCardStyle": "transparent",
                "patternStyle": "cross_grid",
                "patternTint": "cool",
                "darkOverrides": { "cardBg": "#CC121620" },
                "lightOverrides": { "cardBg": "#E6FFFFFF" }
              },
              "layout": {
                "bannerStyle": "capsule",
                "dockHeightDp": 56,
                "chatChromePeek": true,
                "momentsPhotoLayout": "side_by_side",
                "momentsMaxTextLines": 5
              },
              "motion": {
                "chatTransitionStyle": "wipe_rtl",
                "chatTransitionSpeedPct": 135,
                "sendAnimStyle": "fly_up",
                "bubbleAnimSpeedPct": 150,
                "bubbleCurve": [0.22, 1.0, 0.36, 1.0],
                "transitionCurve": [0.18, 0.95, 0.30, 1.0]
              },
              "interactions": {
                "doubleTapBubbleMode": "copy",
                "swipeQuoteEnabled": true
              }
            }
        """.trimIndent()

        val pack = DxThemePackEngine.parseFromJson(json).getOrThrow()
        assertEquals("nordic_paper_v1", pack.manifest.id)
        assertEquals("Alice", pack.manifest.author)
        assertEquals(2, pack.manifest.tags.size)
        assertEquals(0.22f, pack.motion.bubbleCurve!!.x1, 0.001f)
        assertEquals("#CC121620", pack.tokens.darkOverrides["cardBg"])

        val cfg = DxConfig(InMemoryConfigStore())
        val applied = DxThemePackEngine.applyThemePack(pack, cfg)
        assertTrue(applied.appliedFields >= 20)
        assertEquals("nordic_paper_v1", cfg.getActiveThemePackId())
        assertEquals(DxConfig.ACCENT_CUSTOM_RGB, cfg.getDotLineAccent())
        assertEquals(0xFF0EA5E9.toInt(), cfg.getDotLineCustomAccentRgb())
        assertEquals(20, cfg.getGlobalCardRadiusDp())
        assertEquals(96, cfg.getUiScalePct())
        assertEquals(108, cfg.getFontScalePct())
        assertEquals(DxConfig.RED_PACKET_STYLE_TRANSPARENT, cfg.getRedPacketCardStyle())
        assertEquals(DxConfig.BANNER_STYLE_CAPSULE, cfg.getBannerStyle())
        assertTrue(cfg.isChatChromePeekEnabled())
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, cfg.getMomentsPhotoLayout())
        assertEquals(135, cfg.getChatTransitionSpeedPct())
        assertEquals(150, cfg.getBubbleAnimSpeedPct())
        assertEquals(DxConfig.DOUBLE_TAP_COPY, cfg.getDoubleTapBubbleMode())
        assertEquals(pack.motion.bubbleCurve, DxThemePackEngine.getActiveBubbleCurve())
    }

    @Test
    fun parsesZipDxthemeArchiveWithSplitFilesAndVerifiedAssets() {
        val manifestJson = """
            {
              "id": "forest_breeze",
              "name": "林间微风",
              "author": "DX Community",
              "version": "1.0.0",
              "engineSchema": 1,
              "tokens": { "accentPreset": "dotline_blue" }
            }
        """.trimIndent()
        val tokensJson = """
            {
              "accentPreset": "dotline_green",
              "cardRadiusDp": 16,
              "fontScalePct": 105
            }
        """.trimIndent()
        val assetsJson = """
            {
              "wallpaper": "assets/bg.webp",
              "outgoingBubble9Patch": "assets/bubble_out.9.png",
              "iconOverrides": {
                "tab_chat": "assets/icons/chat.svg"
              }
            }
        """.trimIndent()

        val zip = buildZipBytes(
            mapOf(
                "manifest.json" to manifestJson.toByteArray(Charsets.UTF_8),
                "tokens.json" to tokensJson.toByteArray(Charsets.UTF_8),
                "assets.json" to assetsJson.toByteArray(Charsets.UTF_8),
                "assets/bg.webp" to byteArrayOf(0x52, 0x49, 0x46, 0x46),
                "assets/bubble_out.9.png" to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                "assets/icons/chat.svg" to "<svg></svg>".toByteArray(Charsets.UTF_8)
            )
        )

        val pack = DxThemePackEngine.parseFromZipBytes(zip, "/themes/forest.dxtheme").getOrThrow()
        assertEquals("forest_breeze", pack.manifest.id)

        assertEquals(DxConfig.ACCENT_GREEN, pack.tokens.accentPreset)
        assertEquals(16, pack.tokens.cardRadiusDp)
        assertEquals(105, pack.tokens.fontScalePct)
        assertEquals("assets/bg.webp", pack.assets.wallpaperEntry)
        assertEquals("assets/bubble_out.9.png", pack.assets.outgoingBubble9Patch)
        assertEquals("assets/icons/chat.svg", pack.assets.iconOverrides["tab_chat"])
        assertEquals("/themes/forest.dxtheme", pack.sourcePath)
    }

    @Test
    fun rejectsPathTraversalExecutableSmugglingAndInvalidSchemas() {
        val validManifest = """{"id":"safe_id","name":"Safe","version":"1.0.0","engineSchema":1}"""
            .toByteArray(Charsets.UTF_8)

        val traversalZip = buildZipBytes(
            mapOf(
                "manifest.json" to validManifest,
                "../evil.json" to "{}".toByteArray()
            )
        )
        assertTrue(DxThemePackEngine.parseFromZipBytes(traversalZip).isFailure)

        val encodedTraversalZip = buildZipBytes(
            mapOf(
                "manifest.json" to validManifest,
                "assets/%2e%2e/escape.png" to byteArrayOf(1, 2, 3)
            )
        )
        assertTrue(DxThemePackEngine.parseFromZipBytes(encodedTraversalZip).isFailure)

        val dexZip = buildZipBytes(
            mapOf(
                "manifest.json" to validManifest,
                "assets/payload.dex" to byteArrayOf(0x64, 0x65, 0x78, 0x0A)
            )
        )
        assertTrue(DxThemePackEngine.parseFromZipBytes(dexZip).isFailure)

        val soZip = buildZipBytes(
            mapOf(
                "manifest.json" to validManifest,
                "lib/libhook.so" to byteArrayOf(0x7F, 0x45, 0x4C, 0x46)
            )
        )
        assertTrue(DxThemePackEngine.parseFromZipBytes(soZip).isFailure)

        val missingAssetZip = buildZipBytes(
            mapOf(
                "manifest.json" to validManifest,
                "assets.json" to """{"wallpaper":"assets/missing.png"}""".toByteArray()
            )
        )
        assertTrue(DxThemePackEngine.parseFromZipBytes(missingAssetZip).isFailure)

        assertTrue(
            DxThemePackEngine.parseFromJson("""{"id":"future","name":"Future","engineSchema":99}""").isFailure
        )
        assertTrue(
            DxThemePackEngine.parseFromJson("""{"id":"zero","name":"Zero","engineSchema":0}""").isFailure
        )

        assertTrue(
            DxThemePackEngine.parseFromJson(
                """{"id":"bad_color","name":"Bad","tokens":{"customAccentRgbHex":"#GGGGGG"}}"""
            ).isFailure
        )
        assertTrue(
            DxThemePackEngine.parseFromJson(
                """{"id":"bad_curve","name":"Bad","motion":{"bubbleCurve":[1.5,0.0,0.5,1.0]}}"""
            ).isFailure
        )
        assertTrue(
            DxThemePackEngine.parseFromJson(
                """{"id":"bad_scale","name":"Bad","tokens":{"fontScalePct":300}}"""
            ).isFailure
        )
        assertTrue(
            DxThemePackEngine.parseFromJson(
                """{"id":"bad_enum","name":"Bad","tokens":{"redPacketCardStyle":"neon_rainbow"}}"""
            ).isFailure
        )

        val huge = """{"id":"huge","name":"Huge","description":"${"a".repeat(300 * 1024)}"}"""
        assertTrue(DxThemePackEngine.parseFromJson(huge).isFailure)
    }

    @Test
    fun rollbackRestoresOriginalUserSettingsAcrossMultipleThemeSwitches() {
        val cfg = DxConfig(InMemoryConfigStore()).apply {
            setFeatureEnabled("anti_revoke", true)
            setFeatureEnabled("global_bg", true)
            setDotLineAccent(DxConfig.ACCENT_ROSE)
            setGlobalCardRadiusDp(15)
            setFontScalePct(112)
            setBubbleAnimSpeedPct(125)
            setRedPacketCardStyle(DxConfig.RED_PACKET_STYLE_SOLID)
            setMomentsPhotoLayout(DxConfig.MOMENTS_PHOTO_GRID)
        }

        val packA = DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_MINIMAL_INK_ID)!!
        val resA = DxThemePackEngine.applyThemePack(packA, cfg)
        assertNotNull(resA.backupSnapshotCode)
        assertTrue(DxThemePackEngine.hasRollbackSnapshot(cfg))
        assertEquals(DxConfig.ACCENT_SLATE, cfg.getDotLineAccent())
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, cfg.getMomentsPhotoLayout())
        assertEquals(95, cfg.getFontScalePct())

        val packB = DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_SOFT_AURORA_ID)!!
        val resB = DxThemePackEngine.applyThemePack(packB, cfg)
        assertEquals(resA.backupSnapshotCode, resB.backupSnapshotCode)
        assertEquals(DxConfig.MONET_MODE_DARK, cfg.getGlobalBgMonetMode())
        assertEquals(DxConfig.RED_PACKET_STYLE_TRANSPARENT, cfg.getRedPacketCardStyle())

        val restored = DxThemePackEngine.restoreDefaultDotLineTheme(cfg)
        assertTrue(restored.restoredFromSnapshot)
        assertFalse(DxThemePackEngine.hasRollbackSnapshot(cfg))
        assertEquals("", cfg.getActiveThemePackId())
        assertEquals("", cfg.getActiveThemePackPath())
        assertTrue(cfg.isFeatureEnabled("anti_revoke"))
        assertEquals(DxConfig.ACCENT_ROSE, cfg.getDotLineAccent())
        assertEquals(15, cfg.getGlobalCardRadiusDp())
        assertEquals(112, cfg.getFontScalePct())
        assertEquals(125, cfg.getBubbleAnimSpeedPct())
        assertEquals(DxConfig.RED_PACKET_STYLE_SOLID, cfg.getRedPacketCardStyle())
        assertEquals(DxConfig.MOMENTS_PHOTO_GRID, cfg.getMomentsPhotoLayout())
    }

    @Test
    fun exportCurrentConfigAsThemeJsonAndScanLocalDirectoryWorkSafely() {
        val src = DxConfig(InMemoryConfigStore()).apply {
            setGlobalBgMonetMode(DxConfig.MONET_MODE_DARK)
            setDotLineAccent(DxConfig.ACCENT_VIOLET)
            setGlobalCardRadiusDp(24)
            setFontScalePct(110)
            setBubbleAnimSpeedPct(145)
            setRedPacketCardStyle(DxConfig.RED_PACKET_STYLE_TRANSPARENT)
            setMomentsPhotoLayout(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE)
        }

        val exportedJson = DxThemePackEngine.exportCurrentConfigAsThemeJson(
            config = src,
            id = "my_custom_export",
            name = "我的导出主题",
            author = "Tester"
        )
        val parsed = DxThemePackEngine.parseFromJson(exportedJson).getOrThrow()
        assertEquals("my_custom_export", parsed.manifest.id)
        assertEquals(DxConfig.ACCENT_VIOLET, parsed.tokens.accentPreset)
        assertEquals(110, parsed.tokens.fontScalePct)
        assertEquals(145, parsed.motion.bubbleAnimSpeedPct)
        assertEquals(DxConfig.RED_PACKET_STYLE_TRANSPARENT, parsed.tokens.redPacketCardStyle)
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, parsed.layout.momentsPhotoLayout)

        val tmpDir = File(System.getProperty("java.io.tmpdir"), "dx_themes_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            File(tmpDir, "a_custom.json").writeText(exportedJson, Charsets.UTF_8)
            File(tmpDir, "b_zip.dxtheme").writeBytes(
                buildZipBytes(
                    mapOf("manifest.json" to """{"id":"zip_ok","name":"Zip OK","engineSchema":1}""".toByteArray())
                )
            )
            File(tmpDir, "c_poisoned.dxtheme").writeBytes(
                buildZipBytes(
                    mapOf(
                        "manifest.json" to """{"id":"evil","name":"Evil","engineSchema":1}""".toByteArray(),
                        "classes.dex" to byteArrayOf(0x64, 0x65, 0x78)
                    )
                )
            )

            val scanned = DxThemePackEngine.scanLocalThemePacks(tmpDir)
            assertEquals(2, scanned.size)
            assertEquals(listOf("my_custom_export", "zip_ok"), scanned.map { it.manifest.id })
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun fontScaleAndBubbleAnimSpeedMathAreBoundedAndIdempotent() {

        assertEquals(42f, DxFontManager.computeScaledTextSizePx(42f, 100), 0.001f)
        assertEquals(50.4f, DxFontManager.computeScaledTextSizePx(42f, 120), 0.01f)
        assertEquals(33.6f, DxFontManager.computeScaledTextSizePx(42f, 80), 0.01f)

        assertEquals(54.6f, DxFontManager.computeScaledTextSizePx(42f, 200), 0.01f)
        assertEquals(33.6f, DxFontManager.computeScaledTextSizePx(42f, 20), 0.01f)

        val cfg = DxConfig(InMemoryConfigStore())
        assertEquals(360L, cfg.scaleBubbleAnimDuration(360L))
        cfg.setBubbleAnimSpeedPct(200)
        assertEquals(180L, cfg.scaleBubbleAnimDuration(360L))
        cfg.setBubbleAnimSpeedPct(50)
        assertEquals(720L, cfg.scaleBubbleAnimDuration(360L))

        val fastList = ArrayList<ChatInputEffectsEngine.ShatterParticle>()
        val slowList = ArrayList<ChatInputEffectsEngine.ShatterParticle>()
        ChatInputEffectsEngine.spawnDeleteParticles(fastList, 100f, 50f, 30f, 40f, 3f, 0xFF000000.toInt(), 0xFF07C160.toInt(), 42)
        ChatInputEffectsEngine.spawnDeleteParticles(slowList, 100f, 50f, 30f, 40f, 3f, 0xFF000000.toInt(), 0xFF07C160.toInt(), 42)
        repeat(12) {
            ChatInputEffectsEngine.stepParticles(fastList, 16f, 3f, speedScale = 2.0f)
            ChatInputEffectsEngine.stepParticles(slowList, 16f, 3f, speedScale = 0.5f)
        }
        assertTrue("2x speed particles should expire faster", fastList.size < slowList.size)

        val (off1, alpha1) = ChatVisualEffectsEngine.evalTypingDotWave(100L, 0, speedScale = 2.0f)
        val (off2, alpha2) = ChatVisualEffectsEngine.evalTypingDotWave(200L, 0, speedScale = 1.0f)
        assertEquals(off2, off1, 0.001f)
        assertEquals(alpha2, alpha1, 0.001f)

        val barsFast = ChatVisualEffectsEngine.evalVoiceEqualizerBars(500L, 7, speedScale = 2.0f)
        val barsNorm = ChatVisualEffectsEngine.evalVoiceEqualizerBars(1000L, 7, speedScale = 1.0f)
        for (i in 0 until 7) {
            assertEquals(barsNorm[i], barsFast[i], 0.001f)
        }
    }

    @Test
    fun enforcesMinCoreVersionOnJsonZipImportAndApply() {

        val futureJson = """
            {
              "manifest": {
                "id": "future_pack",
                "name": "未来主题",
                "version": "2.0.0",
                "minCoreVersion": "9.5.0",
                "engineSchema": 1
              }
            }
        """.trimIndent()
        val jsonRes = DxThemePackEngine.parseFromJson(futureJson, currentCoreVersion = "1.0.3")
        assertTrue("Expected failure for newer minCoreVersion", jsonRes.isFailure)
        val msg = jsonRes.exceptionOrNull()?.message.orEmpty()
        assertTrue("Expected localized version message, got: $msg", msg.contains("9.5.0") && msg.contains("1.0.3"))

        val futureZip = buildZipBytes(
            mapOf(
                "manifest.json" to """{"id":"patch_future","name":"Patch Future","minDxCoreVersion":"1.0.4","engineSchema":1}"""
                    .toByteArray(Charsets.UTF_8)
            )
        )
        val zipRes = DxThemePackEngine.parseFromZipBytes(futureZip, currentCoreVersion = "1.0.3")
        assertTrue(zipRes.isFailure)
        assertTrue(zipRes.exceptionOrNull()?.message.orEmpty().contains("1.0.4"))

        assertTrue(
            DxThemePackEngine.parseFromJson(
                """{"id":"exact_ver","name":"Exact","minCoreVersion":"1.0.3","engineSchema":1}""",
                currentCoreVersion = "1.0.3"
            ).isSuccess
        )

        val cfg = DxConfig(InMemoryConfigStore()).apply {
            setDotLineAccent(DxConfig.ACCENT_AMBER)
        }
        val directPack = DxThemePackEngine.DxThemePack(
            manifest = DxThemePackEngine.ThemeManifest(
                id = "direct_future",
                name = "Direct Future",
                minDxCoreVersion = "2.1.0"
            ),
            tokens = DxThemePackEngine.ThemeTokens(accentPreset = DxConfig.ACCENT_VIOLET)
        )
        val applyRes = DxThemePackEngine.applyThemePack(directPack, cfg, currentCoreVersion = "1.0.3")
        assertFalse(applyRes.success)
        assertEquals(0, applyRes.appliedFields)
        assertTrue(applyRes.summary.contains("2.1.0") && applyRes.summary.contains("1.0.3"))
        assertEquals(DxConfig.ACCENT_AMBER, cfg.getDotLineAccent())
        assertEquals("", cfg.getActiveThemePackId())
        assertFalse(DxThemePackEngine.hasRollbackSnapshot(cfg))
    }

    @Test
    fun restorePreviousConfigPreservesBackupWhenImportFails() {
        val cfg = DxConfig(InMemoryConfigStore()).apply {
            setDotLineAccent(DxConfig.ACCENT_TEAL)
            setGlobalCardRadiusDp(14)
        }
        val pack = DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_SOFT_AURORA_ID)!!
        val applied = DxThemePackEngine.applyThemePack(pack, cfg)
        assertTrue(applied.success)
        assertTrue(DxThemePackEngine.hasRollbackSnapshot(cfg))

        DxThemePackEngine.injectBackupSnapshotForTesting(cfg, "DX2-CORRUPT-0000")

        val failedRestore = DxThemePackEngine.restorePreviousConfig(cfg)
        assertFalse("Expected restore failure on corrupted backup", failedRestore.success)
        assertFalse(failedRestore.restoredFromSnapshot)

        assertTrue("Backup snapshot must remain intact on failure", DxThemePackEngine.hasRollbackSnapshot(cfg))
        assertEquals(DxThemePackEngine.BUILTIN_SOFT_AURORA_ID, cfg.getActiveThemePackId())

        val failedDefaultRestore = DxThemePackEngine.restoreDefaultDotLineTheme(cfg)
        assertFalse(failedDefaultRestore.success)
        assertTrue(DxThemePackEngine.hasRollbackSnapshot(cfg))

        val validBackup = applied.backupSnapshotCode!!
        DxThemePackEngine.injectBackupSnapshotForTesting(cfg, validBackup)
        val okRestore = DxThemePackEngine.restorePreviousConfig(cfg)
        assertTrue(okRestore.success)
        assertTrue(okRestore.restoredFromSnapshot)
        assertFalse("Backup should be cleared after confirmed success", DxThemePackEngine.hasRollbackSnapshot(cfg))
        assertEquals(DxConfig.ACCENT_TEAL, cfg.getDotLineAccent())
        assertEquals(14, cfg.getGlobalCardRadiusDp())
        assertEquals("", cfg.getActiveThemePackId())
    }

    @Test
    fun extractsMountsAndExportsRealDxthemeZipAssetsAndRejectsZipSlip() {
        val tmpRoot = File(System.getProperty("java.io.tmpdir"), "dx_zip_mount_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            val manifestJson = """
                {
                  "id": "aurora_zip_pack",
                  "name": "极光完整包",
                  "author": "DX Dev",
                  "version": "1.1.0",
                  "minCoreVersion": "1.0.3",
                  "engineSchema": 1,
                  "config": {
                    "appearanceMode": "dark",
                    "accentPreset": "dotline_violet",
                    "cardRadiusDp": 22
                  },
                  "slotOverrides": {
                    "HOME_BANNER": { "style": "capsule" }
                  },
                  "interactionRules": {
                    "CHAT_BUBBLE_SURFACE": { "doubleTap": "quote" }
                  }
                }
            """.trimIndent()

            val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02, 0x03, 0x04)
            val fakeBubble = ByteArray(48) { idx -> if (idx < fakePng.size) fakePng[idx] else 0x11 }
            val fakeTtf = ByteArray(64) { idx ->
                when (idx) {
                    0 -> 0x00
                    1 -> 0x01
                    2 -> 0x00
                    3 -> 0x00
                    else -> 0x22
                }
            }

            val zipBytes = buildZipBytes(
                mapOf(
                    "manifest.json" to manifestJson.toByteArray(Charsets.UTF_8),
                    "assets/wallpaper.png" to fakePng,
                    "assets/bubbles/from.9.png" to fakeBubble,
                    "assets/bubbles/to.9.png" to fakeBubble,
                    "assets/fonts/rounded.ttf" to fakeTtf,
                    "assets/icons/tab_chat.png" to fakePng,
                    "assets/icons/fab_plus.png" to fakePng
                )
            )
            val zipFile = File(tmpRoot, "aurora_zip_pack.dxtheme").apply { writeBytes(zipBytes) }
            val mountDir = File(tmpRoot, "mounted")

            val cfg = DxConfig(InMemoryConfigStore())
            val res = DxThemePackEngine.importAndApplyThemeFile(
                file = zipFile,
                config = cfg,
                mountRootDir = mountDir,
                currentCoreVersion = "1.0.3"
            ).getOrThrow()

            assertTrue(res.success)
            assertEquals("aurora_zip_pack", cfg.getActiveThemePackId())
            assertEquals(DxConfig.MONET_MODE_DARK, cfg.getGlobalBgMonetMode())
            assertEquals(DxConfig.ACCENT_VIOLET, cfg.getDotLineAccent())
            assertEquals(22, cfg.getGlobalCardRadiusDp())

            val mounted = res.mountedAssets
            assertNotNull("Expected mounted ZIP assets", mounted)
            assertEquals(6, mounted!!.mountedAssetCount())
            assertNotNull(mounted.wallpaperPath)
            assertTrue(File(mounted.wallpaperPath!!).isFile)
            assertEquals(mounted.wallpaperPath, cfg.getCustomWallpaperPath())
            assertNotNull(mounted.bubbleFromPath)
            assertTrue(File(mounted.bubbleFromPath!!).isFile)
            assertNotNull(mounted.bubbleToPath)
            assertTrue(File(mounted.bubbleToPath!!).isFile)
            assertNotNull(mounted.fontPath)
            assertTrue(File(mounted.fontPath!!).isFile)
            assertEquals(setOf("tab_chat", "fab_plus"), mounted.iconFiles.keys)

            assertEquals(mounted, DxHostBaseSdk.getMountedThemeAssets())
            val dump = JSONObject(DxHostBaseSdk.dumpRegistryJson())
            assertEquals(6, dump.getJSONObject("mountedAssets").getInt("totalMountedAssets"))
            assertEquals(1, dump.getJSONArray("iconProviders").length())

            val bubblesDir = File(tmpRoot, "export_bubbles").apply {
                mkdirs()
                File(this, "from.9.png").writeBytes(fakeBubble)
                File(this, "to.9.png").writeBytes(fakeBubble)
            }
            val fontsDir = File(tmpRoot, "export_fonts").apply {
                mkdirs()
                File(this, "custom_export.ttf").writeBytes(fakeTtf)
            }
            cfg.setAppFontStyle("${DxConfig.FONT_CUSTOM_PREFIX}custom_export.ttf")

            val exportedZip = DxThemePackEngine.exportCurrentConfigAsThemeZipBytes(
                config = cfg,
                id = "exported_bundle",
                name = "导出打包测试",
                bubblesDir = bubblesDir,
                fontsDir = fontsDir
            )
            val reParsed = DxThemePackEngine.parseFromZipBytes(exportedZip, currentCoreVersion = "1.0.3").getOrThrow()
            assertEquals("exported_bundle", reParsed.manifest.id)
            assertEquals("assets/wallpaper.png", reParsed.assets.wallpaperEntry)
            assertEquals("assets/bubbles/from.9.png", reParsed.assets.incomingBubble9Patch)
            assertEquals("assets/bubbles/to.9.png", reParsed.assets.outgoingBubble9Patch)
            assertEquals("assets/fonts/custom_export.ttf", reParsed.assets.fontEntry)
            assertEquals(setOf("tab_chat", "fab_plus"), reParsed.assets.iconOverrides.keys)

            val restored = DxThemePackEngine.restorePreviousConfig(cfg)
            assertTrue(restored.success)
            assertNull(DxHostBaseSdk.getMountedThemeAssets())
            assertEquals("", cfg.getCustomWallpaperPath())

            val zipSlipBytes = buildZipBytes(
                mapOf(
                    "manifest.json" to """{"id":"slip_evil","name":"Slip","engineSchema":1}""".toByteArray(),
                    "../../escaped_pwn.png" to fakePng
                )
            )
            val slipRes = DxThemePackEngine.extractZipThemePack(zipSlipBytes, mountDir)
            assertTrue("Expected Zip Slip archive to be rejected", slipRes.isFailure)
            assertFalse(File(tmpRoot, "escaped_pwn.png").exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun hostBaseSdkDispatchesSlotsIconsInteractionsAndIsolatesCrashingExtensions() {
        DxHostBaseSdk.resetAllForTesting()

        DxHostBaseSdk.updateCapabilities(
            DxHostCapabilities(
                coreVersion = "1.0.3",
                hostVersionName = "8.0.81",
                hostVersionCode = 3240L,
                frameworkLabel = "LSPosed",
                isDarkMode = true,
                accentColor = 0xFF6366F1.toInt(),
                uiScaleFactor = 1.05f
            )
        )
        DxHostBaseSdk.bindAnchorBridge(object : DxHostAnchorBridge {
            private val map = mapOf(
                "bubble-theme.bind-post" to DxResolvedAnchorInfo("bubble-theme.bind-post", "com.tencent.mm.b0", "m", "()V")
            )
            override fun getResolvedTarget(anchorId: String): DxResolvedAnchorInfo? = map[anchorId]
            override fun listResolvedAnchorIds(): Set<String> = map.keys
            override fun isAnchorReady(anchorId: String): Boolean = map.containsKey(anchorId)
        })
        assertTrue(DxHostBaseSdk.getAnchorBridge()!!.isAnchorReady("bubble-theme.bind-post"))
        assertFalse(DxHostBaseSdk.getAnchorBridge()!!.isAnchorReady("unknown.anchor"))
        assertEquals(1, DxHostBaseSdk.getCapabilities().anchorCount)

        val faultyCalls = AtomicInteger(0)
        val healthyCalls = AtomicInteger(0)

        DxHostBaseSdk.registerSlotRenderer(object : DxUiSlotRenderer {
            override val id = "faulty_banner_ext"
            override val slot = DxUiSlotId.HOME_BANNER
            override val priority = 200
            override fun onRenderSlot(context: DxUiSlotContext): Boolean {
                faultyCalls.incrementAndGet()
                throw IllegalStateException("Boom from 3rd-party theme!")
            }
        })
        DxHostBaseSdk.registerSlotRenderer(object : DxUiSlotRenderer {
            override val id = "healthy_banner_ext"
            override val slot = DxUiSlotId.HOME_BANNER
            override val priority = 100
            override fun onRenderSlot(context: DxUiSlotContext): Boolean {
                healthyCalls.incrementAndGet()
                return true
            }
        })

        repeat(5) {
            val handled = DxHostBaseSdk.dispatchSlotRender(DxUiSlotContext(slot = DxUiSlotId.HOME_BANNER))
            assertTrue("Healthy fallback renderer must still handle slot", handled)
        }
        assertEquals(DxHostBaseSdk.CIRCUIT_BREAKER_THRESHOLD, faultyCalls.get())
        assertEquals(5, healthyCalls.get())
        assertTrue(DxHostBaseSdk.isExtensionQuarantined("faulty_banner_ext"))
        assertFalse(DxHostBaseSdk.isExtensionQuarantined("healthy_banner_ext"))

        DxHostBaseSdk.resetExtensionQuarantine("faulty_banner_ext")
        assertFalse(DxHostBaseSdk.isExtensionQuarantined("faulty_banner_ext"))

        val customDrawable = ColorDrawable(0xFF0EA5E9.toInt())
        DxHostBaseSdk.registerIconProvider(object : DxIconPackProvider {
            override val id = "custom_icons_high"
            override val priority = 50
            override fun resolveIcon(iconKey: String, sizePx: Int, tintColor: Int): Drawable? =
                if (iconKey == DxHostBaseSdk.ICON_TAB_CHAT) customDrawable else null
            override fun listProvidedKeys(): Set<String> = setOf(DxHostBaseSdk.ICON_TAB_CHAT)
        })
        assertEquals(customDrawable, DxHostBaseSdk.resolveIconDrawable(DxHostBaseSdk.ICON_TAB_CHAT, 48, 0))
        assertNull(DxHostBaseSdk.resolveIconDrawable(DxHostBaseSdk.ICON_SEARCH, 48, 0))
        assertEquals(1, DxHostBaseSdk.getIconHitCounts()[DxHostBaseSdk.ICON_TAB_CHAT])

        DxHostBaseSdk.registerInteractionInterceptor(object : DxInteractionInterceptor {
            override val id = "double_tap_guard"
            override val slot = DxUiSlotId.CHAT_BUBBLE_SURFACE
            override val priority = 10
            override fun onIntercept(event: DxInteractionEvent): DxInteractionAction =
                if (event.type == DxInteractionType.DOUBLE_TAP) DxInteractionAction.CONSUMED else DxInteractionAction.PASS_THROUGH
        })
        assertEquals(
            DxInteractionAction.CONSUMED,
            DxHostBaseSdk.dispatchInteraction(DxInteractionEvent(DxUiSlotId.CHAT_BUBBLE_SURFACE, DxInteractionType.DOUBLE_TAP))
        )
        assertEquals(
            DxInteractionAction.PASS_THROUGH,
            DxHostBaseSdk.dispatchInteraction(DxInteractionEvent(DxUiSlotId.CHAT_BUBBLE_SURFACE, DxInteractionType.TAP))
        )

        val status = DxHostBaseSdk.getStatusSummary()
        assertTrue(status.contains("DX Base SDK v2"))
        assertTrue(status.contains("锚点 1"))
        val json = JSONObject(DxHostBaseSdk.dumpRegistryJson())
        assertEquals(2, json.getInt("sdkApiVersion"))
        assertTrue(json.getBoolean("anchorBridgeReady"))
        assertEquals(2, json.getJSONArray("slotRenderers").length())
    }

    @Test
    fun hostBaseSdkV2TracksIconHitsSemanticColorsDiagnosticsAndTakeoverModes() {
        DxHostBaseSdk.resetAllForTesting()

        assertEquals(2, DxHostBaseSdk.SDK_API_VERSION)
        assertEquals(11, DxHostBaseSdk.CANONICAL_ICON_KEYS.size)
        assertEquals(12, DxHostBaseSdk.EXTENDED_V2_ICON_KEYS.size)
        assertEquals(23, DxHostBaseSdk.ALL_CANONICAL_ICON_KEYS.size)
        assertTrue(DxHostBaseSdk.EXTENDED_V2_ICON_KEYS.contains("chat_input_voice"))
        assertTrue(DxHostBaseSdk.EXTENDED_V2_ICON_KEYS.contains("filter_unread"))

        DxHostBaseSdk.updateCapabilities(DxHostCapabilities(isDarkMode = true))
        assertTrue(DxHostBaseSdk.isEffectiveDarkMode())
        DxHostBaseSdk.updateEffectiveDarkMode(false)
        assertFalse(DxHostBaseSdk.isEffectiveDarkMode())
        DxHostBaseSdk.updateEffectiveDarkMode(true)
        assertTrue(DxHostBaseSdk.isEffectiveDarkMode())

        DxHostBaseSdk.recordWallpaperDiagnostics(1440, 3200, 1080, 2400)
        DxHostBaseSdk.recordBubbleDiagnostics("xxxhdpi(640dpi)", dualAppearance = true)
        DxHostBaseSdk.recordFontDiagnostics("MiSans-Regular", metricsCalibrated = true)

        val tmpDir = File(System.getProperty("java.io.tmpdir"), "dx_sdk_v2_icons_${System.nanoTime()}").apply { mkdirs() }
        try {
            val f1 = File(tmpDir, "chat_input_send.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val f2 = File(tmpDir, "filter_unread.png").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
            val fakeBitmap = Bitmap::class.java.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
            val provider = FileBackedIconPackProvider(
                id = "test_v2_icons",
                priority = 120,
                iconFiles = mapOf(
                    DxHostBaseSdk.ICON_CHAT_INPUT_SEND to f1.absolutePath,
                    DxHostBaseSdk.ICON_FILTER_UNREAD to f2.absolutePath
                ),
                customBitmapDecoder = { _, _, _ -> fakeBitmap }
            )
            DxHostBaseSdk.registerIconProvider(provider)

            assertNotNull(DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_CHAT_INPUT_SEND, 64, 0xFF00AAFF.toInt()))
            assertNotNull(DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_CHAT_INPUT_SEND, 64, null))
            assertNotNull(DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_FILTER_UNREAD, 48, 0xFFFFFFFF.toInt()))
            assertNull(DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_CHAT_CALL, 48, null))

            val hits = DxHostBaseSdk.getIconHitCounts()
            assertEquals(2, hits[DxHostBaseSdk.ICON_CHAT_INPUT_SEND])
            assertEquals(1, hits[DxHostBaseSdk.ICON_FILTER_UNREAD])
            assertNull(hits[DxHostBaseSdk.ICON_CHAT_CALL])

            DxHostBaseSdk.setActiveV2Takeover(
                packId = "aurora_v2",
                packName = "极光框架",
                packVersion = "2.0.0",
                takeoverMode = DxHostBaseSdk.TAKEOVER_SLOT,
                disabledSlots = setOf("home_banner", "home_dock"),
                darkOverrides = mapOf("surface_canvas" to 0xFF0D1117.toInt(), "accent_primary" to 0xFF38BDF8.toInt()),
                lightOverrides = mapOf("surface_canvas" to 0xFFF8FAFC.toInt(), "text_primary" to 0xFF0F172A.toInt()),
                sourceLabel = "module_v2"
            )
            assertTrue(DxHostBaseSdk.isV2ModulePackActive())
            assertEquals(DxHostBaseSdk.TAKEOVER_SLOT, DxHostBaseSdk.getActiveTakeoverMode())
            assertFalse(DxHostBaseSdk.isHeadlessTakeover())
            assertTrue(DxHostBaseSdk.isSlotDisabledByV2("home_banner"))
            assertTrue(DxHostBaseSdk.isSlotDisabledByV2("HOME_DOCK"))
            assertFalse(DxHostBaseSdk.isSlotDisabledByV2("moments_card"))
            assertEquals("aurora_v2", DxHostBaseSdk.getActiveV2Summary()?.packId)

            assertEquals(0xFF0D1117.toInt(), DxHostBaseSdk.resolveSemanticColor("surface_canvas", isDark = true))
            assertEquals(0xFFF8FAFC.toInt(), DxHostBaseSdk.resolveSemanticColor("surface_canvas", isDark = false))
            assertEquals(0xFF38BDF8.toInt(), DxHostBaseSdk.resolveSemanticColor("accent_primary", isDark = true))
            assertNull(DxHostBaseSdk.resolveSemanticColor("accent_primary", isDark = false))

            val report = DxHostBaseSdk.getAssetHitReportText()
            assertTrue(report.contains("已挂载 2 键 / 已命中渲染 2 键"))
            assertTrue(report.contains("1440×3200px"))
            assertTrue(report.contains("双外观"))
            assertTrue(report.contains("MiSans-Regular"))
            assertTrue(report.contains("极光框架"))

            val dump = JSONObject(DxHostBaseSdk.dumpRegistryJson())
            assertEquals(2, dump.getJSONArray("mountedIconKeys").length())
            assertEquals(2, dump.getJSONArray("hitIconKeys").length())
            assertEquals(2, dump.getJSONObject("hitIconCounts").getInt(DxHostBaseSdk.ICON_CHAT_INPUT_SEND))
            assertEquals(1440, dump.getJSONObject("wallpaperDiagnostics").getInt("decodedW"))
            assertTrue(dump.getJSONObject("bubbleDiagnostics").getBoolean("dualAppearance"))
            assertEquals("MiSans-Regular", dump.getJSONObject("fontDiagnostics").getString("fontLabel"))
            assertEquals(DxHostBaseSdk.TAKEOVER_SLOT, dump.getString("takeoverMode"))
            assertEquals(2, dump.getJSONArray("disabledSlots").length())
            assertEquals(4, dump.getInt("semanticOverrideCount"))

            DxHostBaseSdk.setActiveV2Takeover(
                packId = "headless_fw",
                packName = "Headless",
                packVersion = "2.1.0",
                takeoverMode = DxHostBaseSdk.TAKEOVER_HEADLESS,
                disabledSlots = emptySet(),
                darkOverrides = emptyMap(),
                lightOverrides = emptyMap()
            )
            assertTrue(DxHostBaseSdk.isHeadlessTakeover())
            assertTrue(DxHostBaseSdk.isSlotDisabledByV2("moments_card"))
            assertTrue(DxHostBaseSdk.isSlotDisabledByV2("home_banner"))

            DxHostBaseSdk.clearActiveV2Takeover()
            assertFalse(DxHostBaseSdk.isV2ModulePackActive())
            assertEquals(DxHostBaseSdk.TAKEOVER_NONE, DxHostBaseSdk.getActiveTakeoverMode())
            assertFalse(DxHostBaseSdk.isSlotDisabledByV2("home_banner"))
            assertNull(DxHostBaseSdk.resolveSemanticColor("surface_canvas", isDark = true))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun parsesEngineSchema2DualBubblesRedPacketTokensV2MountAndPriorityRule() {
        val tmpRoot = File(System.getProperty("java.io.tmpdir"), "dx_v2_mount_test_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            val manifestV2 = """
                {
                  "manifest": {
                    "id": "neon_v2_skin",
                    "name": "霓虹双外观 V2",
                    "author": "DX Lab",
                    "version": "2.0.1",
                    "engineSchema": 2,
                    "takeoverMode": "slot",
                    "disableBuiltinSlots": ["home_banner", "minus_one_drawer"]
                  },
                  "tokens": {
                    "appearanceMode": "dark",
                    "accentPreset": "dotline_blue",
                    "defaultChatTextColorSelfHex": "#F8FAFC",
                    "defaultChatTextColorOtherHex": "#E2E8F0",
                    "redPacketBgHex": "#C81E1E",
                    "redPacketOpenedBgHex": "#5B2121",
                    "redPacketBorderHex": "#F59E0B",
                    "redPacketWatermarkIconKey": "banner_bell",
                    "appMsgCardStyle": "frosted",
                    "darkOverrides": {
                      "surface_canvas": "#0B1020",
                      "surface_card": "#CC161E31"
                    },
                    "lightOverrides": {
                      "surface_canvas": "#F5F7FB"
                    }
                  }
                }
            """.trimIndent()

            val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02, 0x03, 0x04)
            val fakeBubble = ByteArray(48) { idx -> if (idx < fakePng.size) fakePng[idx] else 0x33 }
            val zipBytes = buildZipBytes(
                mapOf(
                    "manifest.json" to manifestV2.toByteArray(Charsets.UTF_8),
                    "assets/wallpaper.png" to fakePng,
                    "assets/bubbles/from_dark.9.png" to fakeBubble,
                    "assets/bubbles/from_light.9.png" to fakeBubble,
                    "assets/bubbles/to_dark.9.png" to fakeBubble,
                    "assets/bubbles/to_light.9.png" to fakeBubble,
                    "assets/icons/chat_input_voice.png" to fakePng,
                    "assets/icons/filter_unread.png" to fakePng,
                    "assets/icons/banner_bell.png" to fakePng
                )
            )
            val zipFile = File(tmpRoot, "neon_v2_skin.dxtheme").apply { writeBytes(zipBytes) }

            val parsed = DxThemePackEngine.parseFromFile(zipFile).getOrThrow()
            assertEquals(2, parsed.manifest.engineSchema)
            assertEquals(DxHostBaseSdk.TAKEOVER_SLOT, parsed.manifest.takeoverMode)
            assertEquals(setOf("home_banner", "minus_one_drawer"), parsed.manifest.disableBuiltinSlots)
            assertEquals("assets/bubbles/from_dark.9.png", parsed.assets.incomingBubble9PatchDark)
            assertEquals("assets/bubbles/from_light.9.png", parsed.assets.incomingBubble9PatchLight)
            assertEquals("assets/bubbles/to_dark.9.png", parsed.assets.outgoingBubble9PatchDark)
            assertEquals("assets/bubbles/to_light.9.png", parsed.assets.outgoingBubble9PatchLight)
            assertTrue(parsed.assets.iconOverrides.containsKey("chat_input_voice"))
            assertTrue(parsed.assets.iconOverrides.containsKey("filter_unread"))
            assertEquals("#C81E1E", parsed.tokens.redPacketBgHex)
            assertEquals("#5B2121", parsed.tokens.redPacketOpenedBgHex)
            assertEquals("#F59E0B", parsed.tokens.redPacketBorderHex)
            assertEquals("banner_bell", parsed.tokens.redPacketWatermarkIconKey)
            assertEquals("#F8FAFC", parsed.tokens.defaultChatTextColorSelfHex)
            assertEquals("#E2E8F0", parsed.tokens.defaultChatTextColorOtherHex)
            assertEquals(DxConfig.APP_MSG_CARD_FROSTED, parsed.tokens.appMsgCardStyle)

            assertTrue(
                DxThemePackEngine.parseFromJson(
                    """{"id":"bad_slot","name":"Bad","engineSchema":2,"disableBuiltinSlots":["unknown_slot_xyz"]}"""
                ).isFailure
            )

            val cfg = DxConfig(InMemoryConfigStore()).apply {
                setDotLineAccent(DxConfig.ACCENT_ROSE)
                setGlobalCardRadiusDp(15)
                setCustomWallpaperPath("/user/original_wp.jpg")
            }
            val v2Dir = File(tmpRoot, "v2_active")
            val mountRes = DxThemePackEngine.mountExternalV2ZipInternal(
                context = null,
                config = cfg,
                zipFile = zipFile,
                sourceLabel = "module_v2",
                mountBaseDirOverride = v2Dir
            )
            assertTrue(mountRes.ok)
            assertEquals("neon_v2_skin", mountRes.packId)
            assertEquals(DxHostBaseSdk.TAKEOVER_SLOT, mountRes.takeoverMode)
            assertTrue(DxHostBaseSdk.isV2ModulePackActive())
            assertTrue(DxHostBaseSdk.isSlotDisabledByV2("home_banner"))
            assertEquals(0xFF0B1020.toInt(), DxHostBaseSdk.resolveSemanticColor("surface_canvas", isDark = true))
            assertEquals(0xFFF5F7FB.toInt(), DxHostBaseSdk.resolveSemanticColor("surface_canvas", isDark = false))
            assertEquals("#C81E1E", cfg.getRedPacketBgHex())
            assertEquals("#5B2121", cfg.getRedPacketOpenedBgHex())
            assertEquals("#F59E0B", cfg.getRedPacketBorderHex())
            assertEquals("banner_bell", cfg.getRedPacketWatermarkIconKey())
            assertEquals(0xFFF8FAFC.toInt(), cfg.getThemeDefaultChatTextColorSelf())
            assertEquals(0xFFE2E8F0.toInt(), cfg.getThemeDefaultChatTextColorOther())
            assertEquals(DxConfig.APP_MSG_CARD_FROSTED, cfg.getAppMsgCardStyle())

            val mounted = DxHostBaseSdk.getMountedThemeAssets()!!
            assertTrue(mounted.hasDualAppearanceBubbles())
            assertTrue(File(mounted.incomingBubbleDarkPath!!).isFile)
            assertTrue(File(mounted.outgoingBubbleLightPath!!).isFile)

            val v1JsonFile = File(tmpRoot, "v1_pack.json").apply {
                writeText("""{"id":"v1_try","name":"V1 Try","engineSchema":1}""", Charsets.UTF_8)
            }
            assertTrue(DxThemePackEngine.importThemePack(v1JsonFile, cfg).isFailure)
            assertFalse(DxThemePackEngine.applyThemePack(DxThemePackEngine.findBuiltInPack(DxThemePackEngine.BUILTIN_MINIMAL_INK_ID)!!, cfg).success)

            DxThemePackEngine.clearExternalV2MountInternal(context = null, config = cfg)
            assertFalse(DxHostBaseSdk.isV2ModulePackActive())
            assertEquals(DxConfig.ACCENT_ROSE, cfg.getDotLineAccent())
            assertEquals(15, cfg.getGlobalCardRadiusDp())
            assertEquals("/user/original_wp.jpg", cfg.getCustomWallpaperPath())
            assertEquals(0, cfg.getThemeDefaultChatTextColorSelf())
            assertEquals(0, cfg.getThemeDefaultChatTextColorOther())
            assertEquals("", cfg.getRedPacketBgHex())
            assertEquals("", cfg.getRedPacketOpenedBgHex())
            assertEquals("", cfg.getRedPacketWatermarkIconKey())
            assertEquals(DxConfig.APP_MSG_CARD_NATIVE, cfg.getAppMsgCardStyle())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun bubbleThemeTextColorPriorityAndRedPacketTokensWorkCorrectly() {
        val cfg = DxConfig(InMemoryConfigStore())

        assertNull(BubbleThemeFeature.resolveEffectiveChatTextColor(cfg, isSend = true))
        assertNull(BubbleThemeFeature.resolveEffectiveChatTextColor(cfg, isSend = false))

        cfg.setThemeDefaultChatTextColorSelf(0xFF112233.toInt())
        cfg.setThemeDefaultChatTextColorOther(0xFF445566.toInt())
        assertEquals(0xFF112233.toInt(), BubbleThemeFeature.resolveEffectiveChatTextColor(cfg, isSend = true))
        assertEquals(0xFF445566.toInt(), BubbleThemeFeature.resolveEffectiveChatTextColor(cfg, isSend = false))

        cfg.setChatTextColorSelfEnabled(true)
        cfg.setChatTextColorSelf(0xFFAA11BB.toInt())
        assertEquals(0xFFAA11BB.toInt(), BubbleThemeFeature.resolveEffectiveChatTextColor(cfg, isSend = true))

        assertEquals(0xFF445566.toInt(), BubbleThemeFeature.resolveEffectiveChatTextColor(cfg, isSend = false))

        cfg.setRedPacketBgHex("#D92B2B")
        cfg.setRedPacketOpenedBgHex("#6B2D2D")
        cfg.setRedPacketBorderHex("#FBBF24")
        cfg.setRedPacketWatermarkIconKey("banner_bell")
        val tokens = BubbleThemeFeature.resolveRedPacketSkinTokens(cfg)
        assertTrue(tokens.hasAnyToken())
        assertEquals(0xFFD92B2B.toInt(), tokens.bgColor)
        assertEquals(0xFF6B2D2D.toInt(), tokens.openedBgColor)
        assertEquals(0xFFFBBF24.toInt(), tokens.borderColor)
        assertEquals("banner_bell", tokens.watermarkIconKey)
        assertTrue(BubbleThemeFeature.RED_PACKET_WATERMARK_MAX_ALPHA <= 42)

        assertTrue(BubbleThemeFeature.isDataDexRedPacketHolderHint("com.tencent.mm.ui.chatting.viewitems.e4"))
        assertTrue(BubbleThemeFeature.isDataDexRedPacketHolderHint("com.tencent.mm.ui.chatting.viewitems.i4"))
        assertTrue(BubbleThemeFeature.isDataDexRedPacketHolderHint("com.tencent.mm.ui.chatting.viewitems.kd"))
        assertTrue(BubbleThemeFeature.isDataDexRedPacketHolderHint("com.tencent.mm.ui.chatting.viewitems.md"))
        assertFalse(BubbleThemeFeature.isDataDexRedPacketHolderHint("com.tencent.mm.ui.chatting.viewitems.b0"))
    }

    @Test
    fun strictV1DownloadDx1ScanningIgnoresParentDownloadSiblingDx2AndNestedSubdirs() {
        assertEquals("/storage/emulated/0/Download/DX_1", DxThemePackEngine.V1_THEMES_DOWNLOAD_DIR)
        assertEquals("/sdcard/Download/DX_1", DxThemePackEngine.V1_THEMES_DISPLAY_PATH)

        assertTrue(DxThemePackEngine.isExactV1DownloadRelativePath("Download/DX_1/"))
        assertTrue(DxThemePackEngine.isExactV1DownloadRelativePath("Download/DX_1"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath("Download/"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath("Download"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath("Download/DX_2/"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath("Download/DX_2"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath("Download/DX_10/"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath("Download/DX_1/nested/"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath("Documents/DX_1/"))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath(""))
        assertFalse(DxThemePackEngine.isExactV1DownloadRelativePath(null))

        val tmpRoot = File(System.getProperty("java.io.tmpdir"), "dx_v1_strict_scan_${System.nanoTime()}").apply {
            mkdirs()
        }
        try {
            val downloadDir = File(tmpRoot, "Download").apply { mkdirs() }
            val dx1Dir = File(downloadDir, "DX_1").apply { mkdirs() }
            val dx1NestedDir = File(dx1Dir, "nested").apply { mkdirs() }
            val dx2Dir = File(downloadDir, "DX_2").apply { mkdirs() }
            val dx10Dir = File(downloadDir, "DX_10").apply { mkdirs() }
            val appThemesDir = File(tmpRoot, "app_themes").apply { mkdirs() }

            fun makeZipPack(id: String, name: String): ByteArray = buildZipBytes(
                mapOf("manifest.json" to """{"id":"$id","name":"$name","engineSchema":1}""".toByteArray(Charsets.UTF_8))
            )

            File(downloadDir, "parent_root.dxtheme").writeBytes(makeZipPack("parent_root", "Parent Root"))
            File(downloadDir, "parent_root.json").writeText("""{"id":"parent_json","name":"Parent JSON","engineSchema":1}""")
            File(dx2Dir, "v2_pack.dxtheme").writeBytes(makeZipPack("v2_sibling", "V2 Sibling"))
            File(dx10Dir, "prefix_collision.dxtheme").writeBytes(makeZipPack("dx10_pack", "DX10 Pack"))
            File(dx1NestedDir, "nested_sub.dxtheme").writeBytes(makeZipPack("nested_pack", "Nested Pack"))
            File(dx1Dir, "ignore_me.txt").writeText("plain note")
            File(dx1Dir, "ignore_me.dex").writeBytes(byteArrayOf(0x64, 0x65, 0x78))

            File(dx1Dir, "alpha_pack.dxtheme").writeBytes(makeZipPack("dx1_alpha", "DX1 Alpha"))
            File(dx1Dir, "beta_pack.zip").writeBytes(makeZipPack("dx1_beta", "DX1 Beta"))
            File(dx1Dir, "gamma_pack.json").writeText("""{"id":"dx1_gamma","name":"DX1 Gamma","engineSchema":1}""")

            File(appThemesDir, "app_unique.json").writeText("""{"id":"app_only","name":"App Only","engineSchema":1}""")
            File(appThemesDir, "dup_alpha.dxtheme").writeBytes(makeZipPack("dx1_alpha", "Dup Alpha"))

            val strictOnly = DxThemePackEngine.scanV1DownloadFolderEntriesForTesting(dx1Dir, fallbackDir = null)
            assertEquals(
                listOf("alpha_pack.dxtheme", "beta_pack.zip", "gamma_pack.json"),
                strictOnly.map { it.displayName }
            )
            assertTrue(strictOnly.all { it.sourceDirLabel == "DX_1" })
            assertTrue(strictOnly.none { it.displayName.contains("parent") || it.displayName.contains("v2") || it.displayName.contains("nested") })

            val withFallback = DxThemePackEngine.scanV1DownloadFolderEntriesForTesting(dx1Dir, fallbackDir = appThemesDir)
            assertEquals(5, withFallback.size)
            assertEquals(listOf("DX_1", "DX_1", "DX_1", "应用目录", "应用目录"), withFallback.map { it.sourceDirLabel })

            val parsedPacks = DxThemePackEngine.scanLocalThemePacksWithV1Dir(dir = appThemesDir, v1Dir = dx1Dir)
            val ids = parsedPacks.map { it.manifest.id }.toSet()
            assertEquals(setOf("app_only", "dx1_alpha", "dx1_beta", "dx1_gamma"), ids)
            assertEquals(4, parsedPacks.size)
            assertFalse(ids.contains("parent_root"))
            assertFalse(ids.contains("parent_json"))
            assertFalse(ids.contains("v2_sibling"))
            assertFalse(ids.contains("dx10_pack"))
            assertFalse(ids.contains("nested_pack"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }
}
