package com.portalmuse.core

/**
 * The colours of the buttons, cards and clock. The background stays black: the Muse's picture and video are
 * drawn on black. Colours are `#rrggbb`.
 */
enum class Theme(val id: String, val surface: String, val accent: String, val clock: String, val muted: String) {
    BLACK("black", "#1c1c1e", "#3b82f6", "#ffffff", "#8e8e93"),
    MIDNIGHT("midnight", "#14223c", "#4c8dff", "#d6e4ff", "#8fa3c4"),
    WARM("warm", "#2c2017", "#d9822b", "#ffe6c7", "#b39a82"),
    FOREST("forest", "#14281d", "#2f9e5b", "#dcf3e4", "#8cab98"),
    CONTRAST("contrast", "#333336", "#2f7cff", "#ffffff", "#d1d1d6");

    val label: String
        get() = when (this) {
            BLACK -> tr("Black", "Noir")
            MIDNIGHT -> tr("Midnight blue", "Bleu nuit")
            WARM -> tr("Warm", "Chaleureux")
            FOREST -> tr("Forest", "Forêt")
            CONTRAST -> tr("High contrast", "Contraste")
        }

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: BLACK
    }
}

/** How large the texts are drawn. */
enum class TextSize(val id: String, val scale: Float) {
    NORMAL("normal", 1f), LARGE("large", 1.15f), LARGER("larger", 1.3f);

    val label: String
        get() = when (this) {
            NORMAL -> tr("Normal", "Normale")
            LARGE -> tr("Large", "Grande")
            LARGER -> tr("Very large", "Très grande")
        }

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}
