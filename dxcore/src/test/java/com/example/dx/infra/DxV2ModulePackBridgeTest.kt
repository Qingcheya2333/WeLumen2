package com.example.dx.infra

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DxV2ModulePackBridgeTest {

    @Test
    fun bootStrikeIncrementsWithinWindowAndTripsAtTwo() {
        val dir = Files.createTempDirectory("dx_v2_guard_test").toFile()
        try {
            val guardFile = File(dir, "v2_boot_guard.json")
            val t0 = 1_700_000_000_000L

            assertEquals(0, DxV2ModulePackBridge.evaluateNextBootStrike(guardFile, "pack_a", "sha_a", t0))

            guardFile.writeText(
                JSONObject()
                    .put("booting", true)
                    .put("strikes", 0)
                    .put("packId", "pack_a")
                    .put("sha256", "sha_a")
                    .put("ts", t0)
                    .toString(),
                Charsets.UTF_8
            )

            assertEquals(1, DxV2ModulePackBridge.evaluateNextBootStrike(guardFile, "pack_a", "sha_a", t0 + 15_000L))

            guardFile.writeText(
                JSONObject()
                    .put("booting", true)
                    .put("strikes", 1)
                    .put("packId", "pack_a")
                    .put("sha256", "sha_a")
                    .put("ts", t0 + 15_000L)
                    .toString(),
                Charsets.UTF_8
            )

            assertEquals(2, DxV2ModulePackBridge.evaluateNextBootStrike(guardFile, "pack_a", "sha_a", t0 + 30_000L))

            assertEquals(0, DxV2ModulePackBridge.evaluateNextBootStrike(guardFile, "pack_a", "sha_b_fixed", t0 + 35_000L))

            assertEquals(0, DxV2ModulePackBridge.evaluateNextBootStrike(guardFile, "pack_a", "sha_a", t0 + 200_000L))

            guardFile.writeText(
                JSONObject()
                    .put("booting", false)
                    .put("strikes", 0)
                    .put("packId", "pack_a")
                    .put("sha256", "sha_a")
                    .put("ts", t0 + 40_000L)
                    .toString(),
                Charsets.UTF_8
            )
            assertEquals(0, DxV2ModulePackBridge.evaluateNextBootStrike(guardFile, "pack_a", "sha_a", t0 + 45_000L))
        } finally {
            dir.deleteRecursively()
        }
    }
}
