package com.example.et

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Paleta de colores consistente con la app
private val bgDark = Color(0xFF0D1117)
private val bgCard = Color(0xFF161B22)
private val textPrimary = Color(0xFFE6EDF3)
private val textSecondary = Color(0xFF8B949E)
private val accentBlue = Color(0xFF58A6FF)
private val accentGreen = Color(0xFF3FB950)
private val accentRed = Color(0xFFDA3633)
private val accentOrange = Color(0xFFD29922)
private val inputBg = Color(0xFF0D1117)
private val inputBorder = Color(0xFF30363D)

/**
 * Pantalla de perfil del usuario.
 *
 * Recoge los datos biométricos fijos que el modelo T-CAMU necesita
 * como contexto clínico: edad, sexo, peso, altura y hábito de fumar.
 *
 * @param initialProfile Perfil cargado de SharedPreferences (o por defecto)
 * @param onProfileSaved Callback cuando el usuario guarda el perfil
 */
@Composable
fun ProfileScreen(
    initialProfile: UserProfile,
    onProfileSaved: (UserProfile) -> Unit,
    calibrationSession: CalibrationSession? = null,
    onStartCalibrationCapture: ((Int) -> Unit)? = null,
    onExportCalibration: (() -> Unit)? = null
) {
    // Current Tab: 0 = Profile, 1 = Calibration
    var selectedTab by remember { mutableIntStateOf(0) }

    // Estados editables del formulario
    var edad by remember { mutableStateOf(initialProfile.edad.toString()) }
    var sexo by remember { mutableIntStateOf(initialProfile.sexo) }
    var peso by remember { mutableStateOf(initialProfile.peso.toString()) }
    var altura by remember { mutableStateOf(initialProfile.altura.toString()) }
    var fuma by remember { mutableStateOf(initialProfile.fuma) }

    // Validación en tiempo real
    val edadValid = edad.toIntOrNull()?.let { it in 1..120 } ?: false
    val pesoValid = peso.toFloatOrNull()?.let { it in 20f..300f } ?: false
    val alturaValid = altura.toFloatOrNull()?.let { it in 80f..250f } ?: false
    val allValid = edadValid && pesoValid && alturaValid

    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(bgDark, Color(0xFF161B22), Color(0xFF1A1E25))
                )
            )
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(8.dp))

        // --- Cabecera ---
        Text(
            text = "👤",
            fontSize = 48.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Iniciación",
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = textPrimary,
            letterSpacing = 1.sp
        )
        
        Spacer(modifier = Modifier.height(16.dp))

        // --- Tabs ---
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = Color.Transparent,
            contentColor = accentBlue,
            divider = { HorizontalDivider(color = inputBorder) }
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Mi Perfil", fontWeight = if(selectedTab == 0) FontWeight.Bold else FontWeight.Normal) },
                unselectedContentColor = textSecondary
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Calibrar", fontWeight = if(selectedTab == 1) FontWeight.Bold else FontWeight.Normal) },
                unselectedContentColor = textSecondary
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Historial", fontWeight = if(selectedTab == 2) FontWeight.Bold else FontWeight.Normal) },
                unselectedContentColor = textSecondary
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        if (selectedTab == 0) {
            // ============================================
            // CONTENIDO TAB 0: PERFIL
            // ============================================

        // ============================================
        // SECCIÓN 1: DATOS BIOMÉTRICOS
        // ============================================
        SectionHeader(icon = "📋", title = "Datos Biométricos")

        ProfileCard {
            // Edad
            ProfileTextField(
                label = "Edad",
                value = edad,
                onValueChange = { edad = it },
                suffix = "años",
                isValid = edadValid,
                keyboardType = KeyboardType.Number
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Sexo
            Text(
                text = "Sexo biológico",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = textSecondary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SelectorChip(
                    label = "♂ Masculino",
                    selected = sexo == 0,
                    onClick = { sexo = 0 },
                    modifier = Modifier.weight(1f)
                )
                SelectorChip(
                    label = "♀ Femenino",
                    selected = sexo == 1,
                    onClick = { sexo = 1 },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Peso y Altura en fila
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    ProfileTextField(
                        label = "Peso",
                        value = peso,
                        onValueChange = { peso = it },
                        suffix = "kg",
                        isValid = pesoValid,
                        keyboardType = KeyboardType.Decimal
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    ProfileTextField(
                        label = "Altura",
                        value = altura,
                        onValueChange = { altura = it },
                        suffix = "cm",
                        isValid = alturaValid,
                        keyboardType = KeyboardType.Decimal
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // ============================================
        // SECCIÓN 2: HÁBITOS
        // ============================================
        SectionHeader(icon = "🚬", title = "Hábitos")

        ProfileCard {
            // Fumador
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "¿Fumador/a?",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                        color = textPrimary
                    )
                    Text(
                        text = "Afecta a la rigidez arterial",
                        fontSize = 12.sp,
                        color = textSecondary
                    )
                }
                Switch(
                    checked = fuma,
                    onCheckedChange = { fuma = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = accentOrange,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = Color(0xFF21262D),
                        uncheckedBorderColor = inputBorder
                    )
                )
            }

            AnimatedVisibility(visible = fuma) {
                Text(
                    text = "⚠️ El tabaquismo altera la velocidad de onda de pulso",
                    fontSize = 11.sp,
                    color = accentOrange,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(28.dp))

        // ============================================
        // BOTÓN GUARDAR
        // ============================================
        Button(
            onClick = {
                val profile = UserProfile(
                    edad = edad.toIntOrNull() ?: 30,
                    sexo = sexo,
                    peso = peso.toFloatOrNull() ?: 70f,
                    altura = altura.toFloatOrNull() ?: 170f,
                    fuma = fuma
                )
                onProfileSaved(profile)
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accentGreen,
                disabledContainerColor = Color(0xFF21262D)
            ),
            enabled = allValid
        ) {
            Text(
                text = "Guardar Perfil y Continuar →",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp,
                color = Color.White
            )
        }

        if (!allValid) {
            Text(
                text = "Completa todos los campos correctamente",
                fontSize = 12.sp,
                color = accentRed,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        } else if (selectedTab == 1) {
            // ============================================
            // CONTENIDO TAB 1: CALIBRAR
            // ============================================
            CalibrationWizardTab(
                session = calibrationSession,
                onStartCapture = { stepIdx -> onStartCalibrationCapture?.invoke(stepIdx) },
                onExport = { onExportCalibration?.invoke() }
            )
        } else if (selectedTab == 2) {
            // ============================================
            // CONTENIDO TAB 2: HISTORIAL
            // ============================================
            DailyHistoryTab(context = androidx.compose.ui.platform.LocalContext.current)
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

// ==========================================================================
// COMPONENTES REUTILIZABLES
// ==========================================================================

/**
 * Cabecera de sección con icono y título.
 */
@Composable
private fun SectionHeader(icon: String, title: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = icon, fontSize = 18.sp)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = textPrimary,
            letterSpacing = 0.5.sp
        )
    }
}

/**
 * Tarjeta contenedora para agrupar campos de formulario.
 */
@Composable
private fun ProfileCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = bgCard),
        border = CardDefaults.outlinedCardBorder()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            content = content
        )
    }
}

/**
 * Campo de texto estilizado para datos numéricos del perfil.
 */
@Composable
private fun ProfileTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    suffix: String,
    isValid: Boolean,
    keyboardType: KeyboardType
) {
    Column {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = textSecondary,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            suffix = {
                Text(
                    text = suffix,
                    fontSize = 13.sp,
                    color = textSecondary
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            isError = value.isNotEmpty() && !isValid,
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = textPrimary,
                unfocusedTextColor = textPrimary,
                focusedBorderColor = accentBlue,
                unfocusedBorderColor = inputBorder,
                errorBorderColor = accentRed,
                focusedContainerColor = inputBg,
                unfocusedContainerColor = inputBg,
                cursorColor = accentBlue
            )
        )
    }
}

/**
 * Chip selector para opciones binarias (sexo).
 */
@Composable
private fun SelectorChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accentBlue.copy(alpha = 0.15f) else inputBg,
        border = if (selected) {
            androidx.compose.foundation.BorderStroke(2.dp, accentBlue)
        } else {
            androidx.compose.foundation.BorderStroke(1.dp, inputBorder)
        }
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) accentBlue else textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(vertical = 14.dp)
                .fillMaxWidth()
        )
    }
}

// ==========================================================================
// CALIBRATION WIZARD COMPONENT
// ==========================================================================
@Composable
private fun CalibrationWizardTab(
    session: CalibrationSession?,
    onStartCapture: (Int) -> Unit,
    onExport: () -> Unit
) {
    if (session == null) {
        Text("No hay sesión de calibración inicializada.", color = accentRed)
        return
    }

    Text(
        text = "Genera un archivo de ajuste fino para personalizar T-CAMU a tu biometría.",
        fontSize = 13.sp,
        color = textSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(bottom = 16.dp)
    )

    session.steps.forEachIndexed { index, step ->
        ProfileCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = when(step.status) {
                        CalibrationStepStatus.PENDING -> "⚪"
                        CalibrationStepStatus.MEASURED -> "🟡"
                        CalibrationStepStatus.COMPLETED -> "🟢"
                    },
                    fontSize = 18.sp
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = step.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = textPrimary
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = step.description,
                fontSize = 13.sp,
                color = textSecondary,
                lineHeight = 18.sp
            )

            Spacer(modifier = Modifier.height(16.dp))

            // TextFields para Sistolica y Diastolica (Tensiómetro real)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                var sys by remember(step.sysCuff) { mutableStateOf(step.sysCuff) }
                var dia by remember(step.diaCuff) { mutableStateOf(step.diaCuff) }

                Box(modifier = Modifier.weight(1f)) {
                    ProfileTextField(
                        label = "Sistólica Real",
                        value = sys,
                        onValueChange = { sys = it; step.sysCuff = it },
                        suffix = "mmHg",
                        isValid = sys.isEmpty() || (sys.toIntOrNull()?.let { it in 60..250 } == true),
                        keyboardType = KeyboardType.Number
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    ProfileTextField(
                        label = "Diastólica Real",
                        value = dia,
                        onValueChange = { dia = it; step.diaCuff = it },
                        suffix = "mmHg",
                        isValid = dia.isEmpty() || (dia.toIntOrNull()?.let { it in 30..150 } == true),
                        keyboardType = KeyboardType.Number
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            
            // Botón de captura de la App
            val buttonColor = if (step.ppgData != null) accentGreen else accentBlue
            val buttonText = if (step.ppgData != null) "✓ Datos T-CAMU Listos" else "Capturar Señal T-CAMU (30s)"
            
            Button(
                onClick = { onStartCapture(index) },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = buttonColor)
            ) {
                Text(buttonText, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }

    Spacer(modifier = Modifier.height(24.dp))

    Button(
        onClick = onExport,
        modifier = Modifier.fillMaxWidth().height(56.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = accentOrange),
        enabled = session.isReadyToExport()
    ) {
        Text("Generar Archivo de Calibración", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}
@Composable
fun DailyHistoryTab(context: android.content.Context) {
    val repo = remember { HistoryRepository(context) }
    var history by remember { mutableStateOf(repo.loadHistory()) }

    if (history.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("📭", fontSize = 48.sp)
            Spacer(Modifier.height(16.dp))
            Text("No hay mediciones guardadas.", color = Color(0xFF8B949E), fontSize = 14.sp)
        }
    } else {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Últimas mediciones", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                androidx.compose.material3.TextButton(onClick = {
                    repo.clearHistory()
                    history = emptyList()
                }) {
                    Text("Borrar todo", color = Color(0xFFFF4444), fontSize = 12.sp)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            history.forEach { item ->
                androidx.compose.material3.Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(item.getFormattedDate(), color = Color(0xFF8B949E), fontSize = 12.sp)
                            Text(
                                item.qualityStatus,
                                color = if (item.qualityStatus == "OK") Color(0xFF3FB950) else Color(0xFFFF4444),
                                fontSize = 12.sp, fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                            Column {
                                Text("Tensión Arterial", color = Color(0xFF8B949E), fontSize = 10.sp)
                                Text("${"%.1f".format(item.systolic)} / ${"%.1f".format(item.diastolic)}", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("💓 ${"%.0f".format(item.heartRate)} lpm", color = Color(0xFFFF4444), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text("Confianza: ${"%.1f".format(item.confidence)}%", color = Color(0xFF3FB950), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
