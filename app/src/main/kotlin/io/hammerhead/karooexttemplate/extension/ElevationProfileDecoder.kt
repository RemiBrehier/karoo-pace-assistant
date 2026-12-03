
package io.hammerhead.karooexttemplate.extension

import kotlin.math.pow

data class ElevationPoint(
    val distanceMeters: Double,
    val elevationMeters: Double
)

object ElevationProfileDecoder {

    fun decode(
        encoded: String,
        precision: Int = 1
    ): List<ElevationPoint> {

        require(precision in 0..10) {
            "Précision invalide."
        }

        val points = mutableListOf<ElevationPoint>()

        var index = 0
        var distance = 0
        var elevation = 0

        val factor = 10.0.pow(precision)

        while (index < encoded.length) {

            val distanceResult = decodeValue(encoded, index)
            index = distanceResult.second
            distance += distanceResult.first

            val elevationResult = decodeValue(encoded, index)
            index = elevationResult.second
            elevation += elevationResult.first

            points.add(
                ElevationPoint(
                    distanceMeters = distance / factor,
                    elevationMeters = elevation / factor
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
                "Profil altimétrique incomplet."
            }

            val value = encoded[index++].code - 63

            require(value in 0..63) {
                "Caractère invalide dans le profil."
            }

            result = result or ((value and 0x1F) shl shift)

            if (value < 0x20) break

            shift += 5

            require(shift <= 30) {
                "Valeur trop importante."
            }
        }

        val decoded = if ((result and 1) != 0) {
            (result shr 1).inv()
        } else {
            result shr 1
        }

        return Pair(decoded, index)
    }
}
