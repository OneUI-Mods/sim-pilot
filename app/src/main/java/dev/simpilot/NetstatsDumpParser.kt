package dev.simpilot

internal object NetstatsDumpParser {
    private val bucket = Regex("""st=(\d+) rb=(\d+) rp=\d+ tb=(\d+)""")
    private val allUids = Regex("""\buid=-1\b""")

    private class Section {
        var hasMatchingIdentity = false
        var bytes = 0L
    }

    fun parseMobileUsageBytes(
        dumpOutput: String,
        subId: Int,
        startTimeMs: Long,
        endTimeMs: Long,
    ): Long? {
        val subscription = Regex("""\bsubId=$subId\b""")
        val firstBucket = startTimeMs / 3_600_000L * 3_600L
        val endSeconds = (endTimeMs + 999L) / 1_000L
        val dev = Section()
        val xt = Section()
        var section: Section? = null
        var matchingIdentity = false
        for (rawLine in dumpOutput.lineSequence()) {
            val line = rawLine.trimStart()
            val header =
                when {
                    line.startsWith("UID stats:") || line.startsWith("UID tag stats:") -> break
                    line.startsWith("Dev stats:") -> dev
                    line.startsWith("Xt stats:") -> xt
                    else -> null
                }
            if (header != null) {
                section = header
                matchingIdentity = false
                continue
            }
            val current = section ?: continue
            if (line.startsWith("ident=")) {
                matchingIdentity =
                    (line.contains("type=0,") || line.contains("transports={0}")) &&
                        subscription.containsMatchIn(line) &&
                        line.contains(" set=ALL ") &&
                        (!line.contains("uid=") || allUids.containsMatchIn(line))
                if (matchingIdentity) current.hasMatchingIdentity = true
                continue
            }
            if (!matchingIdentity) continue
            val match = bucket.find(line) ?: continue
            val startSeconds = match.groupValues[1].toLongOrNull() ?: continue
            if (startSeconds !in firstBucket until endSeconds) continue
            current.bytes +=
                (match.groupValues[2].toLongOrNull() ?: 0L) +
                    (match.groupValues[3].toLongOrNull() ?: 0L)
        }
        // 対象回線がXtにあれば、期間内の通信量がゼロでもDevの値は使わない。
        if (section == null) return null
        val total = if (xt.hasMatchingIdentity) xt.bytes else dev.bytes
        check(total >= 0) { "Invalid netstats total" }
        return total
    }
}
