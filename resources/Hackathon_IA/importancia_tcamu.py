import torch
import numpy as np
import os
from evaluar_tcamu import RedTCAMU

NOMBRES_VARIABLES = [
    "[FIJA] Edad",
    "[FIJA] Sexo",
    "[FIJA] Peso kg",
    "[FIJA] Altura cm",
    "[FIJA] Tono de Piel (Fitzpatrick)",
    "[FIJA] Fumador",
    "[FIJA] Hora del día",
    "[FIJA] Postura Corporal",
    "[FIJA] Latidos Por Minuto (LPM)",
    "[FIJA] Respiraciones Promedio (RPM)",
    "💖 [SUPERVITAL] Pulse Arrival Time (PAT)",
    "[FIJA] Oxígeno en Sangre (SpO2)",
    "🌊 [DINÁMICA] Velocidad de Flujo (D1_std)",
    "🌊 [DINÁMICA] Rigidez Arterial / APG (D2_std)",
    "🌊 [DINÁMICA] Amplitud de Perfusión",
    "📸 [ESPECIAL] Geometría de la LUZ PPG (Inception)"
]

def calcular_rmse(pred, real):
    return torch.sqrt(torch.mean((pred - real)**2))

def main():
    os.system('cls' if os.name == 'nt' else 'clear')
    device = torch.device('cuda' if torch.cuda.is_available() else 'cpu')
    print("🚀 Iniciando Motor de Permutación Funcional (IMPORTANCIA DE VARIABLES) ...")
    
    # 1. Cargar el entorno
    modelo = RedTCAMU().to(device)
    ruta_modelo = 'modelo_tcamu_vitaldb.pth'
    
    try:
        estado_crudo = torch.load(ruta_modelo, map_location=device, weights_only=True)
        estado_limpio = {k.replace('module.', ''): v for k, v in estado_crudo.items()}
        modelo.load_state_dict(estado_limpio)
    except:
        try:
            estado_crudo = torch.load(ruta_modelo, map_location=device)
            estado_limpio = {k.replace('module.', ''): v for k, v in estado_crudo.items()}
            modelo.load_state_dict(estado_limpio)
        except Exception as e:
            print(f"❌ Error cargando los pesos del modelo: {e}")
            return
            
    modelo.eval()
    
    # 2. Cargar una muestra estadística sólida (1000 ventanas)
    try:
        X_full = np.load('X_ondas_pleth.npy')
        Y_full = np.load('Y_presiones_reales.npy')
        Z_full = np.load('Z_contexto_clinico.npy')
    except:
        print("❌ Error cargando los .npy. Asegúrate de estar en la carpeta donde viven.")
        return
        
    num_muestras = min(1000, len(X_full))
    idx_rnd = np.random.choice(len(X_full), num_muestras, replace=False)
    
    X_crudo = torch.tensor(X_full[idx_rnd], dtype=torch.float32)
    Y = torch.tensor(Y_full[idx_rnd], dtype=torch.float32).to(device)
    Z_crudo = torch.tensor(Z_full[idx_rnd], dtype=torch.float32)
    
    # 3. Mapear Variables Físicas (De 12 a 15) como hace la NPU real
    print(f"🧠 Computando flujos dinámicos para {num_muestras} muestras...")
    Z_contexto_15_list = []
    for i in range(num_muestras):
        onda_t = X_crudo[i].unsqueeze(0) # [1, 1000]
        
        d1 = torch.diff(onda_t, dim=1)
        vel_flujo = torch.std(d1) if d1.size(1) > 0 else torch.zeros(1)
        d2 = torch.diff(d1, dim=1)
        rigidez = torch.std(d2) if d2.size(1) > 0 else torch.zeros(1)
        amplitud = torch.max(onda_t) - torch.min(onda_t)
        
        nuevas_var = torch.tensor([vel_flujo.item(), rigidez.item(), amplitud.item()], dtype=torch.float32)
        Z_contexto_15_list.append(torch.cat((Z_crudo[i], nuevas_var)))
        
    Z = torch.stack(Z_contexto_15_list).to(device) # [1000, 15]
    X = X_crudo.unsqueeze(1).to(device)            # [1000, 1, 1000]
    
    # 4. Medir ERROR BASE
    with torch.no_grad():
        preds_base = modelo(X, Z)
        rmse_base = calcular_rmse(preds_base, Y).item()
        
    print(f"📊 ERROR RMSE BASELINE (Modelo operando normal): {rmse_base:.3f} mmHg\n")
    print("🔬 Provocando Amnesia variable por variable para medir su impacto...")
    
    importancias = []
    
    # A) Variables Tabulares (0 al 14)
    # Explicación: Barajamos aleatoriamente la columna para destruirla lógicamente. 
    # El modelo perderá solo ese conocimiento, y veremos cuánto se queja el RMSE.
    for col in range(15):
        Z_mezclado = Z.clone()
        mezcla_idx = torch.randperm(num_muestras)
        Z_mezclado[:, col] = Z_mezclado[mezcla_idx, col]
        
        with torch.no_grad():
            preds_mezcla = modelo(X, Z_mezclado)
            rmse_nuevo = calcular_rmse(preds_mezcla, Y).item()
            
        caida_precision = rmse_nuevo - rmse_base
        importancias.append((NOMBRES_VARIABLES[col], caida_precision))
        
    # B) Variable Pletismográfica (La Onda visual)
    # Lo arruinamos dándole una línea plana absoluta.
    X_plana = torch.zeros_like(X)
    with torch.no_grad():
         preds_onda = modelo(X_plana, Z)
         rmse_onda = calcular_rmse(preds_onda, Y).item()
         caida_onda = rmse_onda - rmse_base
         importancias.append((NOMBRES_VARIABLES[15], caida_onda))
         
    # ORDENAR GANADORES
    importancias.sort(key=lambda x: x[1], reverse=True)
    
    print("\n🏆 RANKING DE IMPORTANCIA ALGORÍTMICA (Features que mantienen viva a la Inteligencia) 🏆")
    print("-----------------------------------------------------------------------------------------")
    for nombre, impacto in importancias:
        if impacto <= 0:
            print(f"➖ {nombre:<45} | (Impacto Nulo: La red ignora este dato)")
        else:
            barras = "█" * int(min(impacto * 4, 30))
            print(f"⭐ {nombre:<45} | Castigo RSME: +{impacto:.2f} | {barras}")

if __name__ == '__main__':
    main()
