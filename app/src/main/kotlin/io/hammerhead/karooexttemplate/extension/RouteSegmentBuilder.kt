
package io.hammerhead.karooexttemplate.extension

import kotlin.math.roundToInt

/**
 * Construit des portions de parcours à partir du profil altimétrique.
 */
object RouteSegmentBuilder {

    private const val DEFAULT_SEGMENT_LENGTH = 500.0

    /**
     * Construit des portions de distance fixe.
     *
     * Les altitudes sont lissées sur une fenêtre de 50 mètres
     * afin de limiter les variations trop brutales.
     */
    fun buildSegments(
        elevationPoints: List<ElevationPoint>,
        segmentLengthMeters: Double = DEFAULT_SEGMENT_LENGTH,
        smoothingWindowMeters: Double = 50.0
    ): List<PaceSegment> {

        require(segmentLengthMeters > 0.0) {
            "La longueur des portions doit être positive."
        }

        require(smoothingWindowMeters >= 0.0) {
            "La fenêtre de lissage ne peut pas être négative."
        }

        if (elevationPoints.size < 2) return emptyList()

        val points = elevationPoints.sortedBy {
            it.distanceMeters
        }

        val startDistance = points.first().distanceMeters
        val endDistance = points.last().distanceMeters

        if (endDistance <= startDistance) return emptyList()

        val segments = mutableListOf<PaceSegment>()

        var segmentStart = startDistance

        while (segmentStart < endDistance) {

            val segmentEnd = minOf(
                segmentStart + segmentLengthMeters,
                endDistance
            )

            val startElevation = smoothedElevation(
                points,
                segmentStart,
                smoothingWindowMeters
            )

            val endElevation = smoothedElevation(
                points,
                segmentEnd,
                smoothingWindowMeters
            )

            val distance = segmentEnd - segmentStart
            val elevationDifference = endElevation - startElevation

            val gradient = if (distance > 0.0) {
                elevationDifference / distance * 100.0
            } else {
                0.0
            }

            segments.add(
                PaceSegment(
                    distanceMeters = distance,
                    gradientPercent = gradient
                )
            )

            segmentStart = segmentEnd
        }

        return segments
    }

    /**
     * Calcule une altitude moyenne autour d'une distance donnée.
     */
    private fun smoothedElevation(
        points: List<ElevationPoint>,
        targetDistance: Double,
        windowMeters: Double
    ): Double {

        if (windowMeters <= 0.0) {
            return interpolateElevation(points, targetDistance)
        }

        val halfWindow = windowMeters / 2.0

        val nearbyPoints = points.filter {
            it.distanceMeters >= targetDistance - halfWindow &&
                    it.distanceMeters <= targetDistance + halfWindow
        }

        if (nearbyPoints.isEmpty()) {
            return interpolateElevation(points, targetDistance)
        }

        return nearbyPoints.map {
            it.elevationMeters
        }.average()
    }

    /**
     * Interpole l'altitude si la distance demandée tombe
     * entre deux points du profil.
     */
    private fun interpolateElevation(
        points: List<ElevationPoint>,
        targetDistance: Double
    ): Double {

        if (targetDistance <= points.first().distanceMeters) {
            return points.first().elevationMeters
        }

        if (targetDistance >= points.last().distanceMeters) {
            return points.last().elevationMeters
        }

        for (i in 0 until points.size - 1) {

            val a = points[i]
            val b = points[i + 1]

            if (
                targetDistance >= a.distanceMeters &&
                targetDistance <= b.distanceMeters
            ) {

                val distance = b.distanceMeters - a.distanceMeters

                if (distance <= 0.0) {
                    return a.elevationMeters
                }

                val ratio =
                    (targetDistance - a.distanceMeters) / distance

                return a.elevationMeters +
                        (b.elevationMeters - a.elevationMeters) * ratio
            }
        }

        return points.last().elevationMeters
    }
}
