package dev.simpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchBackendResolverTest {
    private val fields =
        mapOf("setDefaultDataSubId" to 41, "setDefaultVoiceSubId" to 44, "setDefaultSmsSubId" to 47)
    private val dynamic = mapOf("data" to 41, "voice" to 44, "sms" to 47)
    private val fallback = mapOf("data" to 31, "voice" to 34, "sms" to 37)

    private fun resolve(
        manufacturer: String,
        sdkInt: Int,
        fieldCodes: Map<String, Int> = emptyMap(),
        nameCodes: Map<String, Int> = emptyMap(),
    ): BackendResolution =
        SwitchBackendResolver.resolve(manufacturer, sdkInt, fieldCodes::get, nameCodes::get)

    @Test
    fun nonSamsungDeviceUsesOnlyRuntimeTransactions() {
        val result = resolve("Google", 36, fieldCodes = fields)

        assertEquals("runtime_isub", result.id)
        assertEquals(dynamic, result.transactions)
        assertEquals(dynamic, result.runtimeTransactions)
        assertFalse(result.samsungFallbackEligible)
    }

    @Test
    fun nonSamsungDeviceWithoutRuntimeMetadataIsSafelyUnsupported() {
        val result = resolve("Google", 37)

        assertEquals("unsupported", result.id)
        assertTrue(result.transactions.isEmpty())
        assertFalse(result.samsungFallbackEligible)
    }

    @Test
    fun nonSamsungDeviceKeepsOnlyRolesResolvedByName() {
        val result = resolve("Xiaomi", 37, nameCodes = mapOf("setDefaultVoiceSubId" to 54))

        assertEquals("runtime_isub", result.id)
        assertEquals(mapOf("voice" to 54), result.transactions)
        assertEquals(result.transactions, result.runtimeTransactions)
    }

    // 機種や SoC は判定に使わず、各端末で想定するメーカー名、SDK、実行時の解決結果だけを渡す。
    @Test
    fun exynos2600GalaxyPrefersRuntimeFieldsAndSkipsNameLookup() {
        val result =
            SwitchBackendResolver.resolve("samsung", 37, fields::get) {
                error("解決済みのメソッドを逆引きしました: $it")
            }

        assertEquals("samsung_dynamic_verified", result.id)
        assertEquals(dynamic, result.transactions)
        assertEquals(dynamic, result.runtimeTransactions)
        assertTrue(result.samsungFallbackEligible)
    }

    @Test
    fun galaxyS24UsesFallbackOnlyAfterBothRuntimeLookupsFailForARole() {
        val result =
            resolve(
                "Samsung",
                36,
                fieldCodes = mapOf("setDefaultDataSubId" to 41, "setDefaultVoiceSubId" to 0),
                nameCodes = mapOf("setDefaultDataSubId" to 51, "setDefaultVoiceSubId" to 54),
            )

        assertEquals("samsung_dynamic_hybrid", result.id)
        assertEquals(mapOf("data" to 41, "voice" to 54, "sms" to 37), result.transactions)
        assertEquals(mapOf("data" to 41, "voice" to 54), result.runtimeTransactions)
        assertTrue(result.samsungFallbackEligible)
    }

    @Test
    fun galaxyA55WithoutRuntimeMetadataUsesSamsungFallbackFromSdk36() {
        for (sdkInt in listOf(36, 37)) {
            val result = resolve("SAMSUNG", sdkInt)

            assertEquals("samsung_fallback", result.id)
            assertEquals(fallback, result.transactions)
            assertTrue(result.runtimeTransactions.isEmpty())
            assertTrue(result.samsungFallbackEligible)
        }
    }

    @Test
    fun samsungNameLookupCanResolveAllRolesWithoutFallback() {
        val result = resolve("samsung", 36, nameCodes = fields)

        assertEquals("samsung_dynamic_verified", result.id)
        assertEquals(dynamic, result.transactions)
        assertEquals(dynamic, result.runtimeTransactions)
    }

    @Test
    fun samsungBelowSdk36KeepsOnlyRuntimeRoles() {
        val result = resolve("samsung", 35, fieldCodes = mapOf("setDefaultSmsSubId" to 47))

        assertEquals("runtime_isub", result.id)
        assertEquals(mapOf("sms" to 47), result.transactions)
        assertFalse(result.samsungFallbackEligible)
    }

    @Test
    fun samsungBelowSdk36WithoutRuntimeMetadataIsUnsupported() {
        val result = resolve("samsung", 35)

        assertEquals("unsupported", result.id)
        assertTrue(result.transactions.isEmpty())
        assertFalse(result.samsungFallbackEligible)
    }
}
