
package io.hammerhead.karooexttemplate.extension

import android.content.Context
import android.graphics.Color
import android.util.Log
import android.widget.RemoteViews
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.DataTypeImpl
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.internal.ViewEmitter
import io.hammerhead.karooext.models.DataType
import io.hammerhead.karooext.models.StreamState
import io.hammerhead.karooext.models.ViewConfig
import io.hammerhead.karooexttemplate.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import io.hammerhead.karooext.models.UpdateGraphicConfig

class TargetSpeedDataType(
    private val karooSystem: KarooSystemService,
    extension: String
) : DataTypeImpl(extension, "target-speed") {

    companion object {
        private const val DEFAULT_TARGET_SPEED = 25.0
        private const val DEFAULT_AVERAGE_SPEED = 25.0

        private const val COLOR_RED = "#DC2626"
        private const val COLOR_ORANGE = "#E5A000"
        private const val COLOR_GREEN = "#16A34A"
        private const val COLOR_BLUE = "#2685D8"
        private const val COLOR_NEUTRAL = "#AAB2BC"
    }

    private val stateLock = Any()

    private var targetSpeedKmh = DEFAULT_TARGET_SPEED
    private var averageSpeedKmh = DEFAULT_AVERAGE_SPEED
    private var delaySeconds = 0.0
    private var routeProgress = 0

    private data class ViewSession(
        val views: RemoteViews,
        val emitter: ViewEmitter,
        val mainScope: CoroutineScope,
        val ioScope: CoroutineScope,
        var actualSpeedKmh: Double? = null
    )

    private data class DisplayState(
        val targetSpeed: Double,
        val averageSpeed: Double,
        val delay: Double,
        val progress: Int
    )

    private val viewSessions = CopyOnWriteArrayList<ViewSession>()

    override fun startStream(emitter: Emitter<StreamState>) {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        val job = scope.launch {
            karooSystem.streamDataFlow(DataType.Type.SPEED).collect { state ->
                when (state) {
                    is StreamState.Streaming -> {
                        val speed = state.dataPoint.singleValue

                        if (speed != null) {
                            val speedKmh = speed * 3.6

                            emitter.onNext(
                                state.copy(
                                    dataPoint = state.dataPoint.copy(
                                        dataTypeId = dataTypeId,
                                        values = mapOf(
                                            DataType.Field.SINGLE to speedKmh
                                        )
                                    )
                                )
                            )
                        } else {
                            emitter.onNext(StreamState.NotAvailable)
                        }
                    }

                    else -> emitter.onNext(state)
                }
            }
        }

        emitter.setCancellable {
            job.cancel()
            scope.cancel()
        }
    }

    fun updatePacingData(
        targetSpeed: Double,
        progress: Double,
        delay: Double = 0.0,
        averageSpeed: Double = DEFAULT_AVERAGE_SPEED
    ) {
        synchronized(stateLock) {
            targetSpeedKmh = targetSpeed.coerceAtLeast(0.0)
            routeProgress = (progress * 1000.0).toInt().coerceIn(0, 1000)
            delaySeconds = delay
            averageSpeedKmh = averageSpeed.coerceAtLeast(0.0)
        }

        Log.d(
            "PaceAssistant",
            "Widget : VC=$targetSpeed, retard=$delay s, moyenne=$averageSpeed, progression=$progress"
        )

        // Chaque mise à jour GPS actualise immédiatement le widget.
        viewSessions.forEach { session ->
            session.mainScope.launch {
                renderWidget(session)
            }
        }
    }

    private fun getDisplayState(): DisplayState {
        return synchronized(stateLock) {
            DisplayState(
                targetSpeed = targetSpeedKmh,
                averageSpeed = averageSpeedKmh,
                delay = delaySeconds,
                progress = routeProgress
            )
        }
    }

    private fun getActualSpeedColor(
        actualSpeed: Double,
        targetSpeed: Double
    ): Int {
        if (targetSpeed <= 0.0) {
            return Color.parseColor(COLOR_NEUTRAL)
        }

        val ratio = actualSpeed / targetSpeed

        return when {
            ratio < 0.90 -> Color.parseColor(COLOR_RED)
            ratio < 0.95 -> Color.parseColor(COLOR_ORANGE)
            ratio <= 1.05 -> Color.parseColor(COLOR_GREEN)
            else -> Color.parseColor(COLOR_BLUE)
        }
    }

    private fun getSpeedStatus(
        actualSpeed: Double,
        targetSpeed: Double
    ): String {
        if (targetSpeed <= 0.0) return "--"

        val ratio = actualSpeed / targetSpeed

        return when {
            ratio < 0.90 -> "sous la\nzone"
            ratio < 0.95 -> "un peu\nlent"
            ratio <= 1.05 -> "dans la\nzone"
            else -> "au-dessus"
        }
    }

    private fun formatDelay(seconds: Double): String {
        val totalSeconds = abs(seconds).toLong()
        val minutes = totalSeconds / 60
        val remainingSeconds = totalSeconds % 60

        val sign = when {
            seconds > 0.0 -> "+"
            seconds < 0.0 -> "-"
            else -> ""
        }

        return String.format(
            Locale.FRANCE,
            "%s%02d:%02d",
            sign,
            minutes,
            remainingSeconds
        )
    }

    private fun renderWidget(session: ViewSession) {
        val state = getDisplayState()
        val actualSpeed = session.actualSpeedKmh
        val views = session.views

        views.setTextViewText(
            R.id.pace_target,
            String.format(Locale.FRANCE, "%.1f", state.targetSpeed)
        )

        views.setTextViewText(
            R.id.pace_delay,
            formatDelay(state.delay)
        )

        views.setTextViewText(
            R.id.pace_average,
            String.format(
                Locale.FRANCE,
                "%.0f km/h",
                state.averageSpeed
            )
        )

        views.setProgressBar(
            R.id.pace_route_progress,
            1000,
            state.progress,
            false
        )

        if (actualSpeed != null) {
            val actualColor = getActualSpeedColor(
                actualSpeed,
                state.targetSpeed
            )

            views.setTextViewText(
                R.id.pace_actual,
                String.format(Locale.FRANCE, "%.1f", actualSpeed)
            )

            views.setTextColor(
                R.id.pace_actual,
                actualColor
            )

            views.setTextViewText(
                R.id.pace_status,
                getSpeedStatus(actualSpeed, state.targetSpeed)
            )

            views.setTextColor(
                R.id.pace_status,
                actualColor
            )

        } else {
            views.setTextViewText(R.id.pace_actual, "--,-")
            views.setTextViewText(R.id.pace_status, "--")

            views.setTextColor(
                R.id.pace_actual,
                Color.parseColor(COLOR_NEUTRAL)
            )

            views.setTextColor(
                R.id.pace_status,
                Color.parseColor(COLOR_NEUTRAL)
            )
        }

        session.emitter.updateView(views)
    }

    override fun startView(
        context: Context,
        config: ViewConfig,
        emitter: ViewEmitter
    ) {
        Log.d(
            "PaceAssistant",
            "Création du widget graphique - aperçu=${config.preview}, taille=${config.viewSize}"
        )

        emitter.onNext(UpdateGraphicConfig(showHeader = false))

        val views = RemoteViews(
            context.packageName,
            R.layout.pace_widget
        )

        val session = ViewSession(
            views = views,
            emitter = emitter,
            mainScope = CoroutineScope(
                SupervisorJob() + Dispatchers.Main.immediate
            ),
            ioScope = CoroutineScope(
                SupervisorJob() + Dispatchers.IO
            )
        )

        viewSessions.add(session)

        // Affichage initial.
        session.mainScope.launch {
            renderWidget(session)
        }

        // Flux indépendant pour la vitesse réelle.
        val job = session.ioScope.launch {
            karooSystem.streamDataFlow(DataType.Type.SPEED).collect { state ->

                val speedKmh = when (state) {
                    is StreamState.Streaming -> {
                        state.dataPoint.singleValue?.times(3.6)
                    }

                    else -> null
                }

                // Toute modification graphique se fait sur le thread principal.
                session.mainScope.launch {
                    session.actualSpeedKmh = speedKmh
                    renderWidget(session)
                }
            }
        }

        emitter.setCancellable {
            job.cancel()
            session.ioScope.cancel()
            session.mainScope.cancel()

            viewSessions.remove(session)

            Log.d(
                "PaceAssistant",
                "Widget graphique arrêté"
            )
        }
    }
}
