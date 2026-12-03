
package io.hammerhead.karooexttemplate.extension

import kotlin.math.*

data class RoutePoint(
    val latitude: Double,
    val longitude: Double
)

object PolylineDecoder {

    /**
     * Décode une polyline Google.
     * Precision 5 = coordonnées GPS classiques.
     */
    fun decode(
        encoded: String,
        precision: Int = 5
    ): List<RoutePoint> {

        require(precision in 0..10) {
            "Précision invalide."
        }

        val points = mutableListOf<RoutePoint>()

        var index = 0
        var latitude = 0
        var longitude = 0

        val factor = 10.0.pow(precision)

        while (index < encoded.length) {

            val latResult = decodeValue(encoded, index)
            index = latResult.second
            latitude += latResult.first

            val lngResult = decodeValue(encoded, index)
            index = lngResult.second
            longitude += lngResult.first

            val lat = latitude / factor
            val lng = longitude / factor

            require(lat in -90.0..90.0) {
                "Latitude invalide : $lat"
            }

            require(lng in -180.0..180.0) {
                "Longitude invalide : $lng"
            }

            points.add(
                RoutePoint(
                    latitude = lat,
                    longitude = lng
                )
            )
        }

        return points
    }

    private fun decodeValue(
        encoded: String,
        startIndex: Int
    ): Pair<Int, Int> {

        var index = startIndex
        var result = 0
        var shift = 0

        while (true) {

            require(index < encoded.length) {
                "Polyline incomplète."
            }

            val value = encoded[index++].code - 63

            require(value in 0..63) {
                "Caractère invalide dans la polyline."
            }

            result = result or ((value and 0x1F) shl shift)

            if (value < 0x20) {
                break
            }

            shift += 5

            require(shift <= 30) {
                "Valeur polyline trop importante."
            }
        }

        val decoded = if ((result and 1) != 0) {
            (result shr 1).inv()
        } else {
            result shr 1
        }

        return Pair(decoded, index)
    }

    fun calculateDistanceMeters(
        points: List<RoutePoint>
    ): Double {

        if (points.size < 2) return 0.0

        var distance = 0.0

        for (i in 0 until points.size - 1) {
            distance += distanceBetween(
                points[i],
                points[i + 1]
            )
        }

        return distance
    }

    private fun distanceBetween(
        a: RoutePoint,
        b: RoutePoint
    ): Double {

        val earthRadius = 6371000.0

        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)

        val deltaLat = Math.toRadians(
            b.latitude - a.latitude
        )

        val deltaLng = Math.toRadians(
            b.longitude - a.longitude
        )

        val h =
            sin(deltaLat / 2).pow(2) +
                    cos(lat1) * cos(lat2) *
                    sin(deltaLng / 2).pow(2)

        return 2 * earthRadius *
                asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
