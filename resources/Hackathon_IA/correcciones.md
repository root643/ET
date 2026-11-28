La Cirugía Matemática (El Algoritmo)
Aquí tienes el código en Kotlin que tenéis que inyectar en vuestra app justo cuando terminan los 10 segundos de grabación. Este código coge los dos buffers (el de la cámara y el del acelerómetro), busca los latidos y calcula la media del tiempo de llegada.

Crea este método en vuestra clase analizadora:

Kotlin
// 1. La Función Principal que calcula el PAT en el móvil
fun calcularPATManual(scgData: List<SensorData>, ppgData: List<SensorData>): Float {
    
    // Paso A: Encontrar los impactos del corazón en el pecho (Válvula Aórtica)
    // El acelerómetro mide fuerza bruta. Un latido es un pico fuerte en el eje Z.
    val picosCorazon = encontrarPicos(scgData, ventana = 15, umbral = 10.5f) 

    // Paso B: Encontrar la llegada de la sangre al dedo (Pico Sistólico)
    // La cámara mide luz. Un pico es cuando hay máxima rojez.
    val picosDedo = encontrarPicos(ppgData, ventana = 5, umbral = 150f) 

    val patsCalculados = mutableListOf<Long>()

    // Paso C: Emparejar los latidos
    for (picoCorazon in picosCorazon) {
        
        // Buscamos el primer pulso en el dedo que ocurra DESPUÉS del impacto en el pecho.
        // Fisiológicamente, la sangre tarda entre 150ms y 300ms en llegar al dedo.
        // (500_000_000 nanosegundos = 500 milisegundos de límite máximo).
        val pulsoCorrespondiente = picosDedo.firstOrNull { picoDedo ->
            val diferenciaNano = picoDedo.timestampNano - picoCorazon.timestampNano
            diferenciaNano in 100_000_000L..500_000_000L 
        }

        if (pulsoCorrespondiente != null) {
            val patNanosegundos = pulsoCorrespondiente.timestampNano - picoCorazon.timestampNano
            patsCalculados.add(patNanosegundos)
        }
    }

    // Si el usuario se movió mucho y no detectamos latidos limpios, devolvemos error
    if (patsCalculados.isEmpty()) return -1f

    // Paso D: Calcular la media para limpiar el ruido
    val mediaPatNano = patsCalculados.average()
    
    // Convertir de nanosegundos a milisegundos para que sea legible
    return (mediaPatNano / 1_000_000.0).toFloat()
}

// 2. El detector de picos (Algoritmo de ventana deslizante simple)
fun encontrarPicos(datos: List<SensorData>, ventana: Int, umbral: Float): List<SensorData> {
    val picos = mutableListOf<SensorData>()
    
    // Recorremos los datos ignorando los bordes
    for (i in ventana until datos.size - ventana) {
        val actual = datos[i]
        
        // Filtro de ruido básico: ignorar si el valor es muy bajo
        if (actual.value < umbral) continue
        
        // Comprobar si es el punto más alto dentro de su ventana de tiempo
        var esPico = true
        for (j in i - ventana..i + ventana) {
            if (datos[j].value > actual.value) {
                esPico = false
                break
            }
        }
        
        if (esPico) {
            picos.add(actual)
        }
    }
    return picos
}
El Escudo del CTO (La variable nº 16)
Hacer esto a mano en un móvil es peligroso porque si el paciente respira fuerte, la "línea base" del acelerómetro sube y baja, y el detector de picos puede fallar.

Por eso, como CTO te doy esta orden: No uses este PAT manual como única fuente de la verdad para calcular la tensión.

Lo que vas a hacer es añadir este número que acabamos de calcular como la Variable número 16 en el array de contexto que le pasáis al Echo Transformer. De esta forma:

Si tu cálculo del PAT en el móvil es perfecto (ej. 240 ms), la IA lo leerá, se dará cuenta de que es oro puro, y le dará un peso brutal para calcular la presión sistólica.

Si tu código falla porque el usuario movió el dedo y calculas un PAT absurdo (ej. 800 ms), la IA (gracias a la Atención Cruzada) se dará cuenta de que ese número es falso al compararlo con las ondas crudas, lo ignorará, y usará la edad y el peso para salvar el diagnóstico.

Para que entiendas visualmente cómo se tienen que alinear estas dos señales dentro de la memoria RAM del teléfono antes de restar los tiempos, te he preparado este simulador del algoritmo. Pulsa los botones para ejecutar la detección de picos en tiempo real y ver la medición del PAT.