
package io.hammerhead.karooexttemplate

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.OnNavigationState
import io.hammerhead.karooexttemplate.theme.AppTheme

class MainActivity : ComponentActivity() {

    private lateinit var karooSystem: KarooSystemService

    private var connectionStatus by mutableStateOf("Déconnecté")
    private var navigationStatus by mutableStateOf("Inconnue")

    private var navigationConsumerId: String? = null

    private val preferences by lazy {
        getSharedPreferences("pace_assistant_settings", MODE_PRIVATE)
    }

    private var targetAverageText by mutableStateOf("25,0")
    private var saveMessage by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        targetAverageText = preferences
            .getFloat("target_average_speed", 25.0f)
            .toString()
            .replace('.', ',')

        karooSystem = KarooSystemService(this)

        setContent {
            AppTheme {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Pace Assistant",
                        style = MaterialTheme.typography.headlineSmall
                    )

                    HorizontalDivider()

                    Text(
                        text = "Vitesse moyenne souhaitée",
                        style = MaterialTheme.typography.titleMedium
                    )

                    OutlinedTextField(
                        value = targetAverageText,
                        onValueChange = {
                            targetAverageText = it
                            saveMessage = ""
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Vitesse moyenne (km/h)") },
                        suffix = { Text("km/h") },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal
                        )
                    )

                    Button(
                        onClick = {
                            val speed = targetAverageText
                                .replace(',', '.')
                                .toFloatOrNull()

                            if (speed != null && speed in 1.0f..45.0f) {
                                preferences.edit()
                                    .putFloat("target_average_speed", speed)
                                    .apply()

                                targetAverageText = speed
                                    .toString()
                                    .replace('.', ',')

                                saveMessage = "Vitesse enregistrée !"
                            } else {
                                saveMessage =
                                    "Entre une vitesse comprise entre 1 et 45 km/h."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Enregistrer")
                    }

                    Text(
                        text = saveMessage,
                        color = MaterialTheme.colorScheme.primary
                    )

                    HorizontalDivider()

                    Text(
                        text = "État du système",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Text("Connexion : $connectionStatus")
                    Text("Navigation : $navigationStatus")
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()

        karooSystem.connect {
            runOnUiThread {
                connectionStatus = "Connecté au système Karoo"
            }

            navigationConsumerId = karooSystem.addConsumer<OnNavigationState> { event ->
                runOnUiThread {
                    navigationStatus = event.state.toString()
                }
            }
        }
    }

    override fun onStop() {
        navigationConsumerId?.let {
            karooSystem.removeConsumer(it)
        }

        navigationConsumerId = null

        karooSystem.disconnect()

        connectionStatus = "Déconnecté"

        super.onStop()
    }
}
