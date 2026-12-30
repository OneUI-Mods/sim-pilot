package dev.simpilot

import android.telephony.ServiceState
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerSavingBinderTest {
    interface NoCaller {
        fun getServiceStateForSubscriber(id: Int): ServiceState?

        fun getAllowedNetworkTypesForReason(id: Int, reason: Int): Long

        fun setAllowedNetworkTypesForReason(id: Int, reason: Int, mask: Long): Boolean

        fun isInCall(): Boolean
    }

    interface WithPackage {
        fun getServiceStateForSubscriber(id: Int, pkg: String?): ServiceState?

        fun getAllowedNetworkTypesForReason(id: Int, reason: Int, pkg: String?): Long

        fun setAllowedNetworkTypesForReason(id: Int, reason: Int, mask: Long, pkg: String?)

        fun isInCall(pkg: String?): Boolean
    }

    interface WithFeature {
        fun getServiceStateForSubscriber(id: Int, pkg: String?, feature: String?): ServiceState?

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

    interface WithLocationAndPackage {
        fun getServiceStateForSubscriber(
            id: Int,
            renounceFineLocationAccess: Boolean,
            renounceCoarseLocationAccess: Boolean,
            pkg: String?,
        ): ServiceState?
    }

    interface WithLocationAndFeature {
        fun getServiceStateForSubscriber(
            id: Int,
            renounceFineLocationAccess: Boolean,
            renounceCoarseLocationAccess: Boolean,
            pkg: String?,
            feature: String?,
        ): ServiceState?
    }

    interface AllServiceStateSignatures :
        WithLocationAndFeature, WithLocationAndPackage, WithFeature, WithPackage, NoCaller

    interface Subscriptions {
        fun getSlotIndex(subId: Int): Int
    }

    interface WithSlot : AllServiceStateSignatures {
        fun getServiceStateForSlot(
            slotIndex: Int,
            renounceFine: Boolean,
            renounceCoarse: Boolean,
            pkg: String?,
            feature: String?,
        ): ServiceState?
    }

    @Test
    fun slotTakesPriorityAndRetriesRootPackages() {
        val subscriptions =
            binder(Subscriptions::class.java, 0) { name, args ->
                assertEquals("getSlotIndex", name)
                assertEquals(listOf(42), args)
                1
            }
        val packages = mutableListOf<Any?>()
        val phone =
            binder(WithSlot::class.java, 0) { name, args ->
                assertEquals("getServiceStateForSlot", name)
                assertEquals(listOf(1, false, false, args[3], null), args)
                packages += args[3]
                if (args[3] != null) throw SecurityException()
                null
            }
        assertEquals(
            null,
            phone.serviceStateForSubscriber(42) { subscriptions.slotIndex(it) ?: error("解決失敗") },
        )
        assertEquals(listOf("com.android.shell", "android", null), packages)
    }

    @Test
    fun invalidSlotSkipsBothGetters() {
        val phone = binder(WithSlot::class.java, 2000) { _, _ -> error("無効なスロット") }
        assertEquals(null, phone.serviceStateForSubscriber(42) { phone.slotIndex(it) ?: -1 })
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
    fun emptyAndInvalidSubscriptionsDoNotBindTheShellService() {
        assertEquals(emptyMap<Int, String>(), ShizukuBridge.servingCells(emptyList()).getOrThrow())
        assertTrue(
            ShizukuBridge.servingCells(listOf(4, -1)).exceptionOrNull() is IllegalArgumentException,
        )
    }

    @Test
    fun serviceStatePrefersFullSignatureAndNeverRenouncesLocation() {
        val shell = "com.android.shell"
        for ((type, expected) in
            listOf(
                AllServiceStateSignatures::class.java to listOf(4, false, false, shell, null),
                WithLocationAndFeature::class.java to listOf(4, false, false, shell, null),
                WithLocationAndPackage::class.java to listOf(4, false, false, shell),
                WithFeature::class.java to listOf(4, shell, null),
                WithPackage::class.java to listOf(4, shell),
                NoCaller::class.java to listOf(4),
            )) {
            val calls = mutableListOf<List<Any?>>()
            val phone =
                binder(type, 2000) { name, args ->
                    assertEquals("getServiceStateForSubscriber", name)
                    calls += args
                    null
                }
            assertEquals(null, phone.serviceStateForSubscriber(4) { error("スロット解決は不要") })
            assertEquals(listOf(expected), calls)
        }
    }

    @Test
    fun serviceStateRetriesPackagesOnlyForRootOnSecurityException() {
        for (uid in listOf(0, 2000)) {
            val packages = mutableListOf<Any?>()
            val phone =
                binder(AllServiceStateSignatures::class.java, uid) { name, args ->
                    assertEquals("getServiceStateForSubscriber", name)
                    assertEquals(listOf(5, false, false, args[3], null), args)
                    packages += args[3]
                    if (args[3] != null) throw SecurityException()
                    null
                }
            if (uid == 0) {
                assertEquals(null, phone.serviceStateForSubscriber(5) { error("スロット解決は不要") })
                assertEquals(listOf("com.android.shell", "android", null), packages)
            } else {
                assertThrows(SecurityException::class.java) {
                    phone.serviceStateForSubscriber(5) { error("スロット解決は不要") }
                }
                assertEquals(listOf("com.android.shell"), packages)
            }
        }
    }

    @Test
    fun serviceStateDoesNotRetryOtherErrorsOrPackageFreeCalls() {
        var attempts = 0
        val phone =
            binder(AllServiceStateSignatures::class.java, 0) { _, _ ->
                attempts++
                throw IllegalArgumentException()
            }
        assertThrows(IllegalArgumentException::class.java) {
            phone.serviceStateForSubscriber(4) { error("スロット解決は不要") }
        }
        assertEquals(1, attempts)
        val noCaller =
            binder(NoCaller::class.java, 0) { _, _ ->
                attempts++
                throw SecurityException()
            }
        assertThrows(SecurityException::class.java) {
            noCaller.serviceStateForSubscriber(4) { error("スロット解決は不要") }
        }
        assertEquals(2, attempts)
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
