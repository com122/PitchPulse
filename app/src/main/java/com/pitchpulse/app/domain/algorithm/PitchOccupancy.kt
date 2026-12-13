package com.pitchpulse.app.domain.algorithm

internal class PitchOccupancy private constructor(val rows: List<List<Float>>) {
    val thirds = List(3) { third -> rows.sumOf { (it[third * 2] + it[third * 2 + 1]).toDouble() }.toFloat() }
    val lanes = rows.map { it.sum() }

    companion object {
        const val COLUMNS = 6
        const val ROWS = 3

        /** Share of valid on-pitch time in each cell, using the projected sample's time weight. */
        fun from(points: List<ProjectedPoint>): PitchOccupancy? {
            val seconds = Array(ROWS) { FloatArray(COLUMNS) }
            var total = 0f
            for (point in points) {
                if (point.nx !in 0f..1f || point.ny !in 0f..1f) continue
                if (!point.weight.isFinite() || point.weight <= 0f) continue
                val column = (point.nx * COLUMNS).toInt().coerceAtMost(COLUMNS - 1)
                val row = (point.ny * ROWS).toInt().coerceAtMost(ROWS - 1)
                seconds[row][column] += point.weight
                total += point.weight
            }
            if (total == 0f) return null
            return PitchOccupancy(seconds.map { row -> row.map { it / total } })
        }
    }
}
