package dev.simpilot

internal data class BackendResolution(
    val id: String,
    val transactions: Map<String, Int>,
    val runtimeTransactions: Map<String, Int>,
    val samsungFallbackEligible: Boolean,
)

internal object SwitchBackendResolver {
    private val roles =
        mapOf(
            "data" to "setDefaultDataSubId",
            "voice" to "setDefaultVoiceSubId",
            "sms" to "setDefaultSmsSubId",
        )

    private val samsungFallback =
        mapOf(
            "data" to 31,
            "voice" to 34,
            "sms" to 37,
        )

    fun resolve(
        manufacturer: String,
        sdkInt: Int,
        transactionFromField: (String) -> Int?,
        transactionFromName: (String) -> Int?,
    ): BackendResolution {
        // 全端末で役割ごとに TRANSACTION_* を優先し、取得できない場合だけメソッド名から逆引きする。
        val runtime = buildMap {
            for ((role, method) in roles) {
                val code =
                    transactionFromField(method)?.takeIf { it > 0 }
                        ?: transactionFromName(method)?.takeIf { it > 0 }
                if (code != null) put(role, code)
            }
        }
        val samsungFallbackEligible =
            manufacturer.equals("samsung", ignoreCase = true) && sdkInt >= 36
        if (!samsungFallbackEligible) {
            val id = if (runtime.isEmpty()) "unsupported" else "runtime_isub"
            return BackendResolution(id, runtime, runtime, samsungFallbackEligible = false)
        }
        if (runtime.size == roles.size) {
            return BackendResolution(
                "samsung_dynamic_verified",
                runtime,
                runtime,
                samsungFallbackEligible = true,
            )
        }

        // 実行時に解決した番号で上書きし、未解決の役割だけを補完する。
        val id = if (runtime.isEmpty()) "samsung_fallback" else "samsung_dynamic_hybrid"
        return BackendResolution(
            id,
            samsungFallback + runtime,
            runtime,
            samsungFallbackEligible = true,
        )
    }
}
