package com.featherx.browser

import android.app.AlertDialog
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Environment
import android.provider.MediaStore
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 주소 QR 코드 — 옆 사람 휴대폰으로 이 페이지를 바로 넘김
 * QR 만들기를 직접 구현 (바이트 방식, 오류 정정 M, 1~40판) — 라이브러리를 넣지 않아 앱이 커지지 않음
 */
object Qr {
    // 판(version)별 블록당 오류 정정 코드어 수·블록 수 (오류 정정 M) — QR 규격 표
    private val ECC_M = intArrayOf(
        -1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
        26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28,
    )
    private val BLOCKS_M = intArrayOf(
        -1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
        17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49,
    )
    private const val FORMAT_M = 0

    /** 판별 전체 데이터 칸 수 (기능 무늬를 뺀 칸) */
    fun rawModules(ver: Int): Int {
        var r = (16 * ver + 128) * ver + 64
        if (ver >= 2) {
            val n = ver / 7 + 2
            r -= (25 * n - 10) * n - 55
            if (ver >= 7) r -= 36
        }
        return r
    }

    fun dataCodewords(ver: Int) = rawModules(ver) / 8 - ECC_M[ver] * BLOCKS_M[ver]

    /** 글을 QR 칸(참이면 검은 칸)으로 — 너무 길면 null */
    fun encode(text: String, forceMask: Int = -1): Array<BooleanArray>? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        var ver = 1
        while (true) {
            if (ver > 40) return null
            val cc = if (ver <= 9) 8 else 16
            if (4 + cc + bytes.size * 8 <= dataCodewords(ver) * 8) break
            ver++
        }
        // 비트 묶기: 방식(0100) + 글자 수 + 바이트 + 끝 표시 + 채움
        val cap = dataCodewords(ver) * 8
        val bits = ArrayList<Boolean>(cap)
        fun put(v: Int, n: Int) { for (i in n - 1 downTo 0) bits.add(((v ushr i) and 1) != 0) }
        put(4, 4)
        put(bytes.size, if (ver <= 9) 8 else 16)
        for (b in bytes) put(b.toInt() and 0xFF, 8)
        put(0, minOf(4, cap - bits.size))
        put(0, (8 - bits.size % 8) % 8)
        val data = IntArray(cap / 8)
        for (i in 0 until bits.size / 8) {
            var v = 0
            for (j in 0 until 8) v = (v shl 1) or (if (bits[i * 8 + j]) 1 else 0)
            data[i] = v
        }
        var pad = 0xEC
        for (i in bits.size / 8 until data.size) { data[i] = pad; pad = pad xor 0xEC xor 0x11 }

        val all = withEcc(data, ver)
        val size = ver * 4 + 17
        val m = Array(size) { BooleanArray(size) }
        val fn = Array(size) { BooleanArray(size) }
        drawFunction(m, fn, ver)
        drawData(m, fn, all)
        var best = 0
        if (forceMask in 0..7) best = forceMask else {
            var min = Int.MAX_VALUE
            for (k in 0 until 8) {
                mask(m, fn, k)
                drawFormat(m, fn, k)
                val p = penalty(m)
                if (p < min) { min = p; best = k }
                mask(m, fn, k) // 되돌림 (XOR)
            }
        }
        mask(m, fn, best)
        drawFormat(m, fn, best)
        return m
    }

    // ── 오류 정정 (리드-솔로몬, GF(256) 0x11D) ──
    private fun mul(x: Int, y: Int): Int {
        var z = 0
        for (i in 7 downTo 0) {
            z = (z shl 1) xor ((z ushr 7) * 0x11D)
            z = z xor (((y ushr i) and 1) * x)
        }
        return z
    }

    private fun divisor(deg: Int): IntArray {
        val r = IntArray(deg)
        r[deg - 1] = 1
        var root = 1
        for (i in 0 until deg) {
            for (j in 0 until deg) {
                r[j] = mul(r[j], root)
                if (j + 1 < deg) r[j] = r[j] xor r[j + 1]
            }
            root = mul(root, 0x02)
        }
        return r
    }

    private fun remainder(data: IntArray, div: IntArray): IntArray {
        val r = IntArray(div.size)
        for (b in data) {
            val f = b xor r[0]
            System.arraycopy(r, 1, r, 0, r.size - 1)
            r[r.size - 1] = 0
            for (i in r.indices) r[i] = r[i] xor mul(div[i], f)
        }
        return r
    }

    private fun withEcc(data: IntArray, ver: Int): IntArray {
        val nb = BLOCKS_M[ver]
        val ecc = ECC_M[ver]
        val raw = rawModules(ver) / 8
        val shortN = nb - raw % nb
        val shortLen = raw / nb
        val div = divisor(ecc)
        val blocks = ArrayList<IntArray>()
        var k = 0
        for (i in 0 until nb) {
            val len = shortLen - ecc + (if (i < shortN) 0 else 1)
            val dat = data.copyOfRange(k, k + len)
            k += len
            val e = remainder(dat, div)
            val blk = IntArray(shortLen + 1)
            dat.copyInto(blk, 0)
            e.copyInto(blk, if (i < shortN) len + 1 else len)
            blocks.add(blk)
        }
        val out = IntArray(raw)
        var o = 0
        for (i in 0..shortLen) for (j in 0 until nb) {
            if (i != shortLen - ecc || j >= shortN) out[o++] = blocks[j][i]
        }
        return out
    }

    // ── 무늬 그리기 (x = 열, y = 줄) ──
    private fun set(m: Array<BooleanArray>, fn: Array<BooleanArray>, x: Int, y: Int, dark: Boolean) {
        m[y][x] = dark
        fn[y][x] = true
    }

    private fun alignPositions(ver: Int): IntArray {
        if (ver == 1) return IntArray(0)
        val n = ver / 7 + 2
        val step = (ver * 8 + n * 3 + 5) / (n * 4 - 4) * 2
        val r = IntArray(n)
        r[0] = 6
        var pos = ver * 4 + 17 - 7
        for (i in n - 1 downTo 1) { r[i] = pos; pos -= step }
        return r
    }

    private fun drawFunction(m: Array<BooleanArray>, fn: Array<BooleanArray>, ver: Int) {
        val size = m.size
        for (i in 0 until size) { set(m, fn, 6, i, i % 2 == 0); set(m, fn, i, 6, i % 2 == 0) }
        for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = cx + dx
                val y = cy + dy
                if (x in 0 until size && y in 0 until size) {
                    val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    set(m, fn, x, y, d != 2 && d != 4)
                }
            }
        }
        val al = alignPositions(ver)
        val n = al.size
        for (i in 0 until n) for (j in 0 until n) {
            if ((i == 0 && j == 0) || (i == 0 && j == n - 1) || (i == n - 1 && j == 0)) continue
            for (dy in -2..2) for (dx in -2..2) set(m, fn, al[i] + dx, al[j] + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
        }
        drawFormat(m, fn, 0) // 자리만 잡음 (나중에 덮음)
        if (ver >= 7) {
            var rem = ver
            for (i in 0 until 12) rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25)
            val b = (ver shl 12) or rem
            for (i in 0 until 18) {
                val bit = ((b ushr i) and 1) != 0
                val a = size - 11 + i % 3
                val c = i / 3
                set(m, fn, a, c, bit)
                set(m, fn, c, a, bit)
            }
        }
    }

    private fun drawFormat(m: Array<BooleanArray>, fn: Array<BooleanArray>, maskNo: Int) {
        val size = m.size
        val data = (FORMAT_M shl 3) or maskNo
        var rem = data
        for (i in 0 until 10) rem = (rem shl 1) xor ((rem ushr 9) * 0x537)
        val b = ((data shl 10) or rem) xor 0x5412
        fun bit(i: Int) = ((b ushr i) and 1) != 0
        for (i in 0..5) set(m, fn, 8, i, bit(i))
        set(m, fn, 8, 7, bit(6))
        set(m, fn, 8, 8, bit(7))
        set(m, fn, 7, 8, bit(8))
        for (i in 9 until 15) set(m, fn, 14 - i, 8, bit(i))
        for (i in 0 until 8) set(m, fn, size - 1 - i, 8, bit(i))
        for (i in 8 until 15) set(m, fn, 8, size - 15 + i, bit(i))
        set(m, fn, 8, size - 8, true)
    }

    private fun drawData(m: Array<BooleanArray>, fn: Array<BooleanArray>, data: IntArray) {
        val size = m.size
        var i = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right = 5
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val up = ((right + 1) and 2) == 0
                    val y = if (up) size - 1 - vert else vert
                    if (!fn[y][x] && i < data.size * 8) {
                        m[y][x] = ((data[i ushr 3] ushr (7 - (i and 7))) and 1) != 0
                        i++
                    }
                }
            }
            right -= 2
        }
    }

    private fun mask(m: Array<BooleanArray>, fn: Array<BooleanArray>, k: Int) {
        val size = m.size
        for (y in 0 until size) for (x in 0 until size) {
            if (fn[y][x]) continue
            val inv = when (k) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> (x / 3 + y / 2) % 2 == 0
                5 -> x * y % 2 + x * y % 3 == 0
                6 -> (x * y % 2 + x * y % 3) % 2 == 0
                else -> ((x + y) % 2 + x * y % 3) % 2 == 0
            }
            if (inv) m[y][x] = !m[y][x]
        }
    }

    /** 규격의 벌점 (같은 색이 이어짐·2×2 덩어리·찾기 무늬 닮은꼴·흑백 비율) — 가장 낮은 무늬를 고름 */
    fun penalty(m: Array<BooleanArray>): Int {
        val size = m.size
        var p = 0
        fun line(get: (Int) -> Boolean) {
            var run = 1
            for (i in 1 until size) {
                if (get(i) == get(i - 1)) run++ else { if (run >= 5) p += run - 2; run = 1 }
            }
            if (run >= 5) p += run - 2
            // 1:1:3:1:1 (앞뒤로 흰 칸 4개) — 밖은 흰 칸으로 봄
            fun at(i: Int) = i in 0 until size && get(i)
            for (i in -4 until size) {
                val core = at(i) && !at(i + 1) && at(i + 2) && at(i + 3) && at(i + 4) && !at(i + 5) && at(i + 6)
                if (!core) continue
                val before = (1..4).all { !at(i - it) }
                val after = (7..10).all { !at(i + it) }
                if (before) p += 40
                if (after) p += 40
            }
        }
        for (y in 0 until size) line { m[y][it] }
        for (x in 0 until size) line { m[it][x] }
        for (y in 0 until size - 1) for (x in 0 until size - 1) {
            val c = m[y][x]
            if (c == m[y][x + 1] && c == m[y + 1][x] && c == m[y + 1][x + 1]) p += 3
        }
        var dark = 0
        for (row in m) for (c in row) if (c) dark++
        val total = size * size
        val k = (kotlin.math.abs(dark * 20 - total * 10) + total - 1) / total - 1
        p += k * 10
        return p
    }

    fun bitmap(m: Array<BooleanArray>, px: Int): Bitmap {
        val quiet = 4
        val n = m.size + quiet * 2
        val scale = maxOf(1, px / n)
        val bm = Bitmap.createBitmap(n * scale, n * scale, Bitmap.Config.ARGB_8888)
        bm.eraseColor(Color.WHITE)
        val row = IntArray(n * scale)
        for (y in m.indices) {
            for (x in 0 until n * scale) {
                val mx = x / scale - quiet
                row[x] = if (mx in m.indices && m[y][mx]) Color.BLACK else Color.WHITE
            }
            for (k in 0 until scale) bm.setPixels(row, 0, n * scale, 0, (y + quiet) * scale + k, n * scale, 1)
        }
        return bm
    }

    fun show(a: MainActivity, t: Tab) {
        val url = if (a.prefs.linkClean) LinkClean.clean(t.url) else t.url
        val m = encode(url) ?: return a.toast("주소가 너무 길어 QR 코드로 만들 수 없음")
        val bm = bitmap(m, a.dp(260))
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(a.dp(22), a.dp(8), a.dp(22), 0)
        val img = ImageView(a)
        img.setImageBitmap(bm)
        img.adjustViewBounds = true
        img.contentDescription = "이 페이지 주소 QR 코드"
        box.addView(img, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val tv = TextView(a)
        tv.text = Urls.display(url)
        tv.textSize = 12.5f
        tv.typeface = a.fontRegular
        tv.setTextColor(a.getColor(R.color.text3))
        tv.maxLines = 2
        tv.setPadding(0, a.dp(8), 0, 0)
        box.addView(tv)
        AlertDialog.Builder(a).setTitle("QR 코드").setView(box)
            .setPositiveButton("닫기", null)
            .setNeutralButton("사진첩에 저장") { _, _ -> save(a, bitmap(m, 1024), t.title) }
            .show()
    }

    private fun save(a: MainActivity, bm: Bitmap, title: String) {
        try {
            val v = ContentValues()
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "QR_" + Downloads.clean(title.ifEmpty { "feather" }).take(40) + ".png")
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Feather")
            val uri = a.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw IllegalStateException()
            a.contentResolver.openOutputStream(uri)?.use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
            a.toast("사진첩(Pictures/Feather)에 저장함")
        } catch (_: Exception) {
            a.toast("저장하지 못함")
        }
    }
}
