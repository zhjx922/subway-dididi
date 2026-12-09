package com.dididi.subway.domain.eta

import com.dididi.subway.data.Line

/** 同一条线上按方向计算站间运行时间与经过的车站。 */
object Travel {

    /** 从 from 到 to 依次经过的车站（包含两端），走不到时返回 null。 */
    fun path(line: Line, forward: Boolean, from: String, to: String): List<String>? {
        val ids = line.stationIds
        val i = ids.indexOf(from); val j = ids.indexOf(to)
        if (i < 0 || j < 0) return null
        if (i == j) return listOf(from)
        val n = ids.size
        val out = mutableListOf(ids[i])
        var k = i
        while (k != j) {
            k = if (forward) k + 1 else k - 1
            if (line.loop) k = (k + n) % n else if (k !in 0 until n) return null
            out += ids[k]
        }
        return out
    }

    /** 各段运行秒数，与 path 一一对应（size = path.size - 1）。 */
    fun segments(line: Line, forward: Boolean, from: String, to: String): List<Int>? {
        val p = path(line, forward, from, to) ?: return null
        val ids = line.stationIds; val n = ids.size
        return p.zipWithNext { a, b ->
            val ia = ids.indexOf(a); val ib = ids.indexOf(b)
            val seg = if (forward) ia else ib   // segmentSeconds[k] 是 k -> k+1（环线 n-1 -> 0）
            line.segmentSeconds.getOrElse(seg) { 120 }.also { check(ia >= 0 && ib >= 0 && n > 0) }
        }
    }

    fun seconds(line: Line, forward: Boolean, from: String, to: String): Int? =
        segments(line, forward, from, to)?.sum()
}
