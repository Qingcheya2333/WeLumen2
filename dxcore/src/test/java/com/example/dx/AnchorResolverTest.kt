package com.example.dx

import com.example.dx.anchor.AnchorResolver
import com.example.dx.anchor.AnchorShape
import com.example.dx.anchor.AnchorSpec
import com.example.dx.anchor.AnchorStatus
import com.example.dx.anchor.AnchorTableParser
import com.example.dx.anchor.AnchorVariant
import com.example.dx.anchor.NonHookableFilter
import com.example.dx.anchor.ResolutionTier
import com.example.dx.anchor.ShapeCandidate
import com.example.dx.anchor.ShapeSearcher
import com.example.dx.anchor.TagIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AnchorResolverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    class SampleHostStorage {
        fun dd(msg: String) = Unit
        fun helper(a: Int): Boolean = a > 0
        fun anotherHelper(a: Int): Boolean = a < 0
    }

    abstract class SampleAbstractHost {
        abstract fun doWork(x: Int)
    }

    class SampleNonHookableHost {
        fun ping() = Unit
    }

    @Test
    fun `tier1 static exact match resolves to RESOLVED`() {
        val spec = AnchorSpec(
            id = "test.exact",
            feature = "anti_revoke",
            cls = SampleHostStorage::class.java.name,
            method = "dd",
            desc = "(Ljava/lang/String;)V"
        )
        val resolver = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            retryAttempts = 1,
            retryDelayMs = 0L
        )
        val res = resolver.resolve(spec)
        assertEquals(AnchorStatus.RESOLVED, res.status)
        assertEquals(ResolutionTier.STATIC, res.tier)
        assertNotNull(res.executable)
        assertEquals("dd", res.resolvedMethod)
        assertEquals("(Ljava/lang/String;)V", res.resolvedDesc)
    }

    @Test
    fun `tier1 wrong descriptor refuses fuzzy match and returns MISSING when no fallback`() {
        val spec = AnchorSpec(
            id = "test.bad-desc",
            feature = "anti_revoke",
            cls = SampleHostStorage::class.java.name,
            method = "dd",
            desc = "(I)V"
        )
        val resolver = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            retryAttempts = 1,
            retryDelayMs = 0L
        )
        val res = resolver.resolve(spec)
        assertEquals(AnchorStatus.MISSING, res.status)
        assertNull(res.executable)
    }

    @Test
    fun `tier2 TAG reverse lookup uniquely resolves renamed class as RESOLVED_DEGRADED`() {
        val spec = AnchorSpec(
            id = "test.tag-fallback",
            feature = "anti_revoke",
            cls = "com.example.nonexistent.OldClassName",
            method = "oldMethod",
            desc = "(Ljava/lang/String;)V",
            tags = listOf("MicroMsg.SampleStorage"),
            shapes = listOf(AnchorShape(params = 1, paramTypes = listOf("Ljava/lang/String;"), ret = "V"))
        )
        val tagIndex = TagIndex(
            schema = 1,
            hostVersionCode = 3220L,
            tags = mapOf("MicroMsg.SampleStorage" to listOf(SampleHostStorage::class.java.name))
        )
        val cacheFile = File(tmp.root, "cache.json")
        val resolver = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            tagIndex = tagIndex,
            retryAttempts = 1,
            retryDelayMs = 0L,
            cacheFile = cacheFile,
            cacheFingerprint = "fp-1"
        )
        val res = resolver.resolveAll(listOf(spec)).single()
        assertEquals(AnchorStatus.RESOLVED_DEGRADED, res.status)
        assertEquals(ResolutionTier.TAG_INDEX, res.tier)
        assertEquals("dd", res.resolvedMethod)
        assertNotNull(res.executable)

        val resolver2 = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            tagIndex = TagIndex.EMPTY,
            retryAttempts = 1,
            retryDelayMs = 0L,
            cacheFile = cacheFile,
            cacheFingerprint = "fp-1"
        )
        val cachedRes = resolver2.resolve(spec)
        assertEquals(AnchorStatus.RESOLVED_DEGRADED, cachedRes.status)
        assertEquals("dd", cachedRes.resolvedMethod)
    }

    @Test
    fun `tier2 multiple shape matches return AMBIGUOUS and refuse to hook`() {
        val spec = AnchorSpec(
            id = "test.ambiguous",
            feature = "ringtone_mute",
            cls = "com.example.nonexistent.OldRing",
            method = "old",
            desc = "(I)Z",
            tags = listOf("MicroMsg.SampleStorage"),
            shapes = listOf(AnchorShape(params = 1, paramTypes = listOf("I"), ret = "Z"))
        )
        val tagIndex = TagIndex(
            schema = 1,
            hostVersionCode = 3220L,
            tags = mapOf("MicroMsg.SampleStorage" to listOf(SampleHostStorage::class.java.name))
        )
        val resolver = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            tagIndex = tagIndex,
            retryAttempts = 1,
            retryDelayMs = 0L
        )
        val res = resolver.resolve(spec)
        assertEquals(AnchorStatus.AMBIGUOUS, res.status)
        assertEquals(2, res.candidates.size)
        assertNull(res.executable)
    }

    @Test
    fun `tier3 DexKit searcher disambiguates ambiguous Tier 2 candidates to RESOLVED_DEGRADED`() {
        val spec = AnchorSpec(
            id = "test.dexkit-narrow",
            feature = "ringtone_mute",
            cls = "com.example.nonexistent.OldRing",
            method = "old",
            desc = "(I)Z",
            tags = listOf("MicroMsg.SampleStorage"),
            shapes = listOf(
                AnchorShape(
                    params = 1,
                    paramTypes = listOf("I"),
                    ret = "Z",
                    strings = listOf("unique-ringtone-string")
                )
            )
        )
        val tagIndex = TagIndex(
            schema = 1,
            hostVersionCode = 3220L,
            tags = mapOf("MicroMsg.SampleStorage" to listOf(SampleHostStorage::class.java.name))
        )
        val fakeDexKit = object : ShapeSearcher {
            override fun search(spec: AnchorSpec, restrictToClasses: Set<String>): List<ShapeCandidate> {
                return listOf(
                    ShapeCandidate(SampleHostStorage::class.java.name, "helper", "(I)Z")
                )
            }

            override fun close() = Unit
        }
        val resolver = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            tagIndex = tagIndex,
            shapeSearcher = fakeDexKit,
            retryAttempts = 1,
            retryDelayMs = 0L
        )
        val res = resolver.resolve(spec)
        assertEquals(AnchorStatus.RESOLVED_DEGRADED, res.status)
        assertEquals(ResolutionTier.DEXKIT_SHAPE, res.tier)
        assertEquals("helper", res.resolvedMethod)
        assertNotNull(res.executable)
    }

    @Test
    fun `nonhookable class and abstract method return SKIPPED`() {
        val nhFilter = NonHookableFilter.fromClassNames(listOf(SampleNonHookableHost::class.java.name))
        val resolver = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            nonHookableFilter = nhFilter,
            retryAttempts = 1,
            retryDelayMs = 0L
        )

        val nhSpec = AnchorSpec(
            id = "test.nh",
            feature = "test",
            cls = SampleNonHookableHost::class.java.name,
            method = "ping",
            desc = "()V"
        )
        val nhRes = resolver.resolve(nhSpec)
        assertEquals(AnchorStatus.SKIPPED, nhRes.status)
        assertNull(nhRes.executable)

        val absSpec = AnchorSpec(
            id = "test.abs",
            feature = "test",
            cls = SampleAbstractHost::class.java.name,
            method = "doWork",
            desc = "(I)V"
        )
        val absRes = resolver.resolve(absSpec)
        assertEquals(AnchorStatus.SKIPPED, absRes.status)
        assertNull(absRes.executable)
    }

    @Test
    fun `cross-version variants select exact hostVersionCode and skip obfuscated fallback on unknown version`() {
        val json = """
            {
              "schema": 2,
              "host": {"pkg": "com.tencent.mm", "versionName": "8.0.79-8.0.81", "versionCode": 3240},
              "anchors": [
                {
                  "id": "test.cross",
                  "feature": "anti_revoke",
                  "cls": "w41.u",
                  "method": "c",
                  "desc": "(Ljava/lang/String;)V",
                  "variants": {
                    "3200": {"cls": "${SampleHostStorage::class.java.name}", "method": "dd", "desc": "(Ljava/lang/String;)V"},
                    "3240": {"cls": "${SampleHostStorage::class.java.name}", "method": "helper", "desc": "(I)Z"}
                  }
                }
              ]
            }
        """.trimIndent()
        val table = AnchorTableParser.parseTargets(json)
        val spec = table.anchors.single()
        assertEquals(2, spec.variants.size)

        val r79 = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            retryAttempts = 1,
            retryDelayMs = 0L,
            hostVersionCode = 3200L
        ).resolve(spec)
        assertEquals(AnchorStatus.RESOLVED, r79.status)
        assertEquals(ResolutionTier.STATIC, r79.tier)
        assertEquals("dd", r79.resolvedMethod)

        val r81 = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            retryAttempts = 1,
            retryDelayMs = 0L,
            hostVersionCode = 3240L
        ).resolve(spec)
        assertEquals(AnchorStatus.RESOLVED, r81.status)
        assertEquals(ResolutionTier.STATIC, r81.tier)
        assertEquals("helper", r81.resolvedMethod)

        val rUnknown = AnchorResolver(
            classLoader = javaClass.classLoader!!,
            retryAttempts = 1,
            retryDelayMs = 0L,
            hostVersionCode = 3260L
        ).resolve(spec)
        assertEquals(AnchorStatus.MISSING, rUnknown.status)
    }
}
