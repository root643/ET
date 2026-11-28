import vitaldb
import pandas as pd
import numpy as np
from scipy.signal import find_peaks
from sklearn.preprocessing import StandardScaler, MinMaxScaler
import joblib
import time
import logging
import socket # ✅ Añadido para controlar el cuelgue

# Configuración del archivo de log para control offline
logging.basicConfig(
    filename='vitaldb_descargas.log',
    level=logging.INFO,
    format='%(asctime)s - %(levelname)s - %(message)s',
    encoding='utf-8'
)
logging.info("🚀 INICIANDO NUEVA PIPELINE DE DESCARGA DE PACIENTES 🚀")
import socket # ✅ Añadido para controlar el cuelgue

# Forzamos a que, si una descarga tarda más de 45 segundos porque el servidor
# coreano no manda datos, la red dé un "timeout" y salte el paciente automáticamente
# en lugar de quedarse congelado eternamente.
socket.setdefaulttimeout(45)

print("🚀 INICIANDO PIPELINE DE DATOS PARA RED T-CAMU 🚀")

# ==========================================
# 1. CONFIGURACIÓN DEL SISTEMA
# ==========================================
# Las pistas de oro del quirófano
PISTAS = [
    'SNUADC/PLETH',       # Cámara (Luz)
    'SNUADC/ART',         # Tensión Arterial Real
    'SNUADC/ECG_II',      # Electrocardiograma (Marca de salida del corazón)
    'Solar8000/HR',       # Latidos Por Minuto (Monitor)
    'Solar8000/PLETH_SPO2'# Oxígeno en sangre (Monitor)
]

FREC_MUESTREO = 100  # 100 Hz
SEGUNDOS = 10        # Ventanas de 10s
TAM_BLOQUE = FREC_MUESTREO * SEGUNDOS # 1000 puntos

# Buscamos pacientes que tengan TODOS estos sensores conectados
print("Buscando pacientes compatibles en Seúl...")
casos_validos = vitaldb.find_cases(PISTAS)
# EXTRAEMOS EL 100% DE LA BASE DE DATOS MUNDIAL
pacientes_objetivo = casos_validos 
total_pacientes = len(pacientes_objetivo)
print(f"Descargando Volumen Bruto masivo: {total_pacientes} pacientes detectados...")

# ==========================================
# 2. DESCARGA DEL CONTEXTO CLÍNICO (RAMA B)
# ==========================================
print("Descargando perfiles biométricos...")
df_clinico = pd.read_csv('https://api.vitaldb.net/cases')
df_clinico = df_clinico[['caseid', 'age', 'sex', 'height', 'weight']].dropna()
df_clinico['sex'] = df_clinico['sex'].map({'M': 0, 'F': 1}) # Binarización

# Contenedores de la IA
X_ondas = []
Y_tension = []
Z_contexto = []
W_caseids = [] # Contenedor de ID de paciente para evitar data leakage

# ==========================================
# 3. EXTRACCIÓN Y TROCEADO (SLIDING WINDOW)
# ==========================================
inicio_proceso = time.time()
for idx, caseid in enumerate(pacientes_objetivo):
    # Cálculo de progreso, velocidad y ETA
    num_p = idx + 1
    t_actual = time.time()
    t_transcurrido = t_actual - inicio_proceso
    
    if idx > 0:
        vel_pac_min = (idx / t_transcurrido) * 60
        eta_seg = (t_transcurrido / idx) * (total_pacientes - idx)
        eta_str = f"{int(eta_seg // 60)}m {int(eta_seg % 60)}s" if eta_seg > 60 else f"{int(eta_seg)}s"
        estado = f"[{num_p}/{total_pacientes}] 📦 {caseid} | Vel: {vel_pac_min:.1f} pac/min | ETA: {eta_str} | Ventanas extraídas: {len(X_ondas)}"
    else:
        estado = f"[{num_p}/{total_pacientes}] 📦 {caseid} | Ventanas extraídas: {len(X_ondas)}"

    # Verificamos que tenemos los datos físicos de esta persona
    if caseid not in df_clinico['caseid'].values:
        continue
        
    perfil = df_clinico[df_clinico['caseid'] == caseid].iloc[0]
    
    print(f"\r{estado} | 🌐 Descargando de red Server Corea...   ", end="", flush=True)
    
    # Descargamos las ondas a 100Hz de Corea. Añadimos un recolector de errores
    # por si la red se corta temporalmente o los archivos son infinitos.
    try:
        dataset = vitaldb.VitalFile(caseid, PISTAS)
        df_ondas = dataset.to_pandas(PISTAS, interval=1/FREC_MUESTREO)
    except KeyboardInterrupt:
        print("\n\n⏹️ INTERRUPCIÓN MANUAL DETECTADA. Saliendo y guardando todos los datos procesados hasta ahora...")
        logging.warning("⏹️ INTERRUPCIÓN MANUAL DETECTADA por el usuario. Deteniendo bucle general.")
        break
    except Exception as e:
        print(f"\n⚠️ El paciente {caseid} ha fallado ({e}). Su archivo está dañado en VitalDB. Saltando...")
        logging.error(f"Paciente {caseid} fallido por error o timeout (45s): {e}")
        continue
        
    print(f"\r{estado} | ⚙️ Extraiendo ventanas y analizando picos... ", end="", flush=True)
    ventanas_previas = len(X_ondas)
    
    # Saltamos los primeros 10 minutos de cirugía (intubación) para evitar ruido inicial.
    # Usaremos el resto de la cirugía completa para tener mayor variedad de datos.
    MUESTRAS_INICIO = 60000 # 10 minutos a 100 Hz
    if len(df_ondas) <= MUESTRAS_INICIO:
        continue
    df_ondas = df_ondas.iloc[MUESTRAS_INICIO:]
    
    # Rellenamos pequeños huecos por si un sensor parpadeó
    df_ondas.ffill(inplace=True)
    df_ondas.dropna(inplace=True) # Si sigue habiendo vacíos, descartamos la fila
    
    if df_ondas.empty: continue

    pleth_arr = df_ondas['SNUADC/PLETH'].values
    art_arr = df_ondas['SNUADC/ART'].values
    ecg_arr = df_ondas['SNUADC/ECG_II'].values
    hr_arr = df_ondas['Solar8000/HR'].values
    spo2_arr = df_ondas['Solar8000/PLETH_SPO2'].values

    # Extraemos ventanas de 10 segundos a lo largo de toda la cirugía.
    # Desplazamos la ventana TAM_BLOQUE * 3 (30 segundos) en cada iteración
    # para obtener fragmentos variados de distintos momentos temporales.
    PASO = TAM_BLOQUE * 3 
    for i in range(0, len(pleth_arr) - TAM_BLOQUE, PASO):
        win_pleth = pleth_arr[i : i + TAM_BLOQUE]
        win_art = art_arr[i : i + TAM_BLOQUE]
        win_ecg = ecg_arr[i : i + TAM_BLOQUE]
        
        # Ground Truth: Calculamos la tensión real de esta ventana
        sis = np.max(win_art)
        dia = np.min(win_art)
        
        # Filtro médico: Tensiones imposibles significan sensor calibrándose
        if sis > 220 or dia < 40 or sis <= dia + 10:
            continue
            
        # ==========================================
        # 4. EXTRACCIÓN FÍSICA: EL CÁLCULO DEL PAT
        # ==========================================
        # Buscamos los picos del corazón (ECG) y de la sangre en el dedo (PLETH)
        picos_ecg, _ = find_peaks(win_ecg, height=0.5, distance=60)
        picos_pleth, _ = find_peaks(win_pleth, distance=60)
        
        retrasos = []
        for p_ecg in picos_ecg:
            # Encontramos el pico del dedo inmediatamente posterior al latido del pecho
            posteriores = picos_pleth[picos_pleth > p_ecg]
            if len(posteriores) > 0:
                p_pleth = posteriores[0]
                retraso_ms = ((p_pleth - p_ecg) / FREC_MUESTREO) * 1000
                if 100 < retraso_ms < 400: # Rango biológico normal del PAT
                    retrasos.append(retraso_ms)
        
        # Si la señal estaba tan sucia que no sacamos picos limpios, descartamos la ventana
        if len(retrasos) < 3:
            continue
            
        pat_real = np.mean(retrasos)
        
        # ==========================================
        # 5. NORMALIZACIÓN DE LA ONDA (RAMA A)
        # ==========================================
        # Comprimimos la onda para que su valle sea 0 y su pico sea 1.
        # Esto hace que la IA aprenda la "forma" geométrica y no el brillo bruto del flash.
        escalador_onda = MinMaxScaler()
        win_pleth_norm = escalador_onda.fit_transform(win_pleth.reshape(-1, 1)).flatten()
        
        # ==========================================
        # 6. ENSAMBLAJE DEL SÚPER-VECTOR (RAMA B)
        # ==========================================
        bpm_real = np.mean(hr_arr[i : i + TAM_BLOQUE])
        oxigeno_real = np.mean(spo2_arr[i : i + TAM_BLOQUE])
        
        vector_12 = [
            perfil['age'],       # 0: Edad
            perfil['sex'],       # 1: Sexo (0 M, 1 F)
            perfil['weight'],    # 2: Peso kg
            perfil['height'],    # 3: Altura cm
            3,                   # 4: Fitzpatrick Falso (Asiático)
            0,                   # 5: Fuma Falso (No)
            12,                  # 6: Hora Falsa (Mediodía)
            0,                   # 7: Postura Falsa (Tumbado)
            bpm_real,            # 8: LPM (Extraído del monitor)
            15,                  # 9: RPM Falsas (Frecuencia Respiratoria)
            pat_real,            # 10: PAT Físico Real (ECG vs LUZ)
            oxigeno_real         # 11: SpO2 (Extraído del monitor)
        ]
        
        X_ondas.append(win_pleth_norm)
        Y_tension.append([sis, dia])
        Z_contexto.append(vector_12)
        W_caseids.append(caseid)

    # Logging del éxito
    nuevas_ventanas = len(X_ondas) - ventanas_previas
    if nuevas_ventanas > 0:
        logging.info(f"Paciente {caseid} finalizado exitosamente. Ventanas extraídas: {nuevas_ventanas}")
    else:
        logging.warning(f"Paciente {caseid} procesado pero no se obtuvo ninguna ventana válida (filtro picos/presión).")

# ==========================================
# 7. ESCALADO GLOBAL DEL SÚPER-VECTOR Y EXPORTACIÓN
# ==========================================
print("\n¡Extracción finalizada! Procesando matemáticas de escalado...")

X_final = np.array(X_ondas)
Y_final = np.array(Y_tension)
Z_crudo = np.array(Z_contexto)
W_final = np.array(W_caseids)

# Normalizamos el vector clínico para que el Transformador no colapse
escalador_clinico = StandardScaler()
Z_final = escalador_clinico.fit_transform(Z_crudo)

# Guardamos los archivos para los matemáticos (Colab)
np.save("X_ondas_pleth.npy", X_final)
np.save("Y_presiones_reales.npy", Y_final)
np.save("Z_contexto_clinico.npy", Z_final)
np.save("W_identidad_pacientes.npy", W_final)

# ¡GUARDAMOS EL ESCALADOR PARA ANDROID STUDIO! (Vital para el móvil)
joblib.dump(escalador_clinico, 'escalador_medico.pkl')

print("✅ PIPELINE COMPLETADO CON ÉXITO ✅")
print(f"Ventanas perfectas generadas: {len(X_final)}")
print("Archivos listos: X_ondas_pleth.npy, Y_presiones_reales.npy, Z_contexto_clinico.npy, W_identidad_pacientes.npy, escalador_medico.pkl")
