package dev.simpilot

import org.junit.Assert.assertEquals
import org.junit.Test

class NetstatsDumpParserTest {
    @Test
    fun android16M08SumsMobileReceiveAndTransmitBytesWithinTheBucketWindow() {
        val dump =
            """
            Dev stats:
              Pending bytes: 0
            Xt stats:
              ident=[{type=0, ratType=20, subId=1, transports={0}}] uid=-1 set=ALL tag=0x0
                NetworkStatsHistory: bucketDuration=3600
                  st=1799996400 rb=500 rp=5 tb=600 tp=6
                  st=1800000000 rb=100 rp=1 tb=20 tp=2
                  st=1800003600 rb=300 rp=3 tb=40 tp=4
                  st=1800007200 rb=700 rp=7 tb=800 tp=8
              ident=[{type=1, subId=1, transports={1}}] uid=-1 set=ALL tag=0x0
                  st=1800000000 rb=900 rp=9 tb=900 tp=9
            UID stats:
              ident=[{type=0, subId=1, transports={0}}] uid=10001 set=DEFAULT tag=0x0
                  st=1800000000 rb=100 rp=1 tb=20 tp=2
            """
                .trimIndent()

        val usage =
            NetstatsDumpParser.parseMobileUsageBytes(
                dump,
                subId = 1,
                startTimeMs = 1_800_001_234_567L,
                endTimeMs = 1_800_003_600_001L,
            )
        assertEquals(460L, usage)
        assertEquals(
            120L,
            NetstatsDumpParser.parseMobileUsageBytes(
                dump,
                1,
                1_800_000_000_000L,
                1_800_003_600_000L,
            ),
        )
    }

    @Test
    fun subscriptionIdMustMatchAnEntireToken() {
        val dump =
            """
            Xt stats:
              ident=[{type=0, subId=10}] uid=-1 set=ALL tag=0x0
                st=0 rb=100 rp=1 tb=10
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x0
                st=0 rb=2 rp=1 tb=3
              ident=[{type=0, subId=11}] uid=-1 set=ALL tag=0x0
                st=0 rb=200 rp=1 tb=20
            """
                .trimIndent()
        assertEquals(5L, NetstatsDumpParser.parseMobileUsageBytes(dump, 1, 0L, 3_600_000L))
        assertEquals(110L, NetstatsDumpParser.parseMobileUsageBytes(dump, 10, 0L, 3_600_000L))
    }

    @Test
    fun xtTakesPrecedenceOverDevAndUidSectionsAreNeverCounted() {
        val dump =
            """
            Dev stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x0
                st=0 rb=100 rp=1 tb=20
            Xt stats:
              ident=[{transports={0}, subId=1}] set=ALL tag=0x0
                st=0 rb=80 rp=1 tb=10
            UID stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x0
                st=0 rb=70 rp=1 tb=10
            UID tag stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x1
                st=0 rb=10 rp=1 tb=0
            """
                .trimIndent()
        assertEquals(90L, NetstatsDumpParser.parseMobileUsageBytes(dump, 1, 0L, 3_600_000L))
    }

    @Test
    fun emptyXtFallsBackToDevAndStopsAtUidTagStatsEvenWithoutUidStats() {
        val dump =
            """
            Dev stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x0
                st=0 rb=90 rp=1 tb=30
            Xt stats:
            UID tag stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x1
                st=0 rb=300 rp=1 tb=20
            """
                .trimIndent()
        assertEquals(120L, NetstatsDumpParser.parseMobileUsageBytes(dump, 1, 0L, 3_600_000L))
    }

    @Test
    fun otherSubscriptionsAndNonAggregateXtEntriesDoNotSuppressDevFallback() {
        val dump =
            """
            Dev stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x0
                st=0 rb=40 rp=1 tb=10
            Xt stats:
              ident=[{type=0, subId=2}] uid=-1 set=ALL tag=0x0
                st=0 rb=200 rp=1 tb=0
              ident=[{type=0, subId=1}] uid=10001 set=ALL tag=0x0
                st=0 rb=100 rp=1 tb=0
              ident=[{type=0, subId=1}] uid=-10 set=ALL tag=0x0
                st=0 rb=80 rp=1 tb=0
              ident=[{type=0, subId=1}] uid=-1 set=DEFAULT tag=0x0
                st=0 rb=60 rp=1 tb=0
            """
                .trimIndent()
        assertEquals(50L, NetstatsDumpParser.parseMobileUsageBytes(dump, 1, 0L, 3_600_000L))
    }

    @Test
    fun matchingXtWithNoBucketsInRangeDoesNotFallBackToDev() {
        val dump =
            """
            Dev stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x0
                st=0 rb=60 rp=1 tb=20
            Xt stats:
              ident=[{type=0, subId=1}] uid=-1 set=ALL tag=0x0
                st=3600 rb=100 rp=1 tb=20
            """
                .trimIndent()
        assertEquals(0L, NetstatsDumpParser.parseMobileUsageBytes(dump, 1, 0L, 3_600_000L))
    }

    @Test
    fun missingAggregateSectionIsUnavailableInsteadOfZeroUsage() {
        assertEquals(null, NetstatsDumpParser.parseMobileUsageBytes("UID stats:", 1, 0, 5000))
        assertEquals(null, NetstatsDumpParser.parseMobileUsageBytes("", 1, 0, 5000))
        assertEquals(0L, NetstatsDumpParser.parseMobileUsageBytes("Xt stats:", 1, 0, 5000))
    }
}
