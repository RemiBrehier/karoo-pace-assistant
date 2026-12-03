package io.hammerhead.karooexttemplate.extension

import android.os.SystemClock
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooext.models.OnLocationChanged
import java.util.Locale
import android.content.Intent
import io.hammerhead.karooexttemplate.MainActivity

class TemplateExtension : KarooExtension("pace-assistant", "0.1.0") {

    companion object {
        private const val DEFAULT_TARGET_AVERAGE_SPEED_KMH = 25.0
        private const val SEGMENT_LENGTH_METERS = 250.0
        private const val SMOOTHING_WINDOW_METERS = 50.0
    }

    private var targetAverageSpeedKmh = DEFAULT_TARGET_AVERAGE_SPEED_KMH

    private fun loadTargetAverageSpeed(): Double {
        val savedSpeed = getSharedPreferences(
            "pace_assistant_settings",
            MODE_PRIVATE
        ).getFloat(
            "target_average_speed",
            DEFAULT_TARGET_AVERAGE_SPEED_KMH.toFloat()
        ).toDouble()

        return if (savedSpeed in 1.0..45.0) {
            savedSpeed
        } else {
            DEFAULT_TARGET_AVERAGE_SPEED_KMH
        }
    }

    private val karooSystem by lazy {
        KarooSystemService(this)
    }

    // Instance du widget conservée
    private val targetSpeedDataType by lazy {
        TargetSpeedDataType(karooSystem, extension)
    }

    // Suivi du parcours
    private var routePositionMatcher: RoutePositionMatcher? = null
    private var pacingProgressTracker: PacingProgressTracker? = null
    private var currentPacingPlan: PacingPlan? = null
    private var routeStartElapsedRealtimeMs: Long? = null

    override val types by lazy {
        listOf(targetSpeedDataType)
    }

    override fun onBonusAction(actionId: String) {
        when (actionId) {
            "configure" -> {
                Log.d("PaceAssistant", "Ouverture de la configuration")

                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

                startActivity(intent)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        Log.d("PaceAssistant", "Initialisation de Pace Assistant")

        karooSystem.connect {
            Log.d("PaceAssistant", "Connexion au système Karoo établie")

            // -------------------------------------------------
            // ÉCOUTE DES ÉVÉNEMENTS DE NAVIGATION
            // -------------------------------------------------

            karooSystem.addConsumer<OnNavigationState>(
                params = OnNavigationState.Params,
                onError = { error ->
                    Log.e("PaceAssistant", "Erreur navigation : $error")
                },
                onComplete = {
                    Log.d("PaceAssistant", "Flux navigation terminé")
                }
            ) { event ->

                when (val state = event.state) {

                    is OnNavigationState.NavigationState.NavigatingRoute -> {

                        Log.d("PaceAssistant", "PARCOURS : ${state.name}")
                        Log.d("PaceAssistant", "ETAT COMPLET : $state")
                        Log.d("PaceAssistant", "DISTANCE : ${state.routeDistance}")

                        targetAverageSpeedKmh = loadTargetAverageSpeed()

                        Log.d(
                            "PaceAssistant",
                            "VITESSE MOYENNE CONFIGUREE : $targetAverageSpeedKmh km/h"
                        )

                        routePositionMatcher = null
                        pacingProgressTracker = null
                        currentPacingPlan = null
                        routeStartElapsedRealtimeMs = SystemClock.elapsedRealtime()

                        // -----------------------------------------
                        // DÉCODAGE DE LA TRACE GPS
                        // -----------------------------------------

                        try {
                            val routePoints = PolylineDecoder.decode(
                                state.routePolyline
                            )

                            val calculatedDistance =
                                PolylineDecoder.calculateDistanceMeters(routePoints)

                            Log.d("PaceAssistant", "POINTS GPS : ${routePoints.size}")
                            Log.d("PaceAssistant", "DISTANCE CALCULEE : $calculatedDistance m")
                            Log.d("PaceAssistant", "PREMIER POINT GPS : ${routePoints.firstOrNull()}")
                            Log.d("PaceAssistant", "DERNIER POINT GPS : ${routePoints.lastOrNull()}")

                            routePositionMatcher = RoutePositionMatcher(
                                routePoints = routePoints,
                                routeDistanceMeters = state.routeDistance
                            )

                            Log.d("PaceAssistant", "MATCHER GPS INITIALISE")

                        } catch (e: Exception) {
                            Log.e("PaceAssistant", "ERREUR DECODAGE POLYLINE GPS", e)
                        }

                        // -----------------------------------------
                        // DÉCODAGE DU PROFIL ALTIMITÉTRIQUE
                        // -----------------------------------------

                        try {
                            val elevationPolyline = state.routeElevationPolyline

                            Log.d(
                                "PaceAssistant",
                                "POLYLINE ALTITUDE LONGUEUR : ${elevationPolyline?.length ?: 0}"
                            )

                            if (!elevationPolyline.isNullOrEmpty()) {

                                val elevationPoints =
                                    ElevationProfileDecoder.decode(elevationPolyline)

                                Log.d("PaceAssistant", "POINTS ALTITUDE : ${elevationPoints.size}")
                                Log.d("PaceAssistant", "PREMIER POINT ALTITUDE : ${elevationPoints.firstOrNull()}")
                                Log.d("PaceAssistant", "DERNIER POINT ALTITUDE : ${elevationPoints.lastOrNull()}")

                                val minElevation =
                                    elevationPoints.minOf { it.elevationMeters }

                                val maxElevation =
                                    elevationPoints.maxOf { it.elevationMeters }

                                Log.d(
                                    "PaceAssistant",
                                    "ALTITUDE MIN / MAX : $minElevation / $maxElevation m"
                                )

                                // Construction des portions
                                val segments = RouteSegmentBuilder.buildSegments(
                                    elevationPoints = elevationPoints,
                                    segmentLengthMeters = SEGMENT_LENGTH_METERS,
                                    smoothingWindowMeters = SMOOTHING_WINDOW_METERS
                                )

                                Log.d("PaceAssistant", "NOMBRE DE PORTIONS : ${segments.size}")

                                var cumulativeDistance = 0.0

                                val firstSegments = segments.take(10).map { segment ->
                                    val start = cumulativeDistance
                                    cumulativeDistance += segment.distanceMeters

                                    "${start.toInt()}-${cumulativeDistance.toInt()} m : " +
                                            "${"%.2f".format(Locale.US, segment.gradientPercent)} %"
                                }

                                Log.d("PaceAssistant", "PREMIÈRES PORTIONS : $firstSegments")
                                Log.d("PaceAssistant", "DERNIÈRES PORTIONS : ${segments.takeLast(5)}")

                                // Calcul du dénivelé positif et négatif
                                var positiveElevation = 0.0
                                var negativeElevation = 0.0

                                for (segment in segments) {
                                    val elevationChange =
                                        segment.distanceMeters *
                                                segment.gradientPercent / 100.0

                                    if (elevationChange > 0.0) {
                                        positiveElevation += elevationChange
                                    } else {
                                        negativeElevation += -elevationChange
                                    }
                                }

                                val maxClimb =
                                    segments.maxByOrNull { it.gradientPercent }

                                val maxDescent =
                                    segments.minByOrNull { it.gradientPercent }

                                Log.d("PaceAssistant", "PENTE MAX MONTEE : ${maxClimb?.gradientPercent} %")
                                Log.d("PaceAssistant", "PENTE MAX DESCENTE : ${maxDescent?.gradientPercent} %")

                                Log.d(
                                    "PaceAssistant",
                                    "DENIVELE POSITIF ESTIME : ${"%.1f".format(Locale.US, positiveElevation)} m"
                                )

                                Log.d(
                                    "PaceAssistant",
                                    "DENIVELE NEGATIF ESTIME : ${"%.1f".format(Locale.US, negativeElevation)} m"
                                )

                                val totalSegmentDistance =
                                    segments.sumOf { it.distanceMeters }

                                Log.d(
                                    "PaceAssistant",
                                    "DISTANCE TOTALE DES PORTIONS : $totalSegmentDistance m"
                                )

                                // -----------------------------------------
                                // CALCUL DU PLAN DE PACING
                                // -----------------------------------------

                                Log.d("PaceAssistant", "========================================")
                                Log.d("PaceAssistant", "CALCUL DU PLAN DE PACING")
                                Log.d("PaceAssistant", "MOYENNE CIBLE : $targetAverageSpeedKmh km/h")

                                val pacingPlan = PacingCalculator.calculatePlan(
                                    segments = segments,
                                    targetAverageKmh = targetAverageSpeedKmh
                                )

                                currentPacingPlan = pacingPlan

                                val totalHours =
                                    (pacingPlan.totalTargetTimeSeconds / 3600.0).toInt()

                                val totalMinutes =
                                    ((pacingPlan.totalTargetTimeSeconds % 3600.0) / 60.0).toInt()

                                val totalSeconds =
                                    (pacingPlan.totalTargetTimeSeconds % 60.0).toInt()

                                val formattedTime = String.format(
                                    Locale.US,
                                    "%02d:%02d:%02d",
                                    totalHours,
                                    totalMinutes,
                                    totalSeconds
                                )

                                Log.d("PaceAssistant", "MOYENNE DEMANDEE : ${pacingPlan.targetAverageKmh} km/h")

                                Log.d(
                                    "PaceAssistant",
                                    "MOYENNE REALISABLE : ${"%.2f".format(Locale.US, pacingPlan.achievableAverageKmh)} km/h"
                                )

                                Log.d("PaceAssistant", "OBJECTIF ATTEIGNABLE : ${pacingPlan.targetAchievable}")
                                Log.d("PaceAssistant", "TEMPS TOTAL PREVU : $formattedTime")
                                Log.d("PaceAssistant", "NOMBRE DE PORTIONS CALCULEES : ${pacingPlan.segments.size}")

                                // Création du tracker de progression
                                pacingProgressTracker =
                                    PacingProgressTracker(pacingPlan)

                                pacingProgressTracker?.start()

                                Log.d("PaceAssistant", "TRACKER DE PROGRESSION INITIALISE")

                                // Affichage de quelques portions du plan
                                val sampleIndices = mutableListOf<Int>()

                                for (i in 0 until minOf(5, pacingPlan.segments.size)) {
                                    sampleIndices.add(i)
                                }

                                if (pacingPlan.segments.isNotEmpty()) {
                                    sampleIndices.add(pacingPlan.segments.size / 2)
                                }

                                val lastStart =
                                    maxOf(0, pacingPlan.segments.size - 5)

                                for (i in lastStart until pacingPlan.segments.size) {
                                    sampleIndices.add(i)
                                }

                                for (index in sampleIndices.distinct().sorted()) {

                                    val targetSegment = pacingPlan.segments[index]

                                    val startDistance = pacingPlan.segments
                                        .take(index)
                                        .sumOf { it.distanceMeters }

                                    val endDistance =
                                        startDistance + targetSegment.distanceMeters

                                    Log.d(
                                        "PaceAssistant",
                                        "PORTION ${index + 1} : " +
                                                "${startDistance.toInt()}-${endDistance.toInt()} m | " +
                                                "Pente : ${"%.2f".format(Locale.US, targetSegment.gradientPercent)} % | " +
                                                "Vitesse cible : ${"%.2f".format(Locale.US, targetSegment.baseTargetSpeedKmh)} km/h | " +
                                                "Temps : ${"%.1f".format(Locale.US, targetSegment.targetDurationSeconds)} s"
                                    )
                                }

                                Log.d("PaceAssistant", "========================================")

                            } else {
                                Log.w("PaceAssistant", "AUCUN PROFIL ALTIMETRIQUE DISPONIBLE")
                            }

                        } catch (e: Exception) {
                            Log.e("PaceAssistant", "ERREUR DECODAGE OU CALCUL PACING", e)
                        }
                    }

                    else -> {
                        Log.d("PaceAssistant", "ETAT NAVIGATION : $state")
                    }
                }
            }

            // -------------------------------------------------
            // ÉCOUTE DES POSITIONS GPS
            // -------------------------------------------------

            karooSystem.addConsumer<OnLocationChanged>(
                onError = { error ->
                    Log.e("PaceAssistant", "Erreur GPS : $error")
                },
                onComplete = {
                    Log.d("PaceAssistant", "Flux GPS terminé")
                }
            ) { event ->

                val currentLocation = RoutePoint(
                    latitude = event.lat,
                    longitude = event.lng
                )

                val matcher = routePositionMatcher
                val tracker = pacingProgressTracker
                val startTime = routeStartElapsedRealtimeMs

                if (matcher == null || startTime == null) {
                    Log.d("PaceAssistant", "GPS reçu, en attente du parcours")
                    return@addConsumer
                }

                val match = matcher.match(currentLocation)

                if (match == null) {
                    Log.w("PaceAssistant", "POSITION GPS IGNORÉE : trop éloignée de la trace")
                    return@addConsumer
                }

                Log.d(
                    "PaceAssistant",
                    "POSITION SUR TRACE : ${"%.1f".format(Locale.US, match.distanceAlongRouteMeters)} m"
                )

                Log.d(
                    "PaceAssistant",
                    "ECART A LA TRACE : ${"%.1f".format(Locale.US, match.distanceFromRouteMeters)} m"
                )

                if (tracker == null) {
                    Log.d("PaceAssistant", "GPS associé au parcours, en attente du plan de pacing")
                    return@addConsumer
                }

                val elapsedSeconds =
                    (SystemClock.elapsedRealtime() - startTime) / 1000.0

                try {
                    val progress = tracker.updateProgress(
                        distanceMeters = match.distanceAlongRouteMeters,
                        elapsedSeconds = elapsedSeconds
                    )

                    // -----------------------------------------
                    // TRANSMISSION DES DONNÉES AU WIDGET
                    // -----------------------------------------


// -----------------------------------------
// TRANSMISSION DES DONNÉES AU WIDGET
// -----------------------------------------

                    val pacingPlan = currentPacingPlan

                    if (pacingPlan != null && pacingPlan.segments.isNotEmpty()) {

                        val segmentIndex = progress.currentSegmentIndex
                            .coerceIn(0, pacingPlan.segments.lastIndex)

                        // Vitesse initialement prévue pour la portion actuelle
                        val baseTargetSpeed = pacingPlan.segments[segmentIndex]
                            .baseTargetSpeedKmh

                        // Calcul de la vitesse adaptée au retard ou à l'avance
                        val recoveryPlan = if (!tracker.isFinished) {
                            tracker.getRecoveryPlan()
                        } else {
                            null
                        }

                        // Première portion du plan de récupération = portion actuelle
                        val targetSpeed = recoveryPlan
                            ?.segments
                            ?.firstOrNull()
                            ?.adjustedTargetSpeedKmh
                            ?: baseTargetSpeed

                        // Progression globale du parcours
                        val totalDistance = pacingPlan.totalDistanceMeters

                        val globalProgress = if (totalDistance > 0.0) {
                            (progress.distanceAlongRouteMeters / totalDistance)
                                .coerceIn(0.0, 1.0)
                        } else {
                            0.0
                        }

                        // Mise à jour du widget
                        targetSpeedDataType.updatePacingData(
                            targetSpeed = targetSpeed,
                            progress = globalProgress,
                            delay = progress.delaySeconds,
                            averageSpeed = targetAverageSpeedKmh
                        )

                        Log.d(
                            "PaceAssistant",
                            "VC INITIALE : ${"%.1f".format(Locale.US, baseTargetSpeed)} km/h"
                        )

                        Log.d(
                            "PaceAssistant",
                            "VC ADAPTATIVE : ${"%.1f".format(Locale.US, targetSpeed)} km/h"
                        )

                        if (recoveryPlan != null) {
                            Log.d(
                                "PaceAssistant",
                                "FACTEUR ADAPTATION : ${"%.3f".format(Locale.US, recoveryPlan.adjustmentFactor)}"
                            )

                            Log.d(
                                "PaceAssistant",
                                "OBJECTIF RECUPERABLE : ${recoveryPlan.targetRecoverable}"
                            )

                            Log.d(
                                "PaceAssistant",
                                "TEMPS RESTANT AJUSTE : ${"%.1f".format(Locale.US, recoveryPlan.adjustedRemainingTimeSeconds)} s"
                            )
                        }

                        Log.d(
                            "PaceAssistant",
                            "PROGRESSION GLOBALE : ${"%.1f".format(Locale.US, globalProgress * 100.0)} %"
                        )
                    }


                    // -----------------------------------------
                    // AFFICHAGE DE LA PROGRESSION
                    // -----------------------------------------

                    val delay = progress.delaySeconds

                    val delayText = when {
                        delay > 0.0 ->
                            "RETARD : ${"%.1f".format(Locale.US, delay)} s"

                        delay < 0.0 ->
                            "AVANCE : ${"%.1f".format(Locale.US, -delay)} s"

                        else -> "A L'HEURE"
                    }

                    Log.d("PaceAssistant", "========== PROGRESSION PACING ==========")

                    Log.d(
                        "PaceAssistant",
                        "DISTANCE PARCOURUE : ${"%.1f".format(Locale.US, progress.distanceAlongRouteMeters)} m"
                    )

                    Log.d(
                        "PaceAssistant",
                        "PORTION ACTUELLE : ${progress.currentSegmentIndex + 1} / ${progress.totalSegments}"
                    )

                    Log.d(
                        "PaceAssistant",
                        "TEMPS ECOULE : ${"%.1f".format(Locale.US, progress.actualElapsedSeconds)} s"
                    )

                    Log.d(
                        "PaceAssistant",
                        "TEMPS THEORIQUE : ${"%.1f".format(Locale.US, progress.plannedElapsedSeconds)} s"
                    )

                    Log.d("PaceAssistant", delayText)

                    Log.d(
                        "PaceAssistant",
                        "DISTANCE RESTANTE : ${"%.1f".format(Locale.US, progress.remainingDistanceMeters)} m"
                    )

                    Log.d("PaceAssistant", "=========================================")

                } catch (e: Exception) {
                    Log.e("PaceAssistant", "ERREUR MISE A JOUR PROGRESSION", e)
                }
            }
        }
    }

    override fun onDestroy() {
        Log.d("PaceAssistant", "Arrêt de Pace Assistant")

        routePositionMatcher = null
        pacingProgressTracker = null
        currentPacingPlan = null
        routeStartElapsedRealtimeMs = null

        karooSystem.disconnect()

        super.onDestroy()
    }
}
