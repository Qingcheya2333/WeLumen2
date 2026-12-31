package com.example.dx.infra

import com.example.dx.DxRuntimeBootstrap
import com.example.dx.anchor.DexProfileStore
import com.example.dx.anchor.HostApkFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Executable
import java.util.concurrent.atomic.AtomicInteger

class DxHookLifecycleAndTinkerTest {

    private class FakeBackend : DxHookBackend {
        override val backendName: String = "TestFake"
        val unhookedIds = ArrayList<String>()

        override fun hook(
            executable: Executable,
            hookId: String,
            priority: Int,
            callback: DxHookCallback
        ): DxHookHandle = object : DxHookHandle {
            override val id: String = hookId
            override fun unhook() {
                unhookedIds.add(hookId)
            }
        }
    }

    @Suppress("unused")
    private fun dummyTarget() {}

    @Test
    fun ownerResetCallbackRunsOnUnhookOwnerAndUnhookAllRespectingExclusions() {
        val backend = FakeBackend()
        val hooker = DxHooker(backend)
        val method = javaClass.getDeclaredMethod("dummyTarget")

        val globalBgResets = AtomicInteger(0)
        val hubResets = AtomicInteger(0)
        val infraResets = AtomicInteger(0)

        hooker.registerOwnerResetCallback("global_bg") { globalBgResets.incrementAndGet() }
        hooker.registerOwnerResetCallback("infra_lifecycle_hub") { hubResets.incrementAndGet() }
        hooker.registerOwnerResetCallback("infra_font_manager") { infraResets.incrementAndGet() }

        hooker.hook("global_bg", "dx.test.gb.1", method) { it.proceed() }
        hooker.hook("infra_lifecycle_hub", "dx.test.hub.1", method) { it.proceed() }
        hooker.hook("infra_font_manager", "dx.test.font.1", method) { it.proceed() }

        assertEquals(1, hooker.unhookOwner("global_bg"))
        assertEquals(1, globalBgResets.get())
        assertEquals(0, hubResets.get())
        assertEquals(0, infraResets.get())

        hooker.registerOwnerResetCallback("global_bg") { globalBgResets.incrementAndGet() }
        hooker.hook("global_bg", "dx.test.gb.2", method) { it.proceed() }

        val removed = hooker.unhookAll(excludeOwners = setOf("infra_lifecycle_hub"))
        assertEquals(2, removed)
        assertEquals(2, globalBgResets.get())
        assertEquals(1, infraResets.get())
        assertEquals(0, hubResets.get())
        assertEquals(1, hooker.activeHookCount("infra_lifecycle_hub"))

        assertEquals(1, hooker.unhookAll())
        assertEquals(1, hubResets.get())
        assertEquals(0, hooker.totalActiveHooks())
    }

    @Test
    fun extractTinkerPatchTagAndProfileKeyIsolatePatchedWeChat() {
        val fakeTinkerLoader = object : ClassLoader(javaClass.classLoader) {
            override fun toString(): String =
                "dalvik.system.DelegateLastClassLoader[DexPathList[[zip file \"/data/user/0/com.tencent.mm/tinker/patch-a2156ece/dex/tinker_classN.apk\"]]]"
        }
        val fakeBaseLoader = object : ClassLoader(javaClass.classLoader) {
            override fun toString(): String =
                "dalvik.system.PathClassLoader[DexPathList[[zip file \"/data/app/com.tencent.mm/base.apk\"]]]"
        }

        assertEquals("a2156ece", DexProfileStore.extractTinkerPatchTag(fakeTinkerLoader))
        assertEquals("", DexProfileStore.extractTinkerPatchTag(fakeBaseLoader))

        val baseFp = HostApkFingerprint("8.0.81", 3240L, 123456L, "2a7296b2", "")
        val patchedFp = HostApkFingerprint("8.0.81", 3240L, 123456L, "2a7296b2", "a2156ece")
        assertNotEquals(baseFp.profileKey, patchedFp.profileKey)
        assertTrue(patchedFp.shortLabel().contains("[tinker:a2156ece]"))
        assertFalse(baseFp.shortLabel().contains("tinker"))
    }

    @Test
    fun resolveLiveHostClassLoaderPrefersTinkerDelegateLastClassLoader() {
        val bootstrap = DxRuntimeBootstrap()
        val preAttach = object : ClassLoader(javaClass.classLoader) {
            override fun toString(): String =
                "dalvik.system.PathClassLoader[DexPathList[[zip file \"/data/app/com.tencent.mm/base.apk\"]]]"
        }
        val tinkerLoader = object : ClassLoader(preAttach) {
            override fun toString(): String =
                "dalvik.system.DelegateLastClassLoader[DexPathList[[zip file \"/data/user/0/com.tencent.mm/tinker/patch-a2156ece/dex/tinker_classN.apk\"]]]"
        }
        val prevCtxLoader = Thread.currentThread().contextClassLoader
        try {
            Thread.currentThread().contextClassLoader = tinkerLoader
            val resolved = bootstrap.resolveLiveHostClassLoader(null, null, preAttach)
            assertSame(tinkerLoader, resolved)
        } finally {
            Thread.currentThread().contextClassLoader = prevCtxLoader
        }
    }

    @Test
    fun coldStartAnchorResolverRespectsTier2BudgetWithoutBlocking() {
        val fakeTags = mapOf(
            "MicroMsg.BroadTag" to (1..80).map { "com.nonexistent.fake.Candidate$it" }
        )
        val spec = com.example.dx.anchor.AnchorSpec(
            id = "test.budget-anchor",
            feature = "anti_revoke",
            cls = "com.nonexistent.fake.StaticMiss",
            method = "foo",
            desc = "()V",
            tags = listOf("MicroMsg.BroadTag"),
            shapes = listOf(com.example.dx.anchor.AnchorShape(params = 0, ret = "V")),
            required = false
        )
        val resolver = com.example.dx.anchor.AnchorResolver(
            classLoader = javaClass.classLoader!!,
            tagIndex = com.example.dx.anchor.TagIndex(1, 3240L, fakeTags),
            nonHookableFilter = com.example.dx.anchor.NonHookableFilter.EMPTY,
            shapeSearcher = com.example.dx.anchor.NoOpShapeSearcher,
            retryAttempts = 1,
            retryDelayMs = 0L
        )
        val startMs = System.currentTimeMillis()
        val results = resolver.resolveAll(listOf(spec), forceRefresh = true, allowDexKitFallback = false)
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals(1, results.size)
        assertEquals(com.example.dx.anchor.AnchorStatus.MISSING, results[0].status)
        assertTrue("Expected cold-start budget deferral message, got: ${results[0].reason}", results[0].reason.contains("冷启动预算"))
        assertTrue("Cold-start resolveAll took too long: ${elapsedMs}ms", elapsedMs < 1000L)
    }

    @Test
    fun moduleVersionMatchesCurrentRelease() {
        assertEquals("1.0.5", DxConstants.MODULE_VERSION)
    }
}
