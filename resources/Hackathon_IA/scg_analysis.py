import json
import numpy as np
import scipy.signal as signal

def analizar(ruta):
    print(f"\nAnalizando {ruta}...")
    with open(ruta, 'r', encoding='utf-8') as f:
        content = f.read()
    
    try:
        d = json.loads(content)
    except Exception as e:
        print("Fallo de JSON:", e)
        return
    
    scg_raw = d.get('scg_raw', {})
    if 'values' not in scg_raw:
        print("No hay array SCG (values).")
        return
        
    s_y = scg_raw['values']
    s_t = [t / 1e9 for t in scg_raw['timestamps_nano']]
    
    print(f"  Puntos SCG: {len(s_y)}")
    if len(s_y) < 2: return
    
    dt = np.mean(np.diff(s_t))
    fs = 1.0 / dt if dt > 0 else 0
    print(f"  FS aparente: {fs:.1f} Hz")
    
    y = np.array(s_y)
    
    if fs > 10:
        picos_android = signal.find_peaks(y, distance=8, prominence=0.005)[0]
        print(f"  Picos originales (sin filtro, param actual): {len(picos_android)}")
        
        # Filtro pasabanda 5-25 Hz
        if fs > 40:
            nyq = 0.5 * fs
            low = 5.0 / nyq
            high = min(25.0 / nyq, 0.99)
            b, a = signal.butter(4, [low, high], btype='band')
            y_filt = signal.filtfilt(b, a, y)
            picos_bp = signal.find_peaks(y_filt, distance=fs*0.25, prominence=np.std(y_filt)*0.5)[0]
            print(f"  BP 5-25Hz: {len(picos_bp)} cardiac peaks")
        
        # Filtro savitzky-golay
        w = int(fs * 0.15)
        w = w if w % 2 == 1 else w + 1
        y_suave = signal.savgol_filter(y, window_length=w, polyorder=2)
        y_suave = y_suave - np.mean(y_suave)
        picos_sg = signal.find_peaks(y_suave, distance=fs*0.3, prominence=np.std(y_suave)*0.8)[0]
        print(f"  Savitzky-Golay: {len(picos_sg)} peaks")

analizar(r"c:\Users\Usuario\Downloads\ET_SESION_20260411_012521.json")
