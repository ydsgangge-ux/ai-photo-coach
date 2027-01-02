package com.customcamera.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Code128FallbackTest {

    /**
     * Run lengths sampled across the bars of a real printed label: a cell border
     * line, a ~2-module gap, then a Code 128B symbol for "SP17D9TEB3C76JU" with
     * its check symbol and stop pattern, followed by the other border line.
     */
    private val borderedLabelRuns = intArrayOf(
        223, 292, 11, 20, 21, 10, 11, 19, 11, 45, 21, 9, 32, 9, 11, 30, 31, 9, 37, 9,
        21, 9, 10, 19, 31, 19, 20, 9, 36, 9, 21, 9, 30, 10, 10, 10, 20, 30, 10, 34,
        30, 20, 10, 9, 20, 20, 20, 10, 34, 30, 10, 10, 10, 30, 19, 10, 10, 30, 14, 30,
        10, 9, 20, 30, 19, 20, 10, 10, 34, 20, 9, 30, 10, 29, 19, 10, 29, 10, 25, 9,
        30, 10, 19, 20, 30, 9, 10, 20, 15, 10, 20, 9, 31, 29, 20, 9, 30, 10, 34, 10,
        20, 10, 38, 10, 20, 10, 19, 34, 29, 10, 10, 10, 19, 20, 9,
    )

    @Test
    fun decodesCode128BetweenTightBorderLines() {
        assertEquals("SP17D9TEB3C76JU", Code128Fallback.decodeWidths(borderedLabelRuns))
    }

    @Test
    fun rejectsTruncatedOrCorruptedRuns() {
        assertNull(Code128Fallback.decodeWidths(borderedLabelRuns.copyOfRange(0, 60)))
        // Replace the first data symbol with another valid symbol pattern (value 0)
        // so the symbol sequence still parses but the checksum no longer matches.
        val corrupted = borderedLabelRuns.copyOf()
        intArrayOf(20, 10, 20, 20, 20, 20).copyInto(corrupted, 10)
        assertNull(Code128Fallback.decodeWidths(corrupted))
    }

    @Test
    fun ignoresFlatRows() {
        val flat = ByteArray(640 * 480) { 200.toByte() }
        assertNull(Code128Fallback.decode(flat, 640, 480))
    }
}
