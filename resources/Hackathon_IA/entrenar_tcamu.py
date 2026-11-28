import torch
import torch.nn as nn
import torch.optim as optim
from torch.utils.data import Dataset, DataLoader
import numpy as np
from tqdm import tqdm
from sklearn.model_selection import GroupShuffleSplit
import math
import joblib
import warnings
import os

# Silenciamos los warnings de usar numpy puro en inverse_transform del scaler
warnings.filterwarnings('ignore', message='X does not have valid feature names')

# ==========================================
# 0. POSITIONAL ENCODING Y WRAPPER NPU
# ==========================================
class ModelWrapperNPU(nn.Module):
    def __init__(self, red, w_mean, w_std):
        super().__init__()
        self.modelo_base = red
        self.register_buffer('y_m', w_mean)
        self.register_buffer('y_s', w_std)
    def forward(self, o, c):
        return (self.modelo_base(o, c) * self.y_s) + self.y_m

# 0. POSITIONAL ENCODING
# ==========================================
class PositionalEncoding(nn.Module):
    def __init__(self, d_model, max_len=5000):
        super(PositionalEncoding, self).__init__()
        pe = torch.zeros(max_len, d_model)
        position = torch.arange(0, max_len, dtype=torch.float).unsqueeze(1)
        div_term = torch.exp(torch.arange(0, d_model, 2).float() * (-math.log(10000.0) / d_model))
        pe[:, 0::2] = torch.sin(position * div_term)
        pe[:, 1::2] = torch.cos(position * div_term)
        pe = pe.unsqueeze(0)
        self.register_buffer('pe', pe)

    def forward(self, x):
        # x shape: [Batch, SeqLen, EmbeddingDim]
        x = x + self.pe[:, :x.size(1), :]
        return x

# ==========================================
# 1. LA ARQUITECTURA SOTA (T-CAMU)
# ==========================================
class SEBlock1D(nn.Module):
    def __init__(self, canales, reduccion=8):
        super(SEBlock1D, self).__init__()
        self.fc = nn.Sequential(
            nn.Linear(canales, max(1, canales // reduccion), bias=False),
            nn.ReLU(inplace=True),
            nn.Linear(max(1, canales // reduccion), canales, bias=False),
            nn.Sigmoid()
        )

    def forward(self, x):
        # x: [Batch, Canales, Longitud]
        b, c, _ = x.size()
        y = x.view(b, c, -1).mean(dim=2) # Global Average Pooling 1D
        y = self.fc(y).view(b, c, 1)
        return x * y.expand_as(x)

class Inception1D(nn.Module):
    def __init__(self, in_channels, out_channels):
        super(Inception1D, self).__init__()
        # 4 Ramas. Salidas simétricas
        branch_out = out_channels // 4
        
        self.rama_3 = nn.Sequential(
            nn.Conv1d(in_channels, branch_out, kernel_size=3, padding=1),
            nn.BatchNorm1d(branch_out),
            nn.GELU()
        )
        self.rama_7 = nn.Sequential(
            nn.Conv1d(in_channels, branch_out, kernel_size=7, padding=3),
            nn.BatchNorm1d(branch_out),
            nn.GELU()
        )
        self.rama_21 = nn.Sequential(
            nn.Conv1d(in_channels, branch_out, kernel_size=21, padding=10),
            nn.BatchNorm1d(branch_out),
            nn.GELU()
        )
        self.rama_pool = nn.Sequential(
            nn.MaxPool1d(kernel_size=3, stride=1, padding=1),
            nn.Conv1d(in_channels, branch_out, kernel_size=1),
            nn.BatchNorm1d(branch_out),
            nn.GELU()
        )

    def forward(self, x):
        out1 = self.rama_3(x)
        out2 = self.rama_7(x)
        out3 = self.rama_21(x)
        out4 = self.rama_pool(x)
        return torch.cat([out1, out2, out3, out4], 1)

class RedTCAMU(nn.Module):
    def __init__(self):
        super(RedTCAMU, self).__init__()
        
        # MULTI-SCALE CNN (Inception) + SE BLOCK (Ruido/Atencion)
        self.cnn = nn.Sequential(
            Inception1D(in_channels=1, out_channels=64),
            nn.MaxPool1d(kernel_size=4), 
            Inception1D(in_channels=64, out_channels=128),
            SEBlock1D(canales=128),
            nn.MaxPool1d(kernel_size=4) # Reduce onda de 1000 a ~62
        )
        
        # PUENTE RECURRENTE (Analiza flujo anatómico previo al salto Transformer)
        self.bilstm = nn.LSTM(input_size=128, hidden_size=64, num_layers=1, bidirectional=True, batch_first=True)
        
        self.pos_encoder = PositionalEncoding(d_model=128)
        
        capa_encoder = nn.TransformerEncoderLayer(d_model=128, nhead=8, batch_first=True, dropout=0.2)
        self.transformer_onda = nn.TransformerEncoder(capa_encoder, num_layers=6)

        # RAMA B: Vector clínico ampliado a 15 variables (12 Biometricas + 3 Dinámicas)
        self.proyector_tabular = nn.Sequential(
            nn.Linear(15, 64),
            nn.BatchNorm1d(64),
            nn.GELU(),
            nn.Dropout(0.3),
            nn.Linear(64, 128)
        )

        # EL CUELLO: Atención Cruzada
        self.atencion_cruzada = nn.MultiheadAttention(embed_dim=128, num_heads=8, batch_first=True, dropout=0.2)

        # LA CABEZA: Predicción Sistólica y Diastólica
        self.cabeza_final = nn.Sequential(
            nn.Linear(256, 128), # RESNET: 128 (Transformer) + 128 (CNN Pool) = 256
            nn.GELU(),
            nn.Dropout(0.3),
            nn.Linear(128, 2)
        )
        
        # 🚀 FIX NEW TARGET SCALED:
        # Puesto que normalizamos Y_full con StandardScaler, el bias nativo en torno a 0.0 es perfecto.
        # Desactivamos el anchoring histórico [120, 80] porque nos disparaba la predicción a 1900 mmHg.
        pass

    def forward(self, onda_ppg, datos_clinicos):
        # 1. Procesar Onda y Lupa Multi-Scala
        rasgos_onda_raw = self.cnn(onda_ppg)       # [Batch, 128, 62]
        rasgos_onda = rasgos_onda_raw.permute(0, 2, 1) # [Batch, 62, 128]
        
        # 2. Comprensión del Flujo (Bi-LSTM barrido local)
        rasgos_onda, _ = self.bilstm(rasgos_onda)  # -> Sale de vuelta a 128 (64*2 bidireccional)
        
        # 3. Posicionamiento Global y Memoria Fisiológica (Transformer)
        rasgos_onda = self.pos_encoder(rasgos_onda)
        memoria_onda = self.transformer_onda(rasgos_onda)

        # 4. Procesar Contexto Extendido
        contexto = self.proyector_tabular(datos_clinicos).unsqueeze(1) # [Batch, 1, 128]

        # 5. Fusión Final
        fusion_atencion, _ = self.atencion_cruzada(query=contexto, key=memoria_onda, value=memoria_onda)

        # 6. Conexión Residual Larga (ResNet Style)
        # Protege la muesca dicrótica capturada por la CNN pura.
        pool_cnn = rasgos_onda_raw.mean(dim=2) # [Batch, 128]
        fusion_residual = torch.cat([fusion_atencion.squeeze(1), pool_cnn], dim=1) # [Batch, 256]

        # 7. Salida BP
        return self.cabeza_final(fusion_residual)

# ==========================================
# 2. EL PREPARADOR SINTÉTICO (DATA AUGMENTATION)
# ==========================================
class RiesgoClinicoLoss(nn.Module):
    def __init__(self, umbral_alto=140.0, umbral_bajo=90.0, multiplicador=1.5):
        super(RiesgoClinicoLoss, self).__init__()
        self.huber = nn.SmoothL1Loss(reduction='none') # Extraemos la pérdida cruda
        self.umbral_alto = umbral_alto
        self.umbral_bajo = umbral_bajo
        self.multiplicador = multiplicador
        
    def forward(self, prediccion, real, y_mean=0.0, y_std=1.0):
        # Desescalamos a la física real (mmHg) AL VUELO dentro de la función de pérdida 
        # SOLAMENTE para evaluar los umbrales clínicos de peligro reales.
        # El backprop se sigue haciendo sobre la Huber escalada y segura matemáticamente.
        sis_real_fisica = (real[:, 0] * y_std[0]) + y_mean[0]
        dia_real_fisica = (real[:, 1] * y_std[1]) + y_mean[1]
        
        sis_pred_fisica = (prediccion[:, 0] * y_std[0]) + y_mean[0]
        dia_pred_fisica = (prediccion[:, 1] * y_std[1]) + y_mean[1]
        
        # 1. MAP Loss Constraint (El Secreto de la Hemodinámica)
        map_real = dia_real_fisica + (sis_real_fisica - dia_real_fisica) / 3.0
        map_pred = dia_pred_fisica + (sis_pred_fisica - dia_pred_fisica) / 3.0
        
        # Se divide entre la desviación media para llevarlo a la escala matemática de target < 1.0
        loss_map = torch.nn.functional.l1_loss(map_pred, map_real) / y_std.mean()
        
        # Castigo asimétrico: Le damos un 50% más de importancia a acertar la Diastólica (índice 1)
        loss_sis = self.huber(prediccion[:, 0], real[:, 0])
        loss_dia = self.huber(prediccion[:, 1], real[:, 1]) * 1.5 
        
        loss_bruta = torch.stack([loss_sis, loss_dia], dim=1)
        
        pesos = torch.ones_like(sis_real_fisica)
        pesos_criticos = (sis_real_fisica > self.umbral_alto) | (sis_real_fisica < self.umbral_bajo)
        pesos[pesos_criticos] = self.multiplicador
        
        pesos = pesos.unsqueeze(1).expand_as(loss_bruta)
        return (loss_bruta * pesos).mean() + (loss_map * 0.5)

class RuidoMovilInjector:
    def __init__(self, escalador=None,
                 prob_onda_ruido=0.3, prob_onda_wander=0.2, prob_onda_spike=0.1, prob_onda_clip=0.1,
                 prob_pat=0.4, ruido_pat_ms=33.3,
                 prob_spo2=0.3, error_spo2_pct=3.0,
                 prob_lpm=0.3, error_lpm=5.0):
        self.escalador = escalador
        self.factor_ruido = 1.0 # Control del Curriculum Learning
        
        # Parámetros Onda (Cámara/Dedo)
        self.prob_onda_ruido = prob_onda_ruido
        self.prob_onda_wander = prob_onda_wander
        self.prob_onda_spike = prob_onda_spike
        self.prob_onda_clip = prob_onda_clip
        # Parámetros Vector Clínico
        self.prob_pat = prob_pat
        self.ruido_pat_ms = ruido_pat_ms
        self.prob_spo2 = prob_spo2
        self.error_spo2_pct = error_spo2_pct
        self.prob_lpm = prob_lpm
        self.error_lpm = error_lpm

    def set_epoch(self, epoch, start_noise=10, max_noise_epoch=50):
        if epoch < start_noise:
            self.factor_ruido = 0.0
        elif epoch >= max_noise_epoch:
            self.factor_ruido = 1.0
        else:
            self.factor_ruido = (epoch - start_noise) / (max_noise_epoch - start_noise)

    def aplicar_onda(self, onda_x):
        if self.factor_ruido == 0.0:
            return onda_x
            
        # 1. Ruido Gaussiano (Sensores de Android malos, ISO de la cámara)
        if torch.rand(1).item() < (self.prob_onda_ruido * self.factor_ruido):
            ruido = torch.randn_like(onda_x) * 0.05
            onda_x = onda_x + ruido
            
        # 2. Baseline Wander (Respiración, presión variable sobre el flash)
        if torch.rand(1).item() < (self.prob_onda_wander * self.factor_ruido):
            seno = torch.sin(torch.linspace(0, 3.14, onda_x.size(1))) * 0.1
            onda_x = onda_x + seno.unsqueeze(0)
            
        # 3. Spikes (Motion Artifacts, dedo resbalando levemente sobre lente)
        if torch.rand(1).item() < (self.prob_onda_spike * self.factor_ruido):
            num_spikes = torch.randint(1, 4, (1,)).item()
            for _ in range(num_spikes):
                idx_ruido = torch.randint(0, onda_x.size(1), (1,)).item()
                onda_x[0, idx_ruido] += (torch.rand(1).item() * 0.6 - 0.3)
                
        # 4. Saturación / Clipping (Luz devuelta excesiva al sensor o hiperpresión)
        if torch.rand(1).item() < (self.prob_onda_clip * self.factor_ruido):
            limite = 0.85 + (torch.rand(1).item() * 0.1) # Corta entre 0.85 y 0.95
            onda_x = torch.clamp(onda_x, max=limite)
            
        return onda_x
            
        return onda_x
        
    def aplicar_contexto(self, contexto_x):
        if self.escalador is None or self.factor_ruido == 0.0:
            return contexto_x
            
        # Convertimos 1D a 2D para que sklearn no se queje
        ctx_np = contexto_x.numpy().reshape(1, -1)
        
        # Desescalado temporal a medidas físicas de la vida real
        ctx_real = self.escalador.inverse_transform(ctx_np)[0]
        
        # [8] LPM, [10] PAT, [11] SpO2
        
        if torch.rand(1).item() < (self.prob_pat * self.factor_ruido):
            # Añadimos entre -ruido_pat_ms y +ruido_pat_ms
            jitter = (torch.rand(1).item() * 2 - 1) * self.ruido_pat_ms 
            ctx_real[10] += jitter
            
        if torch.rand(1).item() < (self.prob_spo2 * self.factor_ruido):
            error = (torch.rand(1).item() * 2 - 1) * self.error_spo2_pct
            ctx_real[11] += error
            if ctx_real[11] > 100.0: ctx_real[11] = 100.0 # Nunca supera 100% SpO2
            
        if torch.rand(1).item() < (self.prob_lpm * self.factor_ruido):
            error = (torch.rand(1).item() * 2 - 1) * self.error_lpm
            ctx_real[8] += error
            if ctx_real[8] < 30.0: ctx_real[8] = 30.0 # Realismo
            
        # Re-escalamos de vuelta al espacio normalizado que entiende la red neuronal
        ctx_escalado = self.escalador.transform(ctx_real.reshape(1, -1))[0]
        return torch.tensor(ctx_escalado, dtype=torch.float32)

class DatasetHackathon(Dataset):
    def __init__(self, ondas, contexto, presiones, escalador=None, is_train=False):
        self.ondas = torch.tensor(ondas, dtype=torch.float32).unsqueeze(1)
        self.presiones = torch.tensor(presiones, dtype=torch.float32)
        self.contexto = torch.tensor(contexto, dtype=torch.float32)
        self.is_train = is_train
        self.inyector_ruido = RuidoMovilInjector(escalador=escalador) if is_train else None

    def __len__(self): return len(self.ondas)
    
    def __getitem__(self, idx): 
        onda_x = self.ondas[idx].clone()
        contexto_x = self.contexto[idx].clone()
        
        # 1. RUIDO CÁMARA (Aplicado SIEMPRE antes de la geometría secundaria)
        if self.is_train and self.inyector_ruido is not None:
            onda_x = self.inyector_ruido.aplicar_onda(onda_x)
            contexto_x = self.inyector_ruido.aplicar_contexto(contexto_x)
                
        return onda_x, contexto_x, self.presiones[idx]

# Cargamos los datos crudos del entorno Kaggle (hackathon1)
RUTA_BASE = '/kaggle/input/datasets/davidasdfasf/datashetfinal/'
from sklearn.preprocessing import StandardScaler

def run_training():
    # Estrategia de Carga Dual (Kaggle Cloud vs Local PC)
    try:
        X_full = np.load(RUTA_BASE + 'X_ondas_pleth.npy')
        Y_full_raw = np.load(RUTA_BASE + 'Y_presiones_reales.npy')
        Z_full = np.load(RUTA_BASE + 'Z_contexto_clinico.npy')
    except:
        try:
            X_full = np.load('X_ondas_pleth.npy')
            Y_full_raw = np.load('Y_presiones_reales.npy')
            Z_full = np.load('Z_contexto_clinico.npy')
        except Exception as e:
            print(f"Error crítico cargando npy: {e}")
            return

    try:
        escalador = joblib.load(RUTA_BASE + 'escalador_medico.pkl')
    except:
        try: escalador = joblib.load('escalador_medico.pkl')
        except: escalador = None

    # 1. 🚀 IMPLEMENTACIÓN FIX: Escalador para Target Y (Salva al modelo de presiones extremas)
    escalador_y = StandardScaler()
    Y_full = escalador_y.fit_transform(Y_full_raw)
    joblib.dump(escalador_y, 'escalador_y.pkl')
    y_mean_tensor = torch.tensor(escalador_y.mean_, dtype=torch.float32)
    y_std_tensor = torch.tensor(escalador_y.scale_, dtype=torch.float32)

    try:
        W_ids = np.load(RUTA_BASE + 'W_identidad_pacientes.npy')
    except:
        try: W_ids = np.load('W_identidad_pacientes.npy')
        except: W_ids = np.arange(len(X_full))

    # Separador Seguro
    gss = GroupShuffleSplit(n_splits=1, train_size=0.8, random_state=42)
    train_idx, val_idx = next(gss.split(X_full, Y_full, groups=W_ids))

    train_data = DatasetHackathon(X_full[train_idx], Z_full[train_idx], Y_full[train_idx], escalador=escalador, is_train=True)
    val_data = DatasetHackathon(X_full[val_idx], Z_full[val_idx], Y_full[val_idx], escalador=escalador, is_train=False)

    # 2. 🚀 IMPLEMENTACIÓN FIX: Multiprocesamiento robusto y subida masiva de Batch Size
    train_loader = DataLoader(train_data, batch_size=1024, shuffle=True, num_workers=4, pin_memory=True, prefetch_factor=4)
    val_loader = DataLoader(val_data, batch_size=1024, shuffle=False, num_workers=4, pin_memory=True)

    # ==========================================
    # 3. EL MOTOR DE ENTRENAMIENTO
    # ==========================================
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    modelo = RedTCAMU().to(device)

    if torch.cuda.device_count() > 1:
        print(f"🔥 Utilizando {torch.cuda.device_count()} GPUs (DataParallel) 🔥")
        modelo = nn.DataParallel(modelo)

    # 3. 🚀 IMPLEMENTACIÓN FIX: OneCycleLR + AMP Mix Precision (Aceleración de GPU T4)
    optimizador = optim.AdamW(modelo.parameters(), lr=0.0003, weight_decay=1e-5)
    funcion_perdida = RiesgoClinicoLoss()
    scheduler = optim.lr_scheduler.OneCycleLR(optimizador, max_lr=0.0003, steps_per_epoch=len(train_loader), epochs=300)
    scaler = torch.amp.GradScaler('cuda')

    y_mean_k = y_mean_tensor.to(device)
    y_std_k = y_std_tensor.to(device)

    print(f"🔥 Iniciando entrenamiento PROFUNDO Y ROBUSTO en: {device} 🔥")
    paciencia_early_stop = 60
    mejor_loss = float('inf')
    epocas_sin_mejora = 0

    for epoca in range(300):
        modelo.train()
    
        if hasattr(train_data, 'inyector_ruido') and train_data.inyector_ruido is not None:
            train_data.inyector_ruido.set_epoch(epoca + 1, start_noise=10, max_noise_epoch=50)

        # Congelación por Fases (Curriculum Freezing) adelantada
        if epoca == 65: # <--- CAMBIADO DE 150 a 65
            print("\n❄️ Congelando el extractor CNN para afinar el Transformer...")
            # Si el modelo está en DataParallel, CNN está en modelo.module.cnn
            capa_cnn = modelo.module.cnn if isinstance(modelo, nn.DataParallel) else modelo.cnn
            for param in capa_cnn.parameters():
                param.requires_grad = False

        import gc
        with tqdm(train_loader, desc=f'Época {epoca+1}/300') as barra_progreso:
            for ondas, contexto, reales in barra_progreso:
                ondas, contexto, reales = ondas.to(device), contexto.to(device), reales.to(device)
                
                # 2. CÁLCULO VECTORIZADO EN GPU (Para todos los pacientes a la vez)
                with torch.no_grad():
                    d1 = torch.diff(ondas, dim=2)
                    velocidad_flujo = torch.std(d1, dim=2)
                    
                    d2 = torch.diff(d1, dim=2)
                    rigidez_arterial = torch.std(d2, dim=2)
                    
                    amplitud = torch.max(ondas, dim=2)[0] - torch.min(ondas, dim=2)[0]
                    
                    nuevas_var = torch.cat([velocidad_flujo, rigidez_arterial, amplitud], dim=1)
                    contexto_expandido = torch.cat([contexto, nuevas_var], dim=1)

                optimizador.zero_grad()
            
                with torch.amp.autocast('cuda'):
                    predicciones = modelo(ondas, contexto_expandido)
                    loss = funcion_perdida(predicciones, reales, y_mean_k, y_std_k)
            
                scaler.scale(loss).backward()
                scaler.unscale_(optimizador)
                nn.utils.clip_grad_norm_(modelo.parameters(), max_norm=1.0)
            
                scaler.step(optimizador)
                scaler.update()
                scheduler.step()

                barra_progreso.set_postfix({'SmoothL1': loss.item()})
            
        gc.collect()
        torch.cuda.empty_cache()

        # Validación
        modelo.eval()
        loss_val_total = 0
        with torch.no_grad():
            for ondas_v, contexto_v, reales_v in val_loader:
                ondas_v, contexto_v, reales_v = ondas_v.to(device), contexto_v.to(device), reales_v.to(device)
                
                with torch.no_grad():
                    d1_v = torch.diff(ondas_v, dim=2)
                    velocidad_flujo_v = torch.std(d1_v, dim=2)
                    
                    d2_v = torch.diff(d1_v, dim=2)
                    rigidez_arterial_v = torch.std(d2_v, dim=2)
                    
                    amplitud_v = torch.max(ondas_v, dim=2)[0] - torch.min(ondas_v, dim=2)[0]
                    
                    nuevas_var_v = torch.cat([velocidad_flujo_v, rigidez_arterial_v, amplitud_v], dim=1)
                    contexto_expandido_v = torch.cat([contexto_v, nuevas_var_v], dim=1)
                    
                with torch.amp.autocast('cuda'):
                    # Test-Time Augmentation (TTA 1D) para rascar el último decimal de precisión
                    pred_0 = modelo(ondas_v, contexto_expandido_v)
                    pred_der = modelo(torch.roll(ondas_v, shifts=5, dims=2), contexto_expandido_v)
                    pred_izq = modelo(torch.roll(ondas_v, shifts=-5, dims=2), contexto_expandido_v)
                    
                    preds_v = (pred_0 + pred_der + pred_izq) / 3.0
            
                # Transformar al vuelo el output real hacia físico para que el usuario pueda "leer" el Log.
                preds_fisicas = (preds_v * y_std_k) + y_mean_k
                reales_fisicas = (reales_v * y_std_k) + y_mean_k
                error_l1_humano = torch.nn.functional.l1_loss(preds_fisicas, reales_fisicas)
                loss_val_total += error_l1_humano.item()

        loss_val_media = loss_val_total / len(val_loader)
        
        # Muestreo visual en vivo (Extraemos el último paciente del lote)
        try:
            p_sis, p_dia = preds_fisicas[-1][0].item(), preds_fisicas[-1][1].item()
            r_sis, r_dia = reales_fisicas[-1][0].item(), reales_fisicas[-1][1].item()
            print(f"--> Error Físico Validación: ±{loss_val_media:.2f} mmHg | 👀 Ejemplo IA predice [{p_sis:.1f}/{p_dia:.1f}] vs Real [{r_sis:.0f}/{r_dia:.0f}]")
        except:
            print(f"--> Error Físico Validación (mmHg): {loss_val_media:.3f}")

        # 🚀 FIX CURRICULUM VITAL: 
        # En la época 1 las ondas eran perfectas, así que el récord fue artificialmente bajo.
        # En la época 50 el ruido alcanza su máximo absoluto (100% simulación de Samsung).
        # Aquí tenemos que RESETEAR el tablero de récords para que el Early Stopping
        # juzgue a la red bajo sus nuevas condiciones de examen sucio real.
        if epoca == 50:
            print("⚠️ Curriculum al 100%. Reseteando marcador histórico para evaluar la resistencia real al ruido...")
            mejor_loss = float('inf')
            epocas_sin_mejora = 0

        # Guardado condicional
        if loss_val_media < mejor_loss:
            mejor_loss = loss_val_media
            epocas_sin_mejora = 0
            torch.save(modelo.state_dict(), '/kaggle/working/modelo_tcamu_vitaldb.pth')
            print("⭐ ¡Red más precisa! Modelo guardado en la carpeta Output.")
        else:
            epocas_sin_mejora += 1
            if epocas_sin_mejora >= paciencia_early_stop:
                print(f"🛑 EARLY STOPPING. El modelo no mejora. Fin del entrenamiento.")
                break

# 4. EXPORTACIÓN ENVUELTA (NPU Wrapper)
    print("\n🚀 Preparando exportación del modelo para la NPU (Samsung A56 / Android NNAPI)...")

    modelo_final = RedTCAMU().to(device)
    try:
        modelo_final.load_state_dict(torch.load('/kaggle/working/modelo_tcamu_vitaldb.pth', map_location=device))
    except:
        pass

    # Lo recubrimos en el des-escalador dinámico para Android
    modelo_npu = ModelWrapperNPU(modelo_final, y_mean_tensor, y_std_tensor).to(device)
    modelo_npu.eval()

    dummy_onda = torch.randn(1, 1, 1000).to(device)
    dummy_contexto = torch.randn(1, 15).to(device)

    ruta_onnx = '/kaggle/working/tcamu_samsung_npu.onnx'
    try:
        print("📦 Instalando dependencias de compilación ONNX en Kaggle...")
        os.system("pip install onnx onnxscript")
        torch.onnx.export(
            modelo_npu,
            (dummy_onda, dummy_contexto),
            ruta_onnx,
            export_params=True,
            opset_version=18,
            do_constant_folding=True,
            input_names=['onda_ppg', 'datos_clinicos'],
            output_names=['presiones']
        )
    except Exception as e:
        print(f"⚠️ ONNX Local Fallback...")
        try:
            torch.onnx.export(
                modelo_npu,
                (dummy_onda, dummy_contexto),
                'tcamu_samsung_npu.onnx',
                input_names=['onda_ppg', 'datos_clinicos'],
                output_names=['presiones']
            )
        except: pass

    try:
        from torch.utils.mobile_optimizer import optimize_for_mobile
        modelo_optimizado = optimize_for_mobile(torch.jit.trace(modelo_npu, (dummy_onda, dummy_contexto)))
        modelo_optimizado._save_for_lite_interpreter("/kaggle/working/tcamu_mobile_lite.ptl")
    except: pass

    print("\n🎉 EJECUCIÓN FINALIZADA 🎉")
    print("💤 Apagando el servidor local de Kaggle en 5 segundos...")
    import time
    time.sleep(5)
    os.system("kill -9 -1")

if __name__ == '__main__':
    run_training()