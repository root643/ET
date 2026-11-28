import torch
import torch.nn as nn
import numpy as np
import joblib
import sys
import os

# Import architecture
sys.path.append(r"c:\Users\Usuario\AndroidStudioProjects\ET\resources\Hackathon_IA")
from entrenar_tcamu import RedTCAMU, ModelWrapperNPU

def fix_onnx():
    device = torch.device('cpu')
    print("1. Cargando Scaler...")
    escalador_y = joblib.load("escalador_y.pkl")
    y_mean_tensor = torch.tensor(escalador_y.mean_, dtype=torch.float32)
    y_std_tensor = torch.tensor(escalador_y.scale_, dtype=torch.float32)
    print("Scaler Mean:", escalador_y.mean_)
    
    print("2. Inicializando modelo base...")
    modelo_final = RedTCAMU().to(device)
    
    print("3. Cargando state_dict (quitando 'module.') ...")
    estado_crudo = torch.load("modelo_tcamu_vitaldb.pth", map_location=device, weights_only=True)
    estado_limpio = {k.replace('module.', ''): v for k, v in estado_crudo.items()}
    modelo_final.load_state_dict(estado_limpio)
    
    print("4. Envolviendo NPU...")
    modelo_npu = ModelWrapperNPU(modelo_final, y_mean_tensor, y_std_tensor).to(device)
    modelo_npu.eval()
    
    # Test manual con ceros a ver si da lo de siempre o fluctua
    dummy_onda = torch.zeros(1, 1, 1000).to(device)
    dummy_contexto = torch.zeros(1, 15).to(device)
    with torch.no_grad():
        test_out = modelo_npu(dummy_onda, dummy_contexto)
    print("5. Test Salida Local (Ceritos):", test_out.numpy())
    
    ruta_onnx = r"c:\Users\Usuario\AndroidStudioProjects\ET\app\src\main\assets\tcamu_samsung_npu.onnx"
    print("6. Exportando ONNX hacia la app:", ruta_onnx)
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
    print("EXITO ABSOLUTO!")

if __name__ == '__main__':
    fix_onnx()
