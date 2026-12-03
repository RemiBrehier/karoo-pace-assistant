
package io.hammerhead.karooexttemplate.extension

data class PacingProgress(
    val completedSegments: Int,
    val totalSegments: Int,
    val plannedElapsedSeconds: Double,
    val actualElapsedSeconds: Double,
    val delaySeconds: Double,
    val remainingDistanceMeters: Double,
    val currentSegmentIndex: Int,
    val currentSegmentProgress: Double,
    val distanceAlongRouteMeters: Double
)

class PacingProgressTracker(
    private val plan: PacingPlan
) {

    private var completedSegments = 0
    private var plannedElapsedSeconds = 0.0
    private var actualElapsedSeconds = 0.0

    private var distanceAlongRouteMeters = 0.0
    private var lastUpdateElapsedSeconds = 0.0

    private var currentSegmentProgress = 0.0

    private var isStarted = false

    val isFinished: Boolean
        get() = completedSegments >= plan.segments.size

    /**
     * Démarre le chronométrage du parcours.
     */
    fun start() {
        completedSegments = 0
        plannedElapsedSeconds = 0.0
        actualElapsedSeconds = 0.0
        distanceAlongRouteMeters = 0.0
        lastUpdateElapsedSeconds = 0.0
        currentSegmentProgress = 0.0
        isStarted = true
    }

    /**
     * Met à jour la progression à partir de la distance parcourue
     * et du temps écoulé depuis le départ.
     */
    fun updateProgress(
        distanceMeters: Double,
        elapsedSeconds: Double
    ): PacingProgress {

        require(isStarted) {
            "Le suivi du parcours n'a pas encore démarré."
        }

        require(distanceMeters.isFinite() && distanceMeters >= 0.0) {
            "La distance doit être positive et valide."
        }

        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0.0) {
            "Le temps écoulé doit être positif et valide."
        }

        require(elapsedSeconds >= lastUpdateElapsedSeconds) {
            "Le temps écoulé ne peut pas reculer."
        }

        val totalDistance = plan.segments.sumOf {
            it.distanceMeters
        }

        distanceAlongRouteMeters = distanceMeters.coerceIn(
            0.0,
            totalDistance
        )

        actualElapsedSeconds = elapsedSeconds
        lastUpdateElapsedSeconds = elapsedSeconds

        var remainingDistanceToProcess = distanceAlongRouteMeters
        var plannedTime = 0.0
        var currentIndex = 0
        var progressInSegment = 0.0

        for ((index, segment) in plan.segments.withIndex()) {

            if (remainingDistanceToProcess >= segment.distanceMeters) {

                plannedTime += segment.targetDurationSeconds
                remainingDistanceToProcess -= segment.distanceMeters
                currentIndex = index + 1

            } else {

                currentIndex = index

                progressInSegment = (
                        remainingDistanceToProcess / segment.distanceMeters
                        ).coerceIn(0.0, 1.0)

                plannedTime +=
                    segment.targetDurationSeconds * progressInSegment

                break
            }
        }

        completedSegments = currentIndex.coerceAtMost(
            plan.segments.size
        )

        currentSegmentProgress = progressInSegment

        plannedElapsedSeconds = plannedTime

        val finished = isFinished

        return getProgress(
            currentSegmentIndex = if (finished) {
                plan.segments.size - 1
            } else {
                currentIndex
            },
            currentSegmentProgress = if (finished) {
                1.0
            } else {
                progressInSegment
            }
        )
    }

    /**
     * Retourne l'état actuel du pacing.
     */
    fun getProgress(): PacingProgress {

        val currentIndex = completedSegments.coerceAtMost(
            plan.segments.size - 1
        )

        return getProgress(
            currentSegmentIndex = currentIndex,
            currentSegmentProgress = if (isFinished) {
                1.0
            } else {
                currentSegmentProgress
            }
        )
    }

    private fun getProgress(
        currentSegmentIndex: Int,
        currentSegmentProgress: Double
    ): PacingProgress {

        val delay = actualElapsedSeconds - plannedElapsedSeconds

        val remainingDistance = (
                plan.segments.sumOf { it.distanceMeters } -
                        distanceAlongRouteMeters
                ).coerceAtLeast(0.0)

        return PacingProgress(
            completedSegments = completedSegments,
            totalSegments = plan.segments.size,
            plannedElapsedSeconds = plannedElapsedSeconds,
            actualElapsedSeconds = actualElapsedSeconds,
            delaySeconds = delay,
            remainingDistanceMeters = remainingDistance,
            currentSegmentIndex = currentSegmentIndex,
            currentSegmentProgress = currentSegmentProgress,
            distanceAlongRouteMeters = distanceAlongRouteMeters
        )
    }

    /**
     * Ancienne méthode conservée pour compatibilité avec les tests.
     */
    fun recordCompletedSegment(
        actualDurationSeconds: Double
    ): PacingProgress {

        require(!isFinished) {
            "Toutes les portions du parcours sont déjà terminées."
        }

        require(
            actualDurationSeconds.isFinite() &&
                    actualDurationSeconds > 0.0
        ) {
            "La durée réelle doit être positive et valide."
        }

        val completedSegment = plan.segments[completedSegments]

        plannedElapsedSeconds += completedSegment.targetDurationSeconds
        actualElapsedSeconds += actualDurationSeconds

        completedSegments++

        distanceAlongRouteMeters += completedSegment.distanceMeters

        currentSegmentProgress = 0.0
        lastUpdateElapsedSeconds = actualElapsedSeconds

        isStarted = true

        return getProgress()
    }

    /**
     * Calcule les vitesses adaptées sur les portions restantes.
     * La portion actuelle est tronquée à sa distance réellement restante.
     */
    fun getRecoveryPlan(): RecoveryPlan {

        require(!isFinished) {
            "Il ne reste aucune portion du parcours."
        }

        val remainingSegments = plan.segments
            .drop(completedSegments)
            .mapIndexed { index, segment ->

                if (index == 0) {

                    val remainingFraction = (
                            1.0 - currentSegmentProgress
                            ).coerceIn(0.0, 1.0)

                    TargetSegment(
                        distanceMeters =
                            segment.distanceMeters * remainingFraction,
                        gradientPercent = segment.gradientPercent,
                        baseTargetSpeedKmh = segment.baseTargetSpeedKmh,
                        targetDurationSeconds =
                            segment.targetDurationSeconds * remainingFraction
                    )

                } else {
                    segment
                }
            }
            .filter { it.distanceMeters > 0.0 }

        require(remainingSegments.isNotEmpty()) {
            "Aucune distance restante à recalculer."
        }

        return PacingCalculator.calculateRecoveryPlan(
            remainingSegments = remainingSegments,
            delaySeconds = getProgress().delaySeconds
        )
    }
}
