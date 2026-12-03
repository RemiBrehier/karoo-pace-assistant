
package io.hammerhead.karooexttemplate.extension

object PacingCalculatorTest {

    fun run() {
        println("========== TEST PACING ASSISTANT ==========")

        val route = listOf(
            PaceSegment(10000.0, 0.0),
            PaceSegment(5000.0, 4.0),
            PaceSegment(5000.0, 7.0),
            PaceSegment(10000.0, -3.0),
            PaceSegment(10000.0, 1.5)
        )

        val plan = PacingCalculator.calculatePlan(
            segments = route,
            targetAverageKmh = 28.0
        )

        println("MOYENNE DEMANDEE : 28 km/h")
        println("MOYENNE CALCULEE : ${"%.2f".format(plan.achievableAverageKmh)} km/h")
        println("OBJECTIF REALISABLE : ${plan.targetAchievable}")

        println("\n--- PLAN INITIAL ---")

        plan.segments.forEachIndexed { index, segment ->
            println(
                "Portion ${index + 1} : " +
                        "${segment.gradientPercent}% | " +
                        "${"%.2f".format(segment.baseTargetSpeedKmh)} km/h | " +
                        "${"%.1f".format(segment.targetDurationSeconds / 60)} min"
            )
        }

        println("\n========== SCENARIO 1 : AVANCE EN DESCENTE ==========")

        val gainTracker = PacingProgressTracker(plan)

        // Les trois premières portions sont parcourues exactement
        // dans le temps prévu.
        repeat(3) { index ->
            gainTracker.recordCompletedSegment(
                plan.segments[index].targetDurationSeconds
            )
        }

        // La quatrième portion est terminée 40 secondes plus vite.
        gainTracker.recordCompletedSegment(
            plan.segments[3].targetDurationSeconds - 40.0
        )

        printScenario(gainTracker)

        println("\n========== SCENARIO 2 : RETARD EN MONTEE ==========")

        val delayTracker = PacingProgressTracker(plan)

        // Première portion dans le temps prévu.
        delayTracker.recordCompletedSegment(
            plan.segments[0].targetDurationSeconds
        )

        // Deuxième portion : 2 minutes de retard.
        delayTracker.recordCompletedSegment(
            plan.segments[1].targetDurationSeconds + 180.0
        )

        printScenario(delayTracker)

        println("\n========== SCENARIO 3 : AVANCE ET RETARD ==========")

        val mixedTracker = PacingProgressTracker(plan)

        // Première portion dans le temps prévu.
        mixedTracker.recordCompletedSegment(
            plan.segments[0].targetDurationSeconds
        )

        // Deuxième portion : 2 minutes de retard.
        mixedTracker.recordCompletedSegment(
            plan.segments[1].targetDurationSeconds + 120.0
        )

        // Troisième portion dans le temps prévu.
        mixedTracker.recordCompletedSegment(
            plan.segments[2].targetDurationSeconds
        )

        // Quatrième portion : 40 secondes gagnées.
        mixedTracker.recordCompletedSegment(
            plan.segments[3].targetDurationSeconds - 40.0
        )

        printScenario(mixedTracker)

        println("\n========== FIN DES TESTS ==========")
    }

    private fun printScenario(tracker: PacingProgressTracker) {

        val progress = tracker.getProgress()
        val recovery = tracker.getRecoveryPlan()

        println(
            "Portions terminees : " +
                    "${progress.completedSegments}/${progress.totalSegments}"
        )

        println(
            "Temps prevu : " +
                    "${"%.2f".format(progress.plannedElapsedSeconds / 60)} min"
        )

        println(
            "Temps reel : " +
                    "${"%.2f".format(progress.actualElapsedSeconds / 60)} min"
        )

        println(
            "Bilan : " +
                    "${"%.0f".format(progress.delaySeconds)} secondes"
        )

        if (progress.delaySeconds < 0.0) {
            println(
                "RESERVE : ${"%.0f".format(-progress.delaySeconds)} secondes"
            )
        } else if (progress.delaySeconds > 0.0) {
            println(
                "RETARD : ${"%.0f".format(progress.delaySeconds)} secondes"
            )
        } else {
            println("Aucune avance ni aucun retard.")
        }

        println("\n--- NOUVELLES VITESSES CIBLES ---")

        recovery.segments.forEachIndexed { index, segment ->
            println(
                "Portion restante ${index + 1} : " +
                        "${segment.gradientPercent}% | " +
                        "${"%.2f".format(segment.adjustedTargetSpeedKmh)} km/h"
            )
        }

        println(
            "Temps restant recalculé : " +
                    "${"%.2f".format(recovery.adjustedRemainingTimeSeconds / 60)} min"
        )

        println("Objectif récupérable : ${recovery.targetRecoverable}")
        println("Plafond respecté : ${recovery.segments.all { it.adjustedTargetSpeedKmh <= PacingCalculator.MAX_TARGET_SPEED_KMH }}")
    }
}
