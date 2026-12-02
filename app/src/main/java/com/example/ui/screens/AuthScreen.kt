package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PersonOutline
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import com.example.R
import com.example.data.firebase.attemptAutoSignIn
import com.example.data.firebase.onGoogleSignInClicked
import com.example.ui.theme.*

@Composable
fun AuthScreen(
    onAuthSuccess: () -> Unit,
    onContinueAsGuest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var isAutoSignInRunning by remember { mutableStateOf(true) }
    var isGoogleSignInLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            onAuthSuccess = {
                isAutoSignInRunning = false
                onAuthSuccess()
            },
            onUnauthenticated = {
                isAutoSignInRunning = false
            },
            scope = scope
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBlack)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .align(Alignment.Center)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(MaterialTheme.shapes.extraLarge)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_radar_hero),
                        contentDescription = "Football Radar AI visual táctica",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Transparent, ObsidianBlack.copy(alpha = 0.92f))
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(18.dp)
                    ) {
                        Surface(
                            color = DeepEmeraldContainer,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, NeonPitchGreen.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "INTELIGENCIA DEPORTIVA EN TIEMPO REAL",
                                style = MaterialTheme.typography.labelSmall,
                                color = NeonPitchGreen,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "FOOTBALL RADAR AI",
                            style = MaterialTheme.typography.displaySmall,
                            color = CrispWhite
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "Plataforma cuantitativa para seguimiento en vivo, radar probabilístico por ventanas de tiempo y auditoría matemática de Value Bets.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = SlateText
                )
                Spacer(modifier = Modifier.height(18.dp))

                FeatureBullet(
                    icon = Icons.Filled.Radar,
                    title = "Radar Predictivo (3, 5, 10 y 15 min)",
                    subtitle = "Modelos Poisson dinámicos y regresión logística separados por mercado."
                )
                FeatureBullet(
                    icon = Icons.Filled.Bolt,
                    title = "20 Competiciones Reales",
                    subtitle = "5 grandes ligas europeas, copas, UEFA y fútbol chileno con datos en directo."
                )
                FeatureBullet(
                    icon = Icons.Filled.Analytics,
                    title = "Auditoría Brier Score & Log Loss",
                    subtitle = "Guarda localmente en modo invitado o sincroniza en la nube con Google."
                )
                FeatureBullet(
                    icon = Icons.Filled.VerifiedUser,
                    title = "Asistente Gemini Grounded",
                    subtitle = "Interpretación táctica basada exclusivamente en métricas verificadas."
                )
            }

            Column(modifier = Modifier.padding(top = 24.dp)) {
                if (errorMessage != null) {
                    Surface(
                        color = DeepCrimsonContainer,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, CrimsonAlert.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        Text(
                            text = errorMessage!!,
                            style = MaterialTheme.typography.bodyMedium,
                            color = CrimsonAlert,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                Button(
                    onClick = {
                        errorMessage = null
                        isGoogleSignInLoading = true
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = {
                                isGoogleSignInLoading = false
                                onAuthSuccess()
                            },
                            onAuthError = { msg ->
                                isGoogleSignInLoading = false
                                errorMessage = msg
                            },
                            scope = scope,
                            onAuthCancelled = {
                                isGoogleSignInLoading = false
                            }
                        )
                    },
                    enabled = !isAutoSignInRunning && !isGoogleSignInLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NeonPitchGreen,
                        contentColor = ObsidianBlack
                    ),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("google_sign_in_button")
                ) {
                    if (isAutoSignInRunning || isGoogleSignInLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = ObsidianBlack,
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        Text(
                            text = "Continuar con Google",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        errorMessage = null
                        onContinueAsGuest()
                    },
                    enabled = !isGoogleSignInLoading,
                    border = BorderStroke(1.dp, SubtleBorder),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("guest_sign_in_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PersonOutline,
                        contentDescription = null,
                        tint = CrispWhite,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Iniciar como invitado",
                        style = MaterialTheme.typography.titleSmall,
                        color = CrispWhite
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Con Google sincronizas tus predicciones en la nube. Como invitado accedes a todo el análisis en vivo guardando tu historial localmente.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
            }
        }
    }
}

@Composable
private fun FeatureBullet(
    icon: ImageVector,
    title: String,
    subtitle: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            color = TacticalCard,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, SubtleBorder),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = NeonPitchGreen, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = CrispWhite)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = SlateText)
        }
    }
}
