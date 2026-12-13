package com.pitchpulse.app.data.model

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

private val attackSectionsJson = Json { ignoreUnknownKeys = true }
private val attackSectionSerializer = ListSerializer(AttackSection.serializer())

fun List<AttackSection>.encodedAttackSections(): String =
    attackSectionsJson.encodeToString(attackSectionSerializer, this)

fun String.decodedAttackSections(): List<AttackSection> =
    runCatching { attackSectionsJson.decodeFromString(attackSectionSerializer, this) }
        .getOrDefault(emptyList()).distinctBy { it.startTimeMs }.sortedBy { it.startTimeMs }

/** A resume records the current direction at the moment that play starts again. */
fun List<AttackSection>.resumeAttackSection(at: Long, switchedEnds: Boolean): List<AttackSection> {
    val current = lastOrNull() ?: return this
    val next = AttackSection(at.coerceAtLeast(current.startTimeMs), current.attackLeft != switchedEnds)
    return if (next.startTimeMs == current.startTimeMs) dropLast(1) + next else this + next
}

/** Assign an initial end while keeping all recorded changes relative to kickoff. */
fun List<AttackSection>.withInitialAttack(
    ownHalfOnRight: Boolean,
    start: Long,
    secondHalfStart: Long?,
    swappedSides: Boolean,
): List<AttackSection> {
    val initial = firstOrNull()
    if (initial != null) {
        return map { it.copy(attackLeft = ownHalfOnRight != (it.attackLeft != initial.attackLeft)) }
    }
    val first = AttackSection(start, ownHalfOnRight)
    return if (swappedSides && secondHalfStart != null && secondHalfStart > start) {
        listOf(first, AttackSection(secondHalfStart, !ownHalfOnRight))
    } else listOf(first)
}

/** GPS acquisition can lag kickoff, so start the saved timeline at the first recorded point. */
fun List<AttackSection>.withinRecording(start: Long, end: Long): List<AttackSection> {
    val initial = lastOrNull { it.startTimeMs <= start } ?: firstOrNull() ?: return emptyList()
    return listOf(initial.copy(startTimeMs = start)) +
        filter { it !== initial && it.startTimeMs > start && it.startTimeMs <= end }
}

/** The left half's goal is opposite the calibrated bearing, which points toward the right half. */
fun PitchConfig.goalCompassLabel(onRight: Boolean): String {
    val directions = listOf("北", "东北", "东", "东南", "南", "西南", "西", "西北")
    val bearing = bearingDegrees + if (onRight) 0f else 180f
    return directions[(bearing / 45f).roundToInt() % directions.size]
}
