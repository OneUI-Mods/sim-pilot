package dev.simpilot

import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerSavingBinderTest {
    interface NoCaller {
        fun getAllowedNetworkTypesForReason(id: Int, reason: Int): Long

        fun setAllowedNetworkTypesForReason(id: Int, reason: Int, mask: Long): Boolean

        fun isInCall(): Boolean
    }

    interface WithPackage {
        fun getAllowedNetworkTypesForReason(id: Int, reason: Int, pkg: String?): Long

        fun setAllowedNetworkTypesForReason(id: Int, reason: Int, mask: Long, pkg: String?)

        fun isInCall(pkg: String?): Boolean
    }

    interface WithFeature {
        fun getAllowedNetworkTypesForReason(
            id: Int,
            reason: Int,
            pkg: String?,
            feature: String?,
        ): Long

        fun setAllowedNetworkTypesForReason(
            id: Int,
            reason: Int,
            mask: Long,
            pkg: String?,
            feature: String?,
        ): Boolean

        fun isInCall(pkg: String?, feature: String?): Boolean
    }

    private fun binder(
        type: Class<*>,
        uid: Int,
        call: (String, List<Any?>) -> Any?,
    ): PowerSavingBinder {
        val proxy =
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
                call(method.name, args?.toList().orEmpty())
            }
        return PowerSavingBinder(type, proxy, uid)
    }

    @Test
    fun allSignaturesUseOnlyPowerAndCheckCallsBeforeWriting() {
        for ((type, suffix) in
            listOf(
                NoCaller::class.java to emptyList<String?>(),
                WithPackage::class.java to listOf("com.android.shell"),
                WithFeature::class.java to listOf("com.android.shell", null),
            )) {
            val calls = mutableListOf<String>()
            val service =
                binder(type, 2000) { name, args ->
                    calls += name
                    when (name) {
                        "isInCall" -> {
                            assertEquals(suffix, args)
                            false
                        }
                        "setAllowedNetworkTypesForReason" -> {
                            assertEquals(listOf<Any>(7, 1, -1L) + suffix, args)
                            true
                        }
                        "getAllowedNetworkTypesForReason" -> {
                            assertEquals(listOf(7, 1) + suffix, args)
                            840583L
                        }
                        else -> error(name)
                    }
                }
            assertEquals(840583L, service.networkTypes(7, -1L, service::isInCall))
            assertEquals(
                listOf(
                    "isInCall",
                    "setAllowedNetworkTypesForReason",
                    "getAllowedNetworkTypesForReason",
                ),
                calls,
            )
        }
    }

    @Test
    fun rootRetriesOnlyTheDeniedOperationAndShellNeverChangesPackage() {
        for (uid in listOf(0, 2000)) {
            val packages = mutableListOf<Any?>()
            val phone =
                binder(WithFeature::class.java, uid) { name, args ->
                    assertEquals("getAllowedNetworkTypesForReason", name)
                    assertEquals(null, args.last())
                    packages += args[2]
                    if (args[2] != null) throw SecurityException()
                    -1L
                }
            fun read() = phone.networkTypes(7, null) { error("読み取り時の通話照会") }
            if (uid == 0) {
                assertEquals(-1L, read())
                assertEquals(listOf("com.android.shell", "android", null), packages)
            } else {
                assertThrows(SecurityException::class.java) { read() }
                assertEquals(listOf("com.android.shell"), packages)
            }
        }
    }

    @Test
    fun rootDoesNotRetryOtherFailuresOrCallsWithoutPackage() {
        var attempts = 0
        val telecom =
            binder(WithPackage::class.java, 0) { _, _ ->
                attempts++
                throw IllegalArgumentException()
            }
        assertThrows(IllegalArgumentException::class.java) { telecom.isInCall() }
        assertEquals(1, attempts)
        val phone =
            binder(NoCaller::class.java, 0) { _, _ ->
                attempts++
                throw SecurityException()
            }
        assertThrows(SecurityException::class.java) { phone.networkTypes(7, -1L) { false } }
        assertEquals(2, attempts)
    }

    @Test
    fun activeCallBlocksInitialWriteAndPackageRetry() {
        val attempts = mutableListOf<Any?>()
        val phone =
            binder(WithPackage::class.java, 0) { name, args ->
                assertEquals("setAllowedNetworkTypesForReason", name)
                attempts += args.last()
                throw SecurityException()
            }
        assertThrows(IllegalStateException::class.java) { phone.networkTypes(7, 1L) { true } }
        assertTrue(attempts.isEmpty())
        assertThrows(IllegalStateException::class.java) {
            phone.networkTypes(7, 1L) { attempts.isNotEmpty() }
        }
        assertEquals(listOf("com.android.shell"), attempts)
    }
}
