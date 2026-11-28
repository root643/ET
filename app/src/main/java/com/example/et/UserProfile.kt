package com.example.et

import android.content.Context
import android.content.SharedPreferences

/**
 * Modelo de datos del perfil del usuario.
 *
 * Contiene los valores fijos necesarios para el vector de contexto clínico
 * de 12 dimensiones que espera el modelo T-CAMU:
 *
 * [edad, sexo, peso, altura, fitzpatrick, fuma, hora, postura, bpm, rpm, pat, spo2]
 *
 * Los campos editables por el usuario son: edad, sexo, peso, altura, fuma.
 * El resto usa valores por defecto o se calcula dinámicamente en cada medición.
 */
data class UserProfile(
    val edad: Int = 30,
    val sexo: Int = 0,           // 0 = Masculino, 1 = Femenino
    val peso: Float = 70f,       // kg
    val altura: Float = 170f,    // cm
    val fuma: Boolean = false
) {
    // Valores por defecto para campos no editables por ahora
    val fitzpatrick: Int get() = 3       // Valor medio Fitzpatrick
    val postura: Int get() = 1           // Sentado (por defecto)
    val rpm: Float get() = 15f           // Frecuencia respiratoria normal

    /**
     * Verifica si el perfil tiene valores válidos fisiológicamente.
     */
    val isValid: Boolean
        get() = edad in 1..120 &&
                peso in 20f..300f &&
                altura in 80f..250f
}

/**
 * Repositorio para persistir el perfil del usuario en SharedPreferences.
 *
 * Se guarda localmente en el dispositivo para no tener que rellenar
 * el formulario cada vez que se abre la app.
 */
class ProfileRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("et_user_profile", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_PROFILE_SAVED = "profile_saved"
        private const val KEY_EDAD = "edad"
        private const val KEY_SEXO = "sexo"
        private const val KEY_PESO = "peso"
        private const val KEY_ALTURA = "altura"
        private const val KEY_FUMA = "fuma"
    }

    /**
     * Indica si el usuario ya ha guardado un perfil anteriormente.
     */
    fun hasProfile(): Boolean = prefs.getBoolean(KEY_PROFILE_SAVED, false)

    /**
     * Guarda el perfil del usuario.
     */
    fun saveProfile(profile: UserProfile) {
        prefs.edit()
            .putBoolean(KEY_PROFILE_SAVED, true)
            .putInt(KEY_EDAD, profile.edad)
            .putInt(KEY_SEXO, profile.sexo)
            .putFloat(KEY_PESO, profile.peso)
            .putFloat(KEY_ALTURA, profile.altura)
            .putBoolean(KEY_FUMA, profile.fuma)
            .apply()
    }

    /**
     * Carga el perfil guardado, o devuelve uno con valores por defecto.
     */
    fun loadProfile(): UserProfile {
        return UserProfile(
            edad = prefs.getInt(KEY_EDAD, 30),
            sexo = prefs.getInt(KEY_SEXO, 0),
            peso = prefs.getFloat(KEY_PESO, 70f),
            altura = prefs.getFloat(KEY_ALTURA, 170f),
            fuma = prefs.getBoolean(KEY_FUMA, false)
        )
    }
}
