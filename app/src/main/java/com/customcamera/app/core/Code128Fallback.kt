package com.customcamera.app.core

import kotlin.math.abs
import kotlin.math.min

/**
 * Row-scanning Code 128 fallback.
 *
 * ZXing's Code128Reader needs a clean quiet zone before the start pattern. Many
 * industrial labels print the barcode inside a bordered table cell, leaving only
 * one or two modules between the bars and the cell's vertical border lines, so
 * the normal decoder sees an extra bar and fails. This fallback looks for the
 * Code 128 start pattern at any bar boundary in a row, decodes symbols with a
 * tolerant pattern match and verifies the mandatory checksum, ignoring extra
 * bars or noise before/after the symbol.
 */
object Code128Fallback {

    private const val START_A = 103
    private const val START_B = 104
    private const val START_C = 105
    private const val STOP = 106

    private const val START_MAX_ERROR = 2.2f
    private const val SYMBOL_MAX_ERROR = 2.2f
    private const val STOP_MAX_ERROR = 2.6f
    private const val MAX_SYMBOLS = 80
    private const val MAX_START_RUN = 160
    private const val DEFAULT_ROWS = 64

    data class Hit(val text: String, val left: Int, val right: Int, val y: Int)

    /** ZXing's CODE_PATTERNS table (values 0..102 data, 103..105 start, 106 stop). */
    private val PATTERNS: Array<IntArray> = arrayOf(
        "212222", "222122", "222221", "121223", "121322", "131222", "122213", "122312",
        "132212", "221213", "221312", "231212", "112232", "122132", "122231", "113222",
        "123122", "123221", "223211", "221132", "221231", "213212", "223112", "312131",
        "311222", "321122", "321221", "312212", "322112", "322211", "212123", "212321",
        "232121", "111323", "131123", "131321", "112313", "132113", "132311", "211313",
        "231113", "231311", "112133", "112331", "132131", "113123", "113321", "133121",
        "313121", "211331", "231131", "213113", "213311", "213131", "311123", "311321",
        "331121", "312113", "312311", "332111", "314111", "221411", "431111", "111224",
        "111422", "121124", "121421", "141122", "141221", "112214", "112412", "122114",
        "122411", "142112", "142211", "241211", "221114", "413111", "241112", "134111",
        "111242", "121142", "121241", "114212", "124112", "124211", "411212", "421112",
        "421211", "212141", "214121", "412121", "111143", "111341", "131141", "114113",
        "114311", "411113", "411311", "113141", "114131", "311141", "411131", "211412",
        "211214", "211232", "2331112",
    ).map { s -> IntArray(s.length) { s[it] - '0' } }.toTypedArray()

    private val PATTERN_SUMS: IntArray = IntArray(PATTERNS.size) { i -> PATTERNS[i].sum() }

    /**
     * Scans evenly spaced rows of an upright luminance buffer for a Code 128
     * symbol. Returns the first checksum-valid payload, or null.
     */
    fun decode(luma: ByteArray, width: Int, height: Int, maxRows: Int = DEFAULT_ROWS): Hit? {
        if (width <= 0 || height <= 0) return null
        val row = IntArray(width)
        val starts = IntArray(width + 1)
        val widths = IntArray(width + 1)
        val rows = min(maxRows, height).coerceAtLeast(1)
        for (i in 0 until rows) {
            val y = if (rows == 1) height / 2 else (i.toLong() * (height - 1) / (rows - 1)).toInt()
            val hit = decodeRow(luma, width, y, row, starts, widths)
            if (hit != null) return hit
        }
        return null
    }

    /** Exposed for tests: decodes a run-length sequence that starts with a bar. */
    internal fun decodeWidths(widths: IntArray): String? {
        if (widths.size < 13) return null
        val starts = IntArray(widths.size)
        return decodeRuns(widths, starts, widths.size, 0, 0)?.text
    }

    private fun decodeRow(
        luma: ByteArray,
        width: Int,
        y: Int,
        row: IntArray,
        starts: IntArray,
        widths: IntArray,
    ): Hit? {
        val base = y * width
        var minV = 255
        var maxV = 0
        for (x in 0 until width) {
            val raw = luma[base + x].toInt() and 0xFF
            val v = when {
                x == 0 -> raw
                x == width - 1 -> raw
                else -> {
                    val l = luma[base + x - 1].toInt() and 0xFF
                    val r = luma[base + x + 1].toInt() and 0xFF
                    (l + 2 * raw + r) shr 2
                }
            }
            row[x] = v
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }
        if (maxV - minV < 24) return null
        val threshold = (minV + maxV) / 2
        var n = 0
        var curDark = row[0] < threshold
        var runStart = 0
        for (x in 1 until width) {
            val dark = row[x] < threshold
            if (dark != curDark) {
                starts[n] = runStart
                widths[n] = x - runStart
                n++
                curDark = dark
                runStart = x
            }
        }
        starts[n] = runStart
        widths[n] = width - runStart
        n++
        // Runs alternate bar/space; start patterns begin with a bar.
        val startOffset = if (row[0] < threshold) 0 else 1
        return decodeRuns(widths, starts, n, startOffset, y)
    }

    private fun decodeRuns(
        widths: IntArray,
        starts: IntArray,
        n: Int,
        startOffset: Int,
        y: Int,
    ): Hit? {
        val lastStart = min(n - 6, startOffset + MAX_START_RUN)
        var start = startOffset
        while (start <= lastStart) {
            val startCode = bestMatch(widths, start, 6, START_A..START_C, 11, START_MAX_ERROR)
            if (startCode >= 0) {
                val values = IntArray(MAX_SYMBOLS)
                var count = 0
                var pos = start + 6
                var decoded: String? = null
                var stopRight = -1
                while (pos + 6 <= n) {
                    val widthSum7 = if (pos + 7 <= n) sum(widths, pos, 7) else 0
                    if (widthSum7 > 0 && bestMatch(widths, pos, 7, STOP..STOP, 13, STOP_MAX_ERROR) == STOP) {
                        if (count >= 1) {
                            val checksum = values[count - 1]
                            var total = startCode
                            for (i in 0 until count - 1) total += values[i] * (i + 1)
                            if (total % 103 == checksum) {
                                decoded = decodeValues(startCode, values, count - 1)
                                stopRight = starts[pos + 6] + widths[pos + 6]
                            }
                        }
                        break
                    }
                    if (count >= MAX_SYMBOLS) break
                    val symbol = bestMatch(widths, pos, 6, 0..102, 11, SYMBOL_MAX_ERROR)
                    if (symbol < 0) break
                    values[count++] = symbol
                    pos += 6
                }
                if (decoded != null && stopRight > 0) {
                    return Hit(decoded, starts[start], stopRight, y)
                }
            }
            // Start patterns begin on a bar, and runs alternate bar/space.
            start += 2
        }
        return null
    }

    private fun sum(widths: IntArray, offset: Int, len: Int): Int {
        var s = 0
        for (i in 0 until len) s += widths[offset + i]
        return s
    }

    /**
     * Finds the best matching pattern in [codes] for a window of [len] runs.
     * Error is the sum of absolute module-width deviations; pattern modules are
     * compared after scaling both to the measured width sum.
     */
    private fun bestMatch(
        widths: IntArray,
        offset: Int,
        len: Int,
        codes: IntRange,
        patternSum: Int,
        maxError: Float,
    ): Int {
        var widthSum = 0
        for (i in 0 until len) widthSum += widths[offset + i]
        if (widthSum <= 0) return -1
        var bestCode = -1
        var bestErr = Int.MAX_VALUE
        for (code in codes) {
            val pat = PATTERNS[code]
            var err = 0
            for (i in 0 until len) {
                err += abs(widths[offset + i] * patternSum - pat[i] * widthSum)
                if (err >= bestErr) break
            }
            if (err < bestErr) {
                bestErr = err
                bestCode = code
            }
        }
        return if (bestCode >= 0 && bestErr <= maxError * widthSum) bestCode else -1
    }

    private fun decodeValues(startCode: Int, values: IntArray, dataCount: Int): String? {
        var set = when (startCode) {
            START_A -> 'A'
            START_B -> 'B'
            START_C -> 'C'
            else -> return null
        }
        val out = StringBuilder()
        var shift: Char? = null
        for (i in 0 until dataCount) {
            val v = values[i]
            val cs = shift ?: set
            shift = null
            when (cs) {
                'C' -> when {
                    v in 0..99 -> {
                        out.append(('0'.code + v / 10).toChar())
                        out.append(('0'.code + v % 10).toChar())
                    }
                    v == 100 -> set = 'B'
                    v == 101 -> set = 'A'
                    v == 102 -> Unit // FNC1
                    else -> return null
                }
                'B' -> when {
                    v in 0..95 -> out.append((32 + v).toChar())
                    v == 98 -> shift = 'A'
                    v == 99 -> set = 'C'
                    v == 101 -> set = 'A'
                    v == 100 || v == 102 -> Unit
                    else -> return null
                }
                else -> when {
                    v in 0..63 -> out.append((32 + v).toChar())
                    v in 64..95 -> out.append((v - 64).toChar())
                    v == 98 -> shift = 'B'
                    v == 99 -> set = 'C'
                    v == 100 -> set = 'B'
                    v == 101 || v == 102 -> Unit
                    else -> return null
                }
            }
        }
        return out.toString().ifEmpty { null }
    }
}
