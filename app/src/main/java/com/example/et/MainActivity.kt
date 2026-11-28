package com.example.et

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.content.Intent
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.et.ui.theme.ETTheme

// ─── Colores ───────────────────────────────────────────────────────────────────
private val BgDark       = Color(0xFF0D1117)
private val BgCard       = Color(0xFF161B22)
private val TextPrimary  = Color(0xFFE6EDF3)
private val TextMuted    = Color(0xFF8B949E)
private val ColorPPG     = Color(0xFFFF4444)   // Rojo   — cámara
private val ColorSCG     = Color(0xFF58A6FF)   // Azul   — latido
private val ColorBreath  = Color(0xFF3FB950)   // Verde  — respiración
private val ColorOK      = Color(0xFF3FB950)
private val ColorWarn    = Color(0xFFD29922)
private val ColorPanel   = Color(0xFF21262D)

enum class Screen { PROFILE, MEASUREMENT }

// ═══════════════════════════════════════════════════════════════════════════════
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ETTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    ETApp(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
@Composable
fun ETApp(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val profileRepo = remember { ProfileRepository(context) }
    var currentScreen by remember {
        mutableStateOf(if (profileRepo.hasProfile()) Screen.MEASUREMENT else Screen.PROFILE)
    }
    var userProfile by remember { mutableStateOf(profileRepo.loadProfile()) }
    
    // Sesión de calibración del asistente
    val calibrationSession = remember { CalibrationSession() }
    var activeCalibrationStep by remember { mutableStateOf<Int?>(null) }

    fun shareFile(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Compartir JSON de Calibración"))
    }

    AnimatedContent(
        targetState = currentScreen, modifier = modifier,
        transitionSpec = {
            if (targetState == Screen.MEASUREMENT)
                slideInHorizontally { it } + fadeIn() togetherWith slideOutHorizontally { -it } + fadeOut()
            else
                slideInHorizontally { -it } + fadeIn() togetherWith slideOutHorizontally { it } + fadeOut()
        }, label = "nav"
    ) { screen ->
        when (screen) {
            Screen.PROFILE -> ProfileScreen(
                initialProfile = userProfile,
                onProfileSaved = { profile ->
                    userProfile = profile
                    profileRepo.saveProfile(profile)
                    currentScreen = Screen.MEASUREMENT
                },
                calibrationSession = calibrationSession,
                onStartCalibrationCapture = { stepIdx ->
                    activeCalibrationStep = stepIdx
                    currentScreen = Screen.MEASUREMENT
                },
                onExportCalibration = {
                    val file = SessionExporter.exportCalibration(context, userProfile, calibrationSession)
                    if (file != null) shareFile(file)
                }
            )
            Screen.MEASUREMENT -> PpgCaptureScreen(
                userProfile = userProfile,
                onEditProfile = { currentScreen = Screen.PROFILE },
                calibrationStepIndex = activeCalibrationStep,
                onCalibrationCaptureComplete = { stepIdx, ppgData, scgData, breathData, patMs, rpm, ppgBpm, scgBpm ->
                    val step = calibrationSession.steps[stepIdx]
                    step.ppgData = ppgData
                    step.scgData = scgData
                    step.breathData = breathData
                    step.patMs = patMs
                    step.rpm = rpm
                    step.ppgBpm = ppgBpm
                    step.scgBpm = scgBpm
                    step.status = CalibrationStepStatus.COMPLETED
                    
                    activeCalibrationStep = null
                    currentScreen = Screen.PROFILE // Volver al asistente
                }
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Pantalla principal de captura
// ═══════════════════════════════════════════════════════════════════════════════
@Composable
fun PpgCaptureScreen(
    userProfile: UserProfile,
    onEditProfile: () -> Unit,
    calibrationStepIndex: Int? = null,
    onCalibrationCaptureComplete: ((stepIdx: Int, ppgData: List<SensorData>, scgData: List<SensorData>, breathData: List<Float>, patMs: Float, rpm: Float, ppgBpm: Float, scgBpm: Float) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context        = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    // ── Permisos ──────────────────────────────────────────────────────────────
    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                    == PackageManager.PERMISSION_GRANTED
        )
    }

    // ── Estado de captura ─────────────────────────────────────────────────────
    var capturePhase      by remember { mutableStateOf<CapturePhase?>(null) }
    var isActive          by remember { mutableStateOf(false) }
    var recordingComplete by remember { mutableStateOf(false) }
    var exportedFile      by remember { mutableStateOf<File?>(null) }

    var qaErrorMessage    by remember { mutableStateOf<String?>(null) }
    var pendingMeasurementResult by remember { mutableStateOf<DailyMeasurement?>(null) }

    var stabilizationRemaining by remember { mutableIntStateOf(5) }
    var recordingRemaining     by remember { mutableIntStateOf(30) }

    var sampleCount    by remember { mutableIntStateOf(0) }
    var lastPpgValue   by remember { mutableFloatStateOf(0f) }
    var lastHeartValue by remember { mutableFloatStateOf(0f) }
    var lastBreathValue by remember { mutableFloatStateOf(0f) }
    var patResult      by remember { mutableFloatStateOf(-1f) }
    var rpmResult      by remember { mutableFloatStateOf(-1f) }
    var ppgBpmResult   by remember { mutableFloatStateOf(-1f) }
    var scgBpmResult   by remember { mutableFloatStateOf(-1f) }
    var currentFps     by remember { mutableFloatStateOf(0f) }
    var aiStatusCheck  by remember { mutableStateOf<String?>(null) }

    // Buffers visuales — ventana deslizante de 200 puntos
    val ppgWaveBuffer    = remember { mutableStateListOf<Float>() }
    val heartWaveBuffer  = remember { mutableStateListOf<Float>() }
    val breathWaveBuffer = remember { mutableStateListOf<Float>() }

    // Buffers con timestamp para PAT
    val ppgDataFull  = remember { mutableListOf<SensorData>() }
    val scgDataFull  = remember { mutableListOf<SensorData>() }

    // Buffer completo de respiración para RPM
    val breathDataFull = remember { mutableListOf<Float>() }

    val recordingProgress by animateFloatAsState(
        targetValue = if (capturePhase == CapturePhase.RECORDING)
            kotlin.math.max(0f, 1f - (recordingRemaining.toFloat() / 30f)) else 0f,
        animationSpec = tween(500), label = "prog"
    )

    // Preview de la cámara
    val previewView = remember { PreviewView(context) }

    // Acelerómetro
    val accelManager   = remember { AccelerometerManager(context) }
    var scgSampleCount by remember { mutableIntStateOf(0) }

    // Debug logger — escribe CSV a /sdcard/Download/ET_debug/
    val debugLogger = remember { DebugLogger(context) }
    
    val tcamuInference = remember { TcamuInference(context) }

    // Sensor de proximidad — detecta pecho
    val proximityManager = remember { ProximityManager(context) }
    var phoneOnChest by remember { mutableStateOf(false) }

    // Token de cancelación de la sesión actual
    var currentCancelToken by remember { mutableStateOf<CaptureToken?>(null) }

    // Wake locks para control de pantalla
    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    val proximityWakeLock = remember {
        @Suppress("DEPRECATION")
        powerManager.newWakeLock(
            0x00000020, // PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK
            "ET:ProximityWakeLock"
        )
    }
    val wakeUpWakeLock = remember {
        @Suppress("DEPRECATION")
        powerManager.newWakeLock(
            PowerManager.FULL_WAKE_LOCK or
            PowerManager.ACQUIRE_CAUSES_WAKEUP or
            PowerManager.ON_AFTER_RELEASE,
            "ET:WakeUpWakeLock"
        )
    }

    DisposableEffect(Unit) {
        // Iniciar monitor de proximidad inmediatamente
        proximityManager.start { covered ->
            phoneOnChest = covered
        }
        onDispose {
            accelManager.stop()
            debugLogger.cancel()
            tcamuInference.close()
            proximityManager.stop()
            if (proximityWakeLock.isHeld) proximityWakeLock.release()
            if (wakeUpWakeLock.isHeld) wakeUpWakeLock.release()
        }
    }



    // Vibración helper
    fun vibrate(pattern: LongArray = longArrayOf(0, 150, 80, 150)) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, -1)
            }
        }
    }

    // ── cancelCapture ─────────────────────────────────────────────────────────
    fun cancelCapture() {
        currentCancelToken?.cancelled = true   // detiene el analyzer de la cámara
        accelManager.stop()
        debugLogger.cancel()
        if (proximityWakeLock.isHeld) proximityWakeLock.release()

        // Resetear estado a «reposo»
        isActive          = false
        capturePhase      = null
        recordingComplete = false
        sampleCount       = 0
        scgSampleCount    = 0
        lastPpgValue      = 0f
        lastHeartValue    = 0f
        lastBreathValue   = 0f
        patResult         = -1f
        rpmResult         = -1f
        ppgBpmResult      = -1f
        scgBpmResult      = -1f
        currentFps        = 0f
        aiStatusCheck     = null
        ppgWaveBuffer.clear()
        heartWaveBuffer.clear()
        breathWaveBuffer.clear()
        ppgDataFull.clear()
        scgDataFull.clear()
        breathDataFull.clear()
        currentCancelToken = null
        exportedFile      = null
        qaErrorMessage    = null
        pendingMeasurementResult = null
    }

    // ── shareFile ─────────────────────────────────────────────────────────────
    fun shareFile(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Compartir JSON de sesión"))
    }

    // ── startCapture ──────────────────────────────────────────────────────────
    fun startCapture() {
        val token = CaptureToken()
        currentCancelToken = token

        isActive          = true
        sampleCount       = 0
        scgSampleCount    = 0
        patResult         = -1f
        rpmResult         = -1f
        ppgBpmResult      = -1f
        scgBpmResult      = -1f
        currentFps        = 0f
        aiStatusCheck     = null
        ppgWaveBuffer.clear()
        heartWaveBuffer.clear()
        breathWaveBuffer.clear()
        ppgDataFull.clear()
        scgDataFull.clear()
        breathDataFull.clear()
        exportedFile      = null
        recordingComplete = false
        qaErrorMessage    = null
        pendingMeasurementResult = null

        // Apagar la pantalla (si el sensor de proximidad está tapado)
        if (!proximityWakeLock.isHeld) {
            proximityWakeLock.acquire()
        }

        // Iniciar log de depuración
        debugLogger.startSession(userProfile)

        var fpsFrameCount = 0
        var lastFpsTimeMs = System.currentTimeMillis()

        fun updateFps() {
            fpsFrameCount++
            val now = System.currentTimeMillis()
            if (now - lastFpsTimeMs >= 1000L) {
                currentFps = fpsFrameCount.toFloat() * 1000f / (now - lastFpsTimeMs)
                fpsFrameCount = 0
                lastFpsTimeMs = now
            }
        }

        // Acelerómetro: callback con (heartbeat, breathing, timestamp)
        accelManager.start { heartbeat, breathing, timestampNano ->
            scgSampleCount++
            lastHeartValue  = heartbeat
            lastBreathValue = breathing

            val phaseStr = capturePhase?.name ?: "INIT"
            debugLogger.logSample("SCG_HEART", heartbeat, timestampNano, phaseStr)
            debugLogger.logSample("SCG_BREATH", breathing, timestampNano, phaseStr)

            // Solo guardar en fase de grabación
            if (capturePhase == CapturePhase.RECORDING) {
                scgDataFull.add(SensorData(heartbeat, timestampNano))
                breathDataFull.add(breathing)
            }

            // Actualizar buffers visuales cada 3 muestras (~17 Hz)
            if (scgSampleCount % 3 == 0) {
                if (heartWaveBuffer.size  >= 3000) heartWaveBuffer.removeFirst()
                if (breathWaveBuffer.size >= 3000) breathWaveBuffer.removeFirst()
                heartWaveBuffer.add(heartbeat)
                breathWaveBuffer.add(breathing)
            }
        }

        iniciarCamara(
            context             = context,
            lifecycleOwner      = lifecycleOwner,
            previewView         = previewView,
            stabilizationSeconds = 5,
            targetSeconds       = 30,
            cancelToken         = token,
            onStabilizationSample = { sample ->
                updateFps()
                if (ppgWaveBuffer.size >= 3000) ppgWaveBuffer.removeFirst()
                ppgWaveBuffer.add(sample.value)
                lastPpgValue = sample.value
                debugLogger.logSample("PPG", sample.value, sample.timestampNano, "STABILIZING")
            },
            onStabilizationProgress = { remaining ->
                stabilizationRemaining = remaining
            },
            onPhaseChanged = { phase ->
                capturePhase = phase
                if (phase == CapturePhase.COMPLETE) {
                    accelManager.stop()
                    isActive = false
                    recordingComplete = true
                    
                    // Liberar wakelock de proximidad y forzar el encendido de la pantalla
                    if (proximityWakeLock.isHeld) proximityWakeLock.release()
                    wakeUpWakeLock.acquire(3000L) // Despierta la pantalla durante 3s (luego vuelve a normal)
                    
                    // ── Vibración doble al completar ──────────────────────────
                    vibrate(longArrayOf(0, 200, 100, 200))
                    val picosSCG = AnalysisUtils.encontrarPicosSCGFiltrados(scgDataFull)
                    val picosPPG = AnalysisUtils.encontrarPicosPPGFiltrados(ppgDataFull)
                    scgBpmResult = AnalysisUtils.calcularBPM(picosSCG)
                    ppgBpmResult = AnalysisUtils.calcularBPM(picosPPG)

                    patResult = AnalysisUtils.calcularPATManual(scgDataFull, ppgDataFull)
                    rpmResult = AnalysisUtils.calcularRPM(breathDataFull, fs = 17f)
                    Log.d("ET-RES", "PAT=${patResult}ms | RPM=${rpmResult} | SCG=${scgDataFull.size} | PPG=${ppgDataFull.size}")
                    debugLogger.endSession(patResult, rpmResult, ppgDataFull.size, scgDataFull.size, breathDataFull.size)

                    // ── Exportar sesión completa para análisis externo ─────────
                    if (calibrationStepIndex == null) {
                        exportedFile = SessionExporter.export(
                            context       = context,
                            userProfile   = userProfile,
                            ppgData       = ppgDataFull.toList(),
                            scgData       = scgDataFull.toList(),
                            breathData    = breathDataFull.toList(),
                            ppgBpm        = ppgBpmResult,
                            scgBpm        = scgBpmResult,
                            patMs         = patResult,
                            rpm           = rpmResult
                        )
                    } else {
                        onCalibrationCaptureComplete?.invoke(
                            calibrationStepIndex,
                            ppgDataFull.toList(),
                            scgDataFull.toList(),
                            breathDataFull.toList(),
                            patResult,
                            rpmResult,
                            ppgBpmResult,
                            scgBpmResult
                        )
                    }
                }
            },
            onRecordingSample = { sample, remainingSecs ->
                updateFps()
                if (ppgWaveBuffer.size >= 3000) ppgWaveBuffer.removeFirst()
                ppgWaveBuffer.add(sample.value)
                lastPpgValue = sample.value
                ppgDataFull.add(sample)
                debugLogger.logSample("PPG", sample.value, sample.timestampNano, "RECORDING")
                sampleCount++
                recordingRemaining = remainingSecs
            },
            onRecordingComplete = { datos ->
                val chunkSize = datos.size / 3
                val sb = java.lang.StringBuilder()
                sb.append("ONNX: ${tcamuInference.diagnosticInfo}\n\n")
                if (chunkSize > 0) {
                    val predsList = mutableListOf<FloatArray>()
                    val confList = mutableListOf<Float>()
                    for (chunkIdx in 0 until 3) {
                        val start = chunkIdx * chunkSize
                        val end   = if (chunkIdx == 2) datos.size else start + chunkSize

                        val chunkSensorData = datos.subList(start, end)
                        val chunkDatos      = chunkSensorData.map { it.value }
                        val chunkOndaRaw    = SignalUtils.interpolarOnda(chunkDatos, 1000)
                        
                        val ondaMin = chunkOndaRaw.minOrNull() ?: 0f
                        val ondaMax = chunkOndaRaw.maxOrNull() ?: 1f
                        val ondaR   = if (ondaMax - ondaMin > 0) ondaMax - ondaMin else 1f
                        val chunkOnda = FloatArray(1000) { i -> (chunkOndaRaw[i] - ondaMin) / ondaR }

                        // ── Derivadas para el modelo ──────────────────────────────────
                        val d1 = FloatArray(chunkOnda.size - 1) { i -> chunkOnda[i+1] - chunkOnda[i] }
                        val velMedia = if (d1.isNotEmpty()) d1.average().toFloat() else 0f
                        val velStd   = if (d1.isNotEmpty()) kotlin.math.sqrt(d1.map { (it - velMedia) * (it - velMedia) }.average()).toFloat() else 0f
                        val d2 = FloatArray(if (d1.isNotEmpty()) d1.size - 1 else 0) { i -> d1[i+1] - d1[i] }
                        val rigMedia = if (d2.isNotEmpty()) d2.average().toFloat() else 0f
                        val rigStd   = if (d2.isNotEmpty()) kotlin.math.sqrt(d2.map { (it - rigMedia) * (it - rigMedia) }.average()).toFloat() else 0f
                        val amplitud = (chunkOnda.maxOrNull() ?: 0f) - (chunkOnda.minOrNull() ?: 0f)

                        // ── Métricas biológicas por chunk ─────────────────────────────
                        // BPM cámara (PPG detrendado)
                        val picosPPGChunk = AnalysisUtils.encontrarPicosPPGFiltrados(chunkSensorData)
                        val bpmPPGChunk   = AnalysisUtils.calcularBPM(picosPPGChunk)

                        // BPM pecho (SCG sincronizado por tiempo)
                        val tStart      = chunkSensorData.firstOrNull()?.timestampNano ?: 0L
                        val tEnd        = chunkSensorData.lastOrNull()?.timestampNano  ?: Long.MAX_VALUE
                        val scgChunk    = scgDataFull.filter { it.timestampNano in tStart..tEnd }
                        val picosSCGChk = AnalysisUtils.encontrarPicosSCGFiltrados(scgChunk)
                        val bpmSCGChunk = AnalysisUtils.calcularBPM(picosSCGChk)

                        // Respiración (tercio proporcional del buffer)
                        val bChunkSize = breathDataFull.size / 3
                        val breathChunk = if (bChunkSize > 0)
                            breathDataFull.subList(
                                chunkIdx * bChunkSize,
                                if (chunkIdx == 2) breathDataFull.size else (chunkIdx + 1) * bChunkSize
                            ) else emptyList()
                        val rpmChunk = AnalysisUtils.calcularRPM(breathChunk, fs = 17f)

                        // PAT del chunk (sincronizado)
                        val patChunk = AnalysisUtils.calcularPATManual(scgChunk, chunkSensorData)

                        // ── Formato de salida ─────────────────────────────────────────
                        val bpmCamStr   = if (bpmPPGChunk > 0) "${"%.0f".format(bpmPPGChunk)} lpm" else "—"
                        val bpmPechoStr = if (bpmSCGChunk > 0) "${"%.0f".format(bpmSCGChunk)} lpm" else "—"
                        val rpmStr      = if (rpmChunk    > 0) "${"%.0f".format(rpmChunk)} rpm"    else "—"
                        val patStr      = if (patChunk    > 0) "${"%.0f".format(patChunk)} ms"     else "—"

                        sb.append("━━ Segmento ${chunkIdx + 1} · ${chunkIdx * 10}–${(chunkIdx + 1) * 10}s ━━\n")
                        sb.append("📷 Cámara: $bpmCamStr  |  🫀 Pecho: $bpmPechoStr\n")
                        sb.append("🌬 Resp: $rpmStr  |  ⏱ PAT: $patStr\n")

                        val bpmParaIA = if (bpmPPGChunk > 0f && bpmSCGChunk > 0f) {
                            (bpmPPGChunk + bpmSCGChunk) / 2f
                        } else if (bpmPPGChunk > 0f) {
                            bpmPPGChunk
                        } else if (bpmSCGChunk > 0f) {
                            bpmSCGChunk
                        } else {
                            if (ppgBpmResult > 0f) ppgBpmResult else 70f
                        }

                        val rpmParaIA  = if (rpmChunk    > 0) rpmChunk    else if (rpmResult    > 0) rpmResult    else 15f
                        val patParaIA  = if (patChunk    > 0) patChunk    else if (patResult    > 0) patResult    else 220f

                        val ctxMean = floatArrayOf(57.757f, 0.427f, 60.868f, 163.059f, 3f, 0f, 12f, 0f, 88.236f, 15f, 173.613f, 99.392f)
                        val ctxStd  = floatArrayOf(16.617f, 0.494f, 11.905f, 9.541f, 1f, 1f, 1f, 1f, 18.076f, 1f, 52.110f, 2.169f)

                        val rawClinico = floatArrayOf(
                            userProfile.edad.toFloat(), userProfile.sexo.toFloat(),
                            userProfile.peso.toFloat(),  userProfile.altura.toFloat(),
                            3f, 0f, 12f, 0f,
                            bpmParaIA, rpmParaIA, patParaIA,
                            98f
                        )

                        for (i in 0 until 12) {
                            rawClinico[i] = (rawClinico[i] - ctxMean[i]) / ctxStd[i]
                        }

                        val ctx = floatArrayOf(
                            rawClinico[0], rawClinico[1], rawClinico[2], rawClinico[3],
                            rawClinico[4], rawClinico[5], rawClinico[6], rawClinico[7],
                            rawClinico[8], rawClinico[9], rawClinico[10], rawClinico[11],
                            velStd, rigStd, amplitud
                        )

                        try {
                            if (tcamuInference.initError != null) {
                                sb.append("IA: Falló ONNX → ${tcamuInference.initError}\n")
                            } else {
                                val resultPair = tcamuInference.predictPressureWithConfidence(chunkOnda, ctx)
                                if (resultPair != null && resultPair.first.size >= 2) {
                                    val preds = resultPair.first
                                    val conf = resultPair.second
                                    if (preds[0] == -999f) {
                                        sb.append("IA: Falló casteo tensor salida\n")
                                    } else {
                                        predsList.add(preds)
                                        confList.add(conf)
                                        val confEmoji = when {
                                            conf >= 80f -> "🟢"
                                            conf >= 60f -> "🟡"
                                            else -> "🔴"
                                        }
                                        sb.append("🩺 TA: ${"%.1f".format(preds[0])} / ${"%.1f".format(preds[1])} mmHg\n")
                                        sb.append("   $confEmoji Confianza: ${"%.1f".format(conf)}%\n")
                                    }
                                } else {
                                    sb.append("IA: Falló inferencia (sesión nula)\n")
                                }
                            }
                        } catch (e: Exception) {
                            sb.append("IA: Error → ${e.message ?: e.toString()}\n")
                        }
                        sb.append("\n")
                    }
                    
                    // --- QUALITY CONTROL ---
                    val minConf = if (confList.isNotEmpty()) confList.minOrNull() ?: 100f else 0f
                    val sysMin = if (predsList.isNotEmpty()) predsList.minOf { it[0] } else 0f
                    val sysMax = if (predsList.isNotEmpty()) predsList.maxOf { it[0] } else 0f
                    val sysDiff = sysMax - sysMin
                    
                    val bpmDiff = kotlin.math.abs(ppgBpmResult - scgBpmResult)
                    
                    var qcErrorMsg: String? = null
                    if (ppgBpmResult <= 0f || scgBpmResult <= 0f) {
                        qcErrorMsg = "No se detectó un ritmo cardíaco estable en la medición conjunta."
                    } else if (patResult <= 0f) {
                        qcErrorMsg = "No se pudo sincronizar el tiempo de tránsito del pulso (PAT). Revisa la colocación sobre el pecho."
                    } else if (bpmDiff > 20f) {
                        qcErrorMsg = "Discrepancia enorme entre latido en pecho y dedo (${"%.1f".format(bpmDiff)} lpm). Movimiento detectado."
                    } else if (minConf < 60f) {
                        qcErrorMsg = "Confianza de la IA demasiado baja (${"%.1f".format(minConf)}%). Señal ruidosa."
                    } else if (predsList.size > 1 && sysDiff > 15f) {
                        qcErrorMsg = "Fuerte inestabilidad de presión sanguínea durante los 30s (${"%.1f".format(sysDiff)} mmHg diff)."
                    }

                    qaErrorMessage = qcErrorMsg
                    
                    var bestSys = 0f
                    var bestDia = 0f
                    var maxConf = 0f
                    if (predsList.isNotEmpty() && confList.isNotEmpty()) {
                        val maxConfIndex = confList.indices.maxByOrNull { confList[it] } ?: 0
                        bestSys = predsList[maxConfIndex][0]
                        bestDia = predsList[maxConfIndex][1]
                        maxConf = confList[maxConfIndex]
                    }

                    pendingMeasurementResult = DailyMeasurement(
                        systolic = bestSys,
                        diastolic = bestDia,
                        heartRate = if (ppgBpmResult > 0 && scgBpmResult > 0) (ppgBpmResult + scgBpmResult) / 2f else ppgBpmResult,
                        confidence = maxConf,
                        patMs = patResult,
                        qualityStatus = if (qcErrorMsg == null) "OK" else "Rechazado"
                    )

                }
                aiStatusCheck = sb.toString()
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
        if (granted) startCapture()
    }

    // Mantener pantalla encendida mientras la captura está activa
    LaunchedEffect(isActive) {
        val win = (context as? androidx.activity.ComponentActivity)?.window
        if (isActive) {
            win?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            win?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Auto-inicio: cuando el sensor de proximidad detecta el pecho
    // Se usa «key = phoneOnChest» para que se dispare en cada transición false→true
    LaunchedEffect(phoneOnChest) {
        if (phoneOnChest && !isActive && !recordingComplete) {
            if (hasCameraPermission) startCapture()
        }
    }

    // ══════════════════════════════════════════════════════════════════════════
    // DIALOGO QA
    // ══════════════════════════════════════════════════════════════════════════
    if (qaErrorMessage != null) {
        AlertDialog(
            onDismissRequest = { qaErrorMessage = null },
            title = { Text("⚠️ Medida de Baja Calidad", color = ColorWarn, fontWeight = FontWeight.Bold) },
            text = { Text("$qaErrorMessage\n\nPor favor, asegúrate de no moverte y colocar firmemente el móvil en el pecho. ¿Deseas repetir la medición o guardar esta a pesar de la advertencia?", fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = {
                    qaErrorMessage = null
                    cancelCapture()
                    if (hasCameraPermission) startCapture()
                }) {
                    Text("Repetir Ahora", color = ColorPPG, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { qaErrorMessage = null }) {
                    Text("Dejar así", color = TextMuted)
                }
            },
            containerColor = ColorPanel,
            titleContentColor = ColorWarn,
            textContentColor = TextPrimary
        )
    }

    // ══════════════════════════════════════════════════════════════════════════
    // LAYOUT
    // ══════════════════════════════════════════════════════════════════════════
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(BgDark, BgCard, Color(0xFF1A1E25))))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // ── Cabecera ──────────────────────────────────────────────────────────
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Surface(
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(onClick = onEditProfile),
                shape = RoundedCornerShape(20.dp), color = ColorPanel
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("👤", fontSize = 14.sp); Spacer(Modifier.width(6.dp))
                    Text("${userProfile.edad}a · ${userProfile.peso.toInt()}kg · ${userProfile.altura.toInt()}cm",
                        fontSize = 12.sp, color = TextMuted)
                    Spacer(Modifier.width(6.dp)); Text("✏️", fontSize = 11.sp)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Image(
            painter = painterResource(id = R.drawable.logo),
            contentDescription = "E.T. Logo",
            modifier = Modifier.height(48.dp)
        )
        Spacer(Modifier.height(4.dp))
        Text("Estimación de Tensión Arterial", fontSize = 11.sp, color = TextMuted)
        Spacer(Modifier.height(14.dp))

        // ── DOS CÍRCULOS ──────────────────────────────────────────────────────
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Top
        ) {
            // Círculo PPG: preview de la cámara
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(142.dp)
                        .clip(CircleShape)
                        .background(Color.Black)
                        .border(
                            width = if (isActive) 2.5.dp else 1.dp,
                            color = ColorPPG.copy(alpha = if (isActive) 0.9f else 0.3f),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (isActive) {
                        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                        // Overlay de fase
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                            Surface(
                                color = Color.Black.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
                            ) {
                                Text(
                                    text = when (capturePhase) {
                                        CapturePhase.STABILIZING -> "⏱ ${stabilizationRemaining}s"
                                        CapturePhase.RECORDING   -> "● REC"
                                        else -> ""
                                    },
                                    fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    color = when (capturePhase) {
                                        CapturePhase.STABILIZING -> ColorWarn
                                        CapturePhase.RECORDING   -> ColorPPG
                                        else -> Color.Transparent
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                )
                            }
                        }
                    } else if (recordingComplete) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("✅", fontSize = 34.sp)
                            Text("Completo", fontSize = 10.sp, color = ColorOK)
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("📷", fontSize = 34.sp); Spacer(Modifier.height(4.dp))
                            Text("Cámara", fontSize = 11.sp, color = TextMuted)
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text("PPG · Cámara", fontSize = 10.sp, color = TextMuted)
                if (isActive && lastPpgValue > 0f) {
                    val fpsText = if (currentFps > 0f) " · ${currentFps.toInt()} FPS" else ""
                    Text("${"%.0f".format(lastPpgValue)} lum$fpsText", fontSize = 10.sp, color = ColorPPG, fontWeight = FontWeight.SemiBold)
                }
            }

            // Círculo SCG: acelerómetro animado
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ScgCircle(isActive, lastHeartValue, capturePhase, recordingComplete)
                Spacer(Modifier.height(4.dp))
                Text("SCG · Aceleróm.", fontSize = 10.sp, color = TextMuted)
                if (isActive) {
                    Text("💓 ${"%.4f".format(lastHeartValue)}", fontSize = 10.sp, color = ColorSCG, fontWeight = FontWeight.SemiBold)
                    Text("🌬 ${"%.4f".format(lastBreathValue)}", fontSize = 10.sp, color = ColorBreath)
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ── TRES ONDAS EN VIVO ────────────────────────────────────────────────
        if (isActive || recordingComplete) {
            val phase = capturePhase
            val warnOrOk: Color = if (phase == CapturePhase.STABILIZING) ColorWarn else ColorOK

            // 1. Onda PPG (cámara)
            WaveRow(
                label = "PPG · Cámara",
                color = if (phase == CapturePhase.RECORDING) ColorPPG else warnOrOk,
                waveData = ppgWaveBuffer.toList(), isActive = isActive
            )
            Spacer(Modifier.height(8.dp))

            // 2. Onda SCG — latido cardiaco (banda-pass filtrado)
            WaveRow(
                label = "SCG · Latido cardiaco",
                color = if (phase == CapturePhase.RECORDING) ColorSCG else warnOrOk,
                waveData = heartWaveBuffer.toList(), isActive = isActive
            )
            Spacer(Modifier.height(8.dp))

            // 3. Onda de respiración (LPF lento)
            WaveRow(
                label = "SCG · Respiración",
                color = if (phase == CapturePhase.RECORDING) ColorBreath else warnOrOk,
                waveData = breathWaveBuffer.toList(), isActive = isActive
            )
            Spacer(Modifier.height(10.dp))
        }

        // ── ESTADO ────────────────────────────────────────────────────────────
        when {
            capturePhase == CapturePhase.STABILIZING -> {
                Text("Espera: estabilizando filtros...", fontSize = 12.sp, color = ColorWarn)
                Spacer(Modifier.height(4.dp))
            }
            capturePhase == CapturePhase.RECORDING -> {
                LinearProgressIndicator(
                    progress = { recordingProgress },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = ColorPPG, trackColor = ColorPanel
                )
                Spacer(Modifier.height(4.dp))
                Text("Muestras: $sampleCount  ·  Faltan: ~${recordingRemaining}s",
                    fontSize = 11.sp, color = TextMuted)
                Spacer(Modifier.height(8.dp))
            }
            recordingComplete -> {
                // Tarjeta de resultados
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = ColorPanel)
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Resultados de la medición", fontSize = 12.sp,
                            color = TextMuted, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
                        Spacer(Modifier.height(12.dp))

                        if (pendingMeasurementResult != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                Text("Tensión Arterial", fontSize = 14.sp, color = TextMuted)
                                Text(
                                    text = "${"%.1f".format(pendingMeasurementResult!!.systolic)} / ${"%.1f".format(pendingMeasurementResult!!.diastolic)}",
                                    fontSize = 42.sp,
                                    fontWeight = FontWeight.Black,
                                    color = TextPrimary
                                )
                                Text(
                                    text = "mmHg · Confianza: ${"%.1f".format(pendingMeasurementResult!!.confidence)}%",
                                    fontSize = 12.sp,
                                    color = if (pendingMeasurementResult!!.confidence >= 80f) ColorOK else if (pendingMeasurementResult!!.confidence >= 60f) ColorWarn else ColorPPG
                                )
                            }
                            Spacer(Modifier.height(24.dp))
                        }

                        // Fila 1: Latidos
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            ResultMetric(
                                label = "BPM (Cámara)",
                                value = if (ppgBpmResult > 0f) "${"%.1f".format(ppgBpmResult)} lpm" else "—",
                                description = "Tasa de pulso PPG",
                                color = if (ppgBpmResult > 0f) ColorPPG else TextMuted
                            )
                            Box(Modifier.width(1.dp).height(60.dp).background(Color(0xFF30363D)))
                            ResultMetric(
                                label = "BPM (Pecho)",
                                value = if (scgBpmResult > 0f) "${"%.1f".format(scgBpmResult)} lpm" else "—",
                                description = "Tasa acelerómetro",
                                color = if (scgBpmResult > 0f) ColorSCG else TextMuted
                            )
                        }
                        
                        Spacer(Modifier.height(16.dp))
                        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF30363D)))
                        Spacer(Modifier.height(16.dp))

                        // Fila 2: PAT + RPM
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            // PAT
                            ResultMetric(
                                label = "PAT",
                                value = if (patResult > 0f) "${"%.1f".format(patResult)} ms" else "—",
                                description = when {
                                    patResult <= 0f  -> "Sin datos"
                                    patResult < 150f -> "Tensión posib. alta"
                                    patResult > 300f -> "Tensión posib. baja"
                                    else             -> "Rango normal"
                                },
                                color = when {
                                    patResult <= 0f  -> TextMuted
                                    patResult < 150f -> ColorPPG
                                    patResult > 300f -> ColorWarn
                                    else             -> ColorOK
                                }
                            )

                            // Divisor
                            Box(Modifier.width(1.dp).height(60.dp).background(Color(0xFF30363D)))

                            // RPM respiratorio
                            ResultMetric(
                                label = "Respiración",
                                value = if (rpmResult > 0f) "${"%.0f".format(rpmResult)} rpm" else "—",
                                description = when {
                                    rpmResult <= 0f   -> "Sin datos"
                                    rpmResult < 12f   -> "Bradipnea"
                                    rpmResult > 20f   -> "Taquipnea"
                                    else              -> "Rango normal"
                                },
                                color = when {
                                    rpmResult <= 0f  -> TextMuted
                                    rpmResult < 12f || rpmResult > 20f -> ColorWarn
                                    else             -> ColorOK
                                }
                            )
                        }

                        // Check de la IA:
                        if (aiStatusCheck != null) {
                            Spacer(Modifier.height(16.dp))
                            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF30363D)))
                            Spacer(Modifier.height(12.dp))
                            Text(aiStatusCheck ?: "", fontSize = 11.sp, color = ColorOK)
                        }

                        if (exportedFile != null) {
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { shareFile(context, exportedFile!!) },
                                modifier = Modifier.fillMaxWidth().height(40.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = ColorPPG)
                            ) {
                                Text("📤 Compartir Datos (WhatsApp/Email)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (pendingMeasurementResult != null && calibrationStepIndex == null) {
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    val repo = HistoryRepository(context)
                                    repo.saveMeasurement(pendingMeasurementResult!!)
                                    pendingMeasurementResult = null // Ocultar boton tras guardar
                                },
                                modifier = Modifier.fillMaxWidth().height(40.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = ColorSCG)
                            ) {
                                Text("💾 Guardar en Historial Diario", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            else -> {
                // Indicador sensor pecho
                val chestColor = if (phoneOnChest) ColorOK else TextMuted
                val chestIcon  = if (phoneOnChest) "🫀 Pecho detectado" else "📱 Esperando pecho..."
                Text(
                    chestIcon,
                    fontSize = 13.sp, color = chestColor, fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Cubre la cámara con el dedo\ny apoya el teléfono en el pecho.\n5s estabilización · 30s grabación.",
                    fontSize = 12.sp, color = TextMuted, textAlign = TextAlign.Center, lineHeight = 20.sp
                )
                Spacer(Modifier.height(16.dp))
            }
        }

        // ── Botón ──────────────────────────────────────────────────────────────
        Button(
            onClick = {
                when {
                    isActive -> cancelCapture()
                    !isActive && !recordingComplete -> {
                        if (hasCameraPermission) startCapture()
                        else permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                    recordingComplete -> {
                        recordingComplete = false
                        capturePhase = null
                        sampleCount = 0; scgSampleCount = 0
                        lastPpgValue = 0f; lastHeartValue = 0f; lastBreathValue = 0f
                        patResult = -1f; rpmResult = -1f
                        ppgWaveBuffer.clear(); heartWaveBuffer.clear(); breathWaveBuffer.clear()
                        exportedFile = null
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = when {
                    isActive          -> Color(0xFF8B1A1A)  // rojo oscuro — Cancelar
                    recordingComplete -> ColorOK
                    else              -> Color(0xFFDA3633)
                },
                disabledContainerColor = ColorPanel
            ),
            enabled = true
        ) {
            Text(
                text = when {
                    isActive                                  -> "✕  Cancelar"
                    capturePhase == CapturePhase.STABILIZING -> "Estabilizando..."
                    capturePhase == CapturePhase.RECORDING   -> "Grabando..."
                    recordingComplete                         -> "Nueva Medición"
                    else                                      -> "Iniciar Medición"
                },
                fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Componentes
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
fun ResultMetric(label: String, value: String, description: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, fontSize = 10.sp, color = TextMuted, letterSpacing = 0.5.sp)
        Spacer(Modifier.height(2.dp))
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Black, color = color)
        Text(description, fontSize = 9.sp, color = TextMuted, textAlign = TextAlign.Center)
    }
}

@Composable
fun ScgCircle(
    isActive: Boolean,
    lastValue: Float,
    phase: CapturePhase?,
    recordingComplete: Boolean
) {
    val infiniteTransition = rememberInfiniteTransition(label = "scg_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue  = if (isActive) 1.07f else 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "scg_scale"
    )

    Box(
        modifier = Modifier
            .size(142.dp)
            .scale(if (isActive) pulseScale else 1f)
            .clip(CircleShape)
            .background(Brush.radialGradient(
                colors = listOf(ColorSCG.copy(alpha = if (isActive) 0.2f else 0.06f), Color.Transparent)
            ))
            .border(
                width = if (isActive) 2.5.dp else 1.dp,
                color = ColorSCG.copy(alpha = if (isActive) 0.9f else 0.3f),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (isActive) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🫀", fontSize = 30.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = when (phase) {
                        CapturePhase.STABILIZING -> "Calibrando"
                        CapturePhase.RECORDING   -> "● GRABANDO"
                        else -> ""
                    },
                    fontSize = 9.sp, fontWeight = FontWeight.Bold,
                    color = when (phase) {
                        CapturePhase.STABILIZING -> ColorWarn
                        CapturePhase.RECORDING   -> ColorSCG
                        else -> Color.Transparent
                    }
                )
            }
        } else if (recordingComplete) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("✅", fontSize = 34.sp); Text("Completo", fontSize = 10.sp, color = ColorOK)
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🫀", fontSize = 34.sp); Spacer(Modifier.height(4.dp))
                Text("Aceleróm.", fontSize = 11.sp, color = TextMuted)
            }
        }
    }
}

@Composable
fun WaveRow(label: String, color: Color, waveData: List<Float>, isActive: Boolean) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isActive) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(color))
                    Spacer(Modifier.width(5.dp))
                }
                Text(label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = color)
            }
            if (waveData.isNotEmpty())
                Text("${"%.3f".format(waveData.last())}", fontSize = 9.sp, color = TextMuted)
        }
        PpgWaveform(waveData = waveData, maxPoints = 120, lineColor = color, glowColor = color)
    }
}