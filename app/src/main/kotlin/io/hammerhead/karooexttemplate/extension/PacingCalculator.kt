
package io.hammerhead.karooexttemplate.extension

data class PaceSegment(
    val distanceMeters: Double,
    val gradientPercent: Double
)

data class GradientSpeed(
    val minGradient: Double,
    val maxGradient: Double,
    val referenceSpeedKmh: Double
)

data class TargetSegment(
    val distanceMeters: Double,
    val gradientPercent: Double,
    val baseTargetSpeedKmh: Double,
    val targetDurationSeconds: Double
)

data class PacingPlan(
    val targetAverageKmh: Double,
    val totalDistanceMeters: Double,
    val totalTargetTimeSeconds: Double,
    val segments: List<TargetSegment>,
    val targetAchievable: Boolean,
    val achievableAverageKmh: Double
)

data class AdjustedTargetSegment(
    val distanceMeters: Double,
    val gradientPercent: Double,
    val baseTargetSpeedKmh: Double,
    val adjustedTargetSpeedKmh: Double,
    val baseDurationSeconds: Double,
    val adjustedDurationSeconds: Double
)

data class RecoveryPlan(
    val delaySeconds: Double,
    val baseRemainingTimeSeconds: Double,
    val adjustedRemainingTimeSeconds: Double,
    val adjustmentFactor: Double,
    val targetRecoverable: Boolean,
    val segments: List<AdjustedTargetSegment>
)

object PacingCalculator {

    const val RECOVERY_ENABLED = true

    const val MAX_TARGET_SPEED_KMH = 45.0

    private const val MAX_RECOVERY_INCREASE = 15.0
    private const val MAX_SPEED_REDUCTION = 15.0

    val defaultGradientProfile = listOf(
        GradientSpeed(-100.0, -5.0, 45.0),
        GradientSpeed(-5.0, -3.0, 40.0),
        GradientSpeed(-3.0, -1.0, 35.0),
        GradientSpeed(-1.0, 1.0, 30.0),
        GradientSpeed(1.0, 3.0, 24.0),
        GradientSpeed(3.0, 5.0, 18.0),
        GradientSpeed(5.0, 7.0, 14.0),
        GradientSpeed(7.0, 100.0, 11.0)
    )

    fun calculatePlan(
        segments: List<PaceSegment>,
        targetAverageKmh: Double,
        profile: List<GradientSpeed> = defaultGradientProfile
    ): PacingPlan {

        require(segments.isNotEmpty())
        require(targetAverageKmh.isFinite() && targetAverageKmh > 0.0)
        require(profile.isNotEmpty())
        require(segments.all {
            it.distanceMeters.isFinite() &&
                    it.distanceMeters > 0.0 &&
                    it.gradientPercent.isFinite()
        })

        val referenceSpeeds = segments.map { segment ->
            profile.firstOrNull {
                segment.gradientPercent >= it.minGradient &&
                        segment.gradientPercent < it.maxGradient
            }?.referenceSpeedKmh
                ?: error("Aucune vitesse définie pour la pente ${segment.gradientPercent}%")
        }

        require(referenceSpeeds.all {
            it.isFinite() && it > 0.0
        })

        val totalDistance = segments.sumOf {
            it.distanceMeters
        }

        val requestedTime =
            totalDistance / (targetAverageKmh / 3.6)

        // Temps minimal théorique si toutes les portions
        // étaient parcourues à la vitesse maximale autorisée.
        val minimumPossibleTime = segments.sumOf {
            it.distanceMeters / (MAX_TARGET_SPEED_KMH / 3.6)
        }

        // La moyenne demandée est impossible avec notre plafond.
        if (requestedTime < minimumPossibleTime) {

            val cappedSegments = segments.map { segment ->
                TargetSegment(
                    distanceMeters = segment.distanceMeters,
                    gradientPercent = segment.gradientPercent,
                    baseTargetSpeedKmh = MAX_TARGET_SPEED_KMH,
                    targetDurationSeconds =
                        segment.distanceMeters / (MAX_TARGET_SPEED_KMH / 3.6)
                )
            }

            return buildPacingPlan(
                targetAverageKmh,
                totalDistance,
                cappedSegments,
                false
            )
        }

        // Recherche du facteur permettant de respecter
        // le temps total tout en respectant le plafond.
        fun calculateTime(factor: Double): Double {
            return segments.indices.sumOf { index ->
                val speed = minOf(
                    referenceSpeeds[index] * factor,
                    MAX_TARGET_SPEED_KMH
                )

                segments[index].distanceMeters / (speed / 3.6)
            }
        }

        var low = 0.000000001
        var high = 1.0

        while (calculateTime(high) > requestedTime) {
            high *= 2.0
        }

        repeat(100) {
            val middle = (low + high) / 2.0

            if (calculateTime(middle) > requestedTime) {
                low = middle
            } else {
                high = middle
            }
        }

        val factor = (low + high) / 2.0

        val targetSegments = segments.mapIndexed { index, segment ->
            val targetSpeed = minOf(
                referenceSpeeds[index] * factor,
                MAX_TARGET_SPEED_KMH
            )

            TargetSegment(
                distanceMeters = segment.distanceMeters,
                gradientPercent = segment.gradientPercent,
                baseTargetSpeedKmh = targetSpeed,
                targetDurationSeconds =
                    segment.distanceMeters / (targetSpeed / 3.6)
            )
        }

        return buildPacingPlan(
            targetAverageKmh,
            totalDistance,
            targetSegments,
            true
        )
    }

    private fun buildPacingPlan(
        targetAverageKmh: Double,
        totalDistance: Double,
        segments: List<TargetSegment>,
        targetAchievable: Boolean
    ): PacingPlan {

        val actualTime = segments.sumOf {
            it.targetDurationSeconds
        }

        val achievableAverage =
            (totalDistance / 1000.0) / (actualTime / 3600.0)

        return PacingPlan(
            targetAverageKmh = targetAverageKmh,
            totalDistanceMeters = totalDistance,
            totalTargetTimeSeconds = actualTime,
            segments = segments,
            targetAchievable = targetAchievable,
            achievableAverageKmh = achievableAverage
        )
    }

    fun calculateRecoveryPlan(
        remainingSegments: List<TargetSegment>,
        delaySeconds: Double
    ): RecoveryPlan {

        require(remainingSegments.isNotEmpty())
        require(delaySeconds.isFinite())
        require(remainingSegments.all {
            it.distanceMeters > 0.0 &&
                    it.baseTargetSpeedKmh > 0.0 &&
                    it.targetDurationSeconds > 0.0
        })

        val baseRemainingTime = remainingSegments.sumOf {
            it.targetDurationSeconds
        }

        if (!RECOVERY_ENABLED) {
            return buildRecoveryPlan(
                remainingSegments,
                delaySeconds,
                baseRemainingTime,
                1.0,
                true
            )
        }

        // Temps dont nous disposons réellement pour terminer.
        // Un retard positif réduit ce temps.
        // Une avance négative l'augmente.
        val desiredRemainingTime = baseRemainingTime - delaySeconds

        val minFactor = 1.0 - MAX_SPEED_REDUCTION / 100.0
        val maxFactor = 1.0 + MAX_RECOVERY_INCREASE / 100.0

        fun calculateTime(factor: Double): Double {
            return remainingSegments.sumOf { segment ->
                val speed = minOf(
                    segment.baseTargetSpeedKmh * factor,
                    MAX_TARGET_SPEED_KMH
                )

                segment.distanceMeters / (speed / 3.6)
            }
        }

        val fastestPossibleTime = calculateTime(maxFactor)
        val slowestPossibleTime = calculateTime(minFactor)

        // Impossible de récupérer tout le retard
        // dans les limites autorisées.
        if (desiredRemainingTime < fastestPossibleTime) {
            return buildRecoveryPlan(
                remainingSegments,
                delaySeconds,
                baseRemainingTime,
                maxFactor,
                false
            )
        }

        // Impossible de ralentir suffisamment pour absorber
        // toute l'avance.
        if (desiredRemainingTime > slowestPossibleTime) {
            return buildRecoveryPlan(
                remainingSegments,
                delaySeconds,
                baseRemainingTime,
                minFactor,
                false
            )
        }

        // Recherche du facteur qui permet d'atteindre
        // exactement le temps restant souhaité.
        var low = minFactor
        var high = maxFactor

        repeat(100) {
            val middle = (low + high) / 2.0

            if (calculateTime(middle) > desiredRemainingTime) {
                low = middle
            } else {
                high = middle
            }
        }

        val appliedFactor = (low + high) / 2.0

        return buildRecoveryPlan(
            remainingSegments,
            delaySeconds,
            baseRemainingTime,
            appliedFactor,
            true
        )
    }

    private fun buildRecoveryPlan(
        remainingSegments: List<TargetSegment>,
        delaySeconds: Double,
        baseRemainingTime: Double,
        factor: Double,
        targetRecoverable: Boolean
    ): RecoveryPlan {

        val adjustedSegments = remainingSegments.map { segment ->

            val adjustedSpeed = minOf(
                segment.baseTargetSpeedKmh * factor,
                MAX_TARGET_SPEED_KMH
            )

            val adjustedDuration =
                segment.distanceMeters / (adjustedSpeed / 3.6)

            AdjustedTargetSegment(
                distanceMeters = segment.distanceMeters,
                gradientPercent = segment.gradientPercent,
                baseTargetSpeedKmh = segment.baseTargetSpeedKmh,
                adjustedTargetSpeedKmh = adjustedSpeed,
                baseDurationSeconds = segment.targetDurationSeconds,
                adjustedDurationSeconds = adjustedDuration
            )
        }

        val adjustedRemainingTime = adjustedSegments.sumOf {
            it.adjustedDurationSeconds
        }

        return RecoveryPlan(
            delaySeconds = delaySeconds,
            baseRemainingTimeSeconds = baseRemainingTime,
            adjustedRemainingTimeSeconds = adjustedRemainingTime,
            adjustmentFactor = factor,
            targetRecoverable = targetRecoverable,
            segments = adjustedSegments
        )
    }
}
