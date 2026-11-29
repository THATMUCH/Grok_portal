package com.portalmuse.core

/** The parts of the home page that can be hidden. The identifiers are those of the page. */
enum class Widget(val id: String) {
    WEATHER("weather"), FORECAST("forecast"), CARDS("cards"), SHORTCUTS("shortcuts"), GREETING("greeting"),
    AMBIANCE("ambiance"), AVATAR("avatar"), COUNTDOWNS("countdowns");

    val label: String
        get() = when (this) {
            WEATHER -> tr("Current weather", "Météo du moment")
            FORECAST -> tr("Forecast", "Prévisions")
            CARDS -> tr("Grok's cards", "Cartes de Grok")
            SHORTCUTS -> tr("Quick actions", "Boutons rapides")
            GREETING -> tr("Greeting", "Salutation")
            AMBIANCE -> tr("Weather effects around Grok", "Effets météo autour de Grok")
            AVATAR -> tr("Grok's picture", "Image de Grok")
            COUNTDOWNS -> tr("Counted dates", "Comptes à rebours")
        }
}
