package com.agon.app.data

import android.graphics.Bitmap
import android.graphics.Color

/**
 * مولّد رمز QR نقي بلغة Kotlin (وضع Byte، تصحيح أخطاء L، الإصدارات 1..6 حتى 134 بايت).
 * خالٍ من الاعتماديات الخارجية وقابل للاختبار والتحقق مباشرة.
 */
data class QrMatrix(val size: Int, val modules: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]

    fun toBitmap(pixelSize: Int = 240, quietZone: Int = 2): Bitmap {
        val total = size + quietZone * 2
        val scale = (pixelSize / total).coerceAtLeast(2)
        val dim = total * scale
        val bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val pixels = IntArray(dim * dim) { Color.WHITE }
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (get(x, y)) {
                    val sx = (x + quietZone) * scale
                    val sy = (y + quietZone) * scale
                    for (dy in 0 until scale) {
                        val rowOffset = (sy + dy) * dim + sx
                        for (dx in 0 until scale) {
                            pixels[rowOffset + dx] = Color.BLACK
                        }
                    }
                }
            }
        }
        bmp.setPixels(pixels, 0, dim, 0, 0, dim, dim)
        return bmp
    }

    companion object {
        private val GF_EXP = IntArray(512)
        private val GF_LOG = IntArray(256)

        init {
            var x = 1
            for (i in 0 until 255) {
                GF_EXP[i] = x
                GF_LOG[x] = i
                x = x shl 1
                if (x and 0x100 != 0) x = x xor 0x11d
            }
            for (i in 255 until 512) {
                GF_EXP[i] = GF_EXP[i - 255]
            }
        }

        private data class Spec(val ver: Int, val size: Int, val dataCw: Int, val eccPerBlock: Int, val blocks: Int, val align: IntArray)

        private val SPECS = listOf(
            Spec(1, 21, 19, 7, 1, intArrayOf()),
            Spec(2, 25, 34, 10, 1, intArrayOf(6, 18)),
            Spec(3, 29, 55, 15, 1, intArrayOf(6, 22)),
            Spec(4, 33, 80, 20, 1, intArrayOf(6, 26)),
            Spec(5, 37, 108, 26, 1, intArrayOf(6, 30)),
            Spec(6, 41, 136, 18, 2, intArrayOf(6, 34))
        )

        fun encode(text: String): QrMatrix {
            val bytes = text.toByteArray(Charsets.UTF_8)
            val spec = SPECS.firstOrNull { bytes.size + 2 <= it.dataCw }
                ?: return encodeBytes(bytes.copyOf(SPECS.last().dataCw - 2), SPECS.last())
            return encodeBytes(bytes, spec)
        }

        private fun encodeBytes(bytes: ByteArray, spec: Spec): QrMatrix {
            val bits = ArrayList<Boolean>(spec.dataCw * 8)
            fun pushBits(value: Int, count: Int) {
                for (i in count - 1 downTo 0) bits.add(((value shr i) and 1) == 1)
            }
            pushBits(0b0100, 4) // Byte mode
            pushBits(bytes.size, 8)
            for (b in bytes) pushBits(b.toInt() and 0xFF, 8)
            val maxBits = spec.dataCw * 8
            val term = (maxBits - bits.size).coerceAtMost(4)
            repeat(term) { bits.add(false) }
            while (bits.size % 8 != 0) bits.add(false)
            val padBytes = intArrayOf(0xEC, 0x11)
            var padIdx = 0
            while (bits.size < maxBits) {
                pushBits(padBytes[padIdx % 2], 8)
                padIdx++
            }
            val data = IntArray(spec.dataCw) { i ->
                var v = 0
                for (b in 0 until 8) {
                    v = (v shl 1) or if (bits[i * 8 + b]) 1 else 0
                }
                v
            }

            val blockLen = spec.dataCw / spec.blocks
            val dataBlocks = Array(spec.blocks) { blk ->
                data.copyOfRange(blk * blockLen, (blk + 1) * blockLen)
            }
            val gen = rsGenerator(spec.eccPerBlock)
            val eccBlocks = Array(spec.blocks) { blk ->
                rsRemainder(dataBlocks[blk], gen)
            }

            val finalCodewords = ArrayList<Int>(spec.dataCw + spec.blocks * spec.eccPerBlock)
            for (i in 0 until blockLen) {
                for (blk in 0 until spec.blocks) finalCodewords.add(dataBlocks[blk][i])
            }
            for (i in 0 until spec.eccPerBlock) {
                for (blk in 0 until spec.blocks) finalCodewords.add(eccBlocks[blk][i])
            }

            val n = spec.size
            val modules = BooleanArray(n * n)
            val isFunction = BooleanArray(n * n)

            fun setFunc(x: Int, y: Int, dark: Boolean) {
                if (x in 0 until n && y in 0 until n) {
                    modules[y * n + x] = dark
                    isFunction[y * n + x] = true
                }
            }

            fun drawFinder(cx: Int, cy: Int) {
                for (dy in -4..4) {
                    for (dx in -4..4) {
                        val x = cx + dx
                        val y = cy + dy
                        if (x in 0 until n && y in 0 until n) {
                            val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                            val dark = dist != 2 && dist != 4
                            setFunc(x, y, dark)
                        }
                    }
                }
            }

            drawFinder(3, 3)
            drawFinder(n - 4, 3)
            drawFinder(3, n - 4)

            for (i in 8 until n - 8) {
                val dark = i % 2 == 0
                setFunc(i, 6, dark)
                setFunc(6, i, dark)
            }

            for (ay in spec.align) {
                for (ax in spec.align) {
                    if (isFunction[ay * n + ax]) continue
                    for (dy in -2..2) {
                        for (dx in -2..2) {
                            val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                            setFunc(ax + dx, ay + dy, dist != 1)
                        }
                    }
                }
            }

            // Reserve format info + dark module
            for (i in 0..8) {
                if (!isFunction[8 * n + i]) setFunc(i, 8, false)
                if (!isFunction[i * n + 8]) setFunc(8, i, false)
            }
            for (i in 0..7) {
                setFunc(n - 1 - i, 8, false)
                setFunc(8, n - 1 - i, false)
            }
            setFunc(8, n - 8, true)

            // Place data bits in zig-zag
            val allBits = BooleanArray(finalCodewords.size * 8 + 7)
            for (idx in finalCodewords.indices) {
                val cw = finalCodewords[idx]
                for (b in 0 until 8) {
                    allBits[idx * 8 + b] = ((cw shr (7 - b)) and 1) == 1
                }
            }
            var bitPtr = 0
            var upward = true
            var col = n - 1
            while (col > 0) {
                if (col == 6) col--
                for (step in 0 until n) {
                    val y = if (upward) n - 1 - step else step
                    for (dx in 0..1) {
                        val x = col - dx
                        if (!isFunction[y * n + x]) {
                            modules[y * n + x] = if (bitPtr < allBits.size) allBits[bitPtr++] else false
                        }
                    }
                }
                upward = !upward
                col -= 2
            }

            // Choose mask 0..7 minimizing penalty
            var bestMask = 0
            var bestPenalty = Int.MAX_VALUE
            var bestModules = modules
            for (mask in 0 until 8) {
                val cand = modules.copyOf()
                for (y in 0 until n) {
                    for (x in 0 until n) {
                        if (!isFunction[y * n + x] && maskMatches(mask, x, y)) {
                            cand[y * n + x] = !cand[y * n + x]
                        }
                    }
                }
                applyFormatBits(cand, n, mask)
                val p = penaltyScore(cand, n)
                if (p < bestPenalty) {
                    bestPenalty = p
                    bestMask = mask
                    bestModules = cand
                }
            }
            applyFormatBits(bestModules, n, bestMask)
            return QrMatrix(n, bestModules)
        }

        private fun maskMatches(mask: Int, x: Int, y: Int): Boolean = when (mask) {
            0 -> (x + y) % 2 == 0
            1 -> y % 2 == 0
            2 -> x % 3 == 0
            3 -> (x + y) % 3 == 0
            4 -> ((y / 2) + (x / 3)) % 2 == 0
            5 -> (x * y) % 2 + (x * y) % 3 == 0
            6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
            else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
        }

        private fun applyFormatBits(modules: BooleanArray, n: Int, mask: Int) {
            val data = (0b01 shl 3) or mask // EC level L = 01
            var rem = data shl 10
            val poly = 0x537
            for (i in 4 downTo 0) {
                if (((rem shr (i + 10)) and 1) != 0) rem = rem xor (poly shl i)
            }
            val bits = ((data shl 10) or rem) xor 0x5412
            for (i in 0..5) modules[8 * n + i] = ((bits shr i) and 1) == 1
            modules[8 * n + 7] = ((bits shr 6) and 1) == 1
            modules[8 * n + 8] = ((bits shr 7) and 1) == 1
            modules[7 * n + 8] = ((bits shr 8) and 1) == 1
            for (i in 9..14) modules[(14 - i) * n + 8] = ((bits shr i) and 1) == 1
            for (i in 0..7) modules[(n - 1 - i) * n + 8] = ((bits shr i) and 1) == 1
            for (i in 8..14) modules[8 * n + (n - 15 + i)] = ((bits shr i) and 1) == 1
        }

        private fun penaltyScore(m: BooleanArray, n: Int): Int {
            var score = 0
            for (y in 0 until n) {
                var run = 1
                for (x in 1 until n) {
                    if (m[y * n + x] == m[y * n + x - 1]) run++ else {
                        if (run >= 5) score += 3 + (run - 5)
                        run = 1
                    }
                }
                if (run >= 5) score += 3 + (run - 5)
            }
            for (x in 0 until n) {
                var run = 1
                for (y in 1 until n) {
                    if (m[y * n + x] == m[(y - 1) * n + x]) run++ else {
                        if (run >= 5) score += 3 + (run - 5)
                        run = 1
                    }
                }
                if (run >= 5) score += 3 + (run - 5)
            }
            for (y in 0 until n - 1) {
                for (x in 0 until n - 1) {
                    val c = m[y * n + x]
                    if (c == m[y * n + x + 1] && c == m[(y + 1) * n + x] && c == m[(y + 1) * n + x + 1]) score += 3
                }
            }
            return score
        }

        private fun gfMul(a: Int, b: Int): Int =
            if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

        private fun rsGenerator(degree: Int): IntArray {
            var res = intArrayOf(1)
            for (i in 0 until degree) {
                val factor = intArrayOf(1, GF_EXP[i])
                val next = IntArray(res.size + 1)
                for (j in res.indices) {
                    next[j] = next[j] xor gfMul(res[j], factor[0])
                    next[j + 1] = next[j + 1] xor gfMul(res[j], factor[1])
                }
                res = next
            }
            return res
        }

        private fun rsRemainder(data: IntArray, gen: IntArray): IntArray {
            val deg = gen.size - 1
            val work = IntArray(data.size + deg)
            System.arraycopy(data, 0, work, 0, data.size)
            for (i in data.indices) {
                val coef = work[i]
                if (coef != 0) {
                    for (j in 1 until gen.size) {
                        work[i + j] = work[i + j] xor gfMul(gen[j], coef)
                    }
                }
            }
            return work.copyOfRange(data.size, work.size)
        }
    }
}
