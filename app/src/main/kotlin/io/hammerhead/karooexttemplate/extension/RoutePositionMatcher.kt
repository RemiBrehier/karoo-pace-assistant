
package io.hammerhead.karooexttemplate.extension

import kotlin.math.*

data class RouteMatch(
    val distanceAlongRouteMeters: Double,
    val distanceFromRouteMeters: Double,
    val segmentIndex: Int
)

class RoutePositionMatcher(
    private val routePoints: List<RoutePoint>,
    routeDistanceMeters: Double? = null,
    private val maxDistanceFromRouteMeters: Double = 50.0,
    private val backwardSearchSegments: Int = 2,
    private val forwardSearchSegments: Int = 6
) {

    private val cumulativeDistances = mutableListOf<Double>()
    private val distanceScale: Double

    private var lastSegmentIndex = 0
    private var lastDistanceAlongRoute = 0.0

    init {
        require(routePoints.size >= 2) {
            "La trace doit contenir au moins deux points."
        }

        cumulativeDistances.add(0.0)

        for (i in 0 until routePoints.size - 1) {
            val distance = PolylineDecoder.calculateDistanceMeters(
                listOf(routePoints[i], routePoints[i + 1])
            )

            cumulativeDistances.add(
                cumulativeDistances.last() + distance
            )
        }

        val gpsDistance = cumulativeDistances.last()

        distanceScale =
            if (routeDistanceMeters != null && routeDistanceMeters > 0.0) {
                routeDistanceMeters / gpsDistance
            } else {
                1.0
            }
    }

    fun match(location: RoutePoint): RouteMatch? {

        val firstSegment = max(
            0,
            lastSegmentIndex - backwardSearchSegments
        )

        val lastSegment = min(
            routePoints.size - 2,
            lastSegmentIndex + forwardSearchSegments
        )

        var bestIndex = -1
        var bestDistance = Double.MAX_VALUE
        var bestRouteDistance = 0.0

        for (i in firstSegment..lastSegment) {

            val projection = projectOnSegment(
                location,
                routePoints[i],
                routePoints[i + 1]
            )

            if (projection.distanceMeters < bestDistance) {

                bestDistance = projection.distanceMeters
                bestIndex = i

                val segmentLength =
                    cumulativeDistances[i + 1] -
                            cumulativeDistances[i]

                bestRouteDistance =
                    (cumulativeDistances[i] +
                            segmentLength * projection.progress) * distanceScale
            }
        }

        if (bestIndex < 0 ||
            bestDistance > maxDistanceFromRouteMeters
        ) {
            return null
        }

        // Empêche les imprécisions GPS de faire reculer la progression.
        val correctedDistance = max(
            lastDistanceAlongRoute,
            bestRouteDistance
        )

        lastSegmentIndex = max(lastSegmentIndex, bestIndex)
        lastDistanceAlongRoute = correctedDistance

        return RouteMatch(
            distanceAlongRouteMeters = correctedDistance,
            distanceFromRouteMeters = bestDistance,
            segmentIndex = bestIndex
        )
    }

    fun reset() {
        lastSegmentIndex = 0
        lastDistanceAlongRoute = 0.0
    }

    private data class Projection(
        val progress: Double,
        val distanceMeters: Double
    )

    private fun projectOnSegment(
        point: RoutePoint,
        start: RoutePoint,
        end: RoutePoint
    ): Projection {

        val earthRadius = 6371000.0
        val referenceLatitude = Math.toRadians(point.latitude)
        val longitudeScale = cos(referenceLatitude)

        fun toXY(p: RoutePoint): Pair<Double, Double> {
            val x = Math.toRadians(p.longitude) *
                    earthRadius * longitudeScale

            val y = Math.toRadians(p.latitude) * earthRadius

            return Pair(x, y)
        }

        val p = toXY(point)
        val a = toXY(start)
        val b = toXY(end)

        val dx = b.first - a.first
        val dy = b.second - a.second

        val lengthSquared = dx * dx + dy * dy

        if (lengthSquared < 0.0001) {
            return Projection(
                progress = 0.0,
                distanceMeters = hypot(
                    p.first - a.first,
                    p.second - a.second
                )
            )
        }

        val t = (
                (p.first - a.first) * dx +
                        (p.second - a.second) * dy
                ) / lengthSquared

        val progress = t.coerceIn(0.0, 1.0)

        val projectedX = a.first + progress * dx
        val projectedY = a.second + progress * dy

        val distance = hypot(
            p.first - projectedX,
            p.second - projectedY
        )

        return Projection(
            progress = progress,
            distanceMeters = distance
        )
    }
}
