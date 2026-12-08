package com.traductor.voz

/**
 * Versión de la app y registro de cambios (se ve en el menú ⚙ de arriba).
 * Cada vez que se modifique algo: subir VERSION (y versionName en app/build.gradle.kts)
 * y agregar una entrada nueva ARRIBA de la lista.
 */
object VersionLog {
    const val VERSION = "1.1"

    // Más reciente primero
    val ENTRIES = listOf(
        "1.1" to (
            "• Menú ⚙ arriba con la versión y este registro de cambios.\n" +
            "• Lee los subtítulos en pantalla, en vertical y en horizontal (zona automática: aprende en unos 7 s qué texto es fijo y lo ignora).\n" +
            "• Idioma automático: japonés, chino, coreano, hindi, vietnamita, indonesio, inglés, portugués, francés, italiano y alemán se traducen al español.\n" +
            "• Los subtítulos que ya están en español se leen tal cual, sin descartarlos.\n" +
            "• Voz en español con tres opciones de audio: bajar el volumen del video, usar el volumen de alarma o sin cambios.\n" +
            "• Zona manual (horizontal, vertical, toda la pantalla, solo texto centrado, personalizada) y botón \"Usar esta zona\".\n" +
            "• Botón \"Probar con una captura\" para ver qué lee la app.\n" +
            "• Diseño con las aves y nombre \"Traductor de Película\"."
        )
    )
}
