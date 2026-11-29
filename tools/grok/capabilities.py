"""Contrat de capacités du « Portal Grok » (protocole Grok Gadgets 0.1.0).

Max 16 noms (limite du protocole), events compris. Chaque schéma porte une
`description` (1-300 caractères) que la gateway montre à Grok Bot.
"""

def _obj(desc, props, required=(), kind=None):
    s = {"type": "object", "description": desc, "properties": props,
         "required": list(required), "additionalProperties": False}
    if kind:
        s["x-grok-gadgets-kind"] = kind
    return s

STR = lambda n, d=None: {"type": "string", "minLength": 1, "maxLength": n, **({"description": d} if d else {})}
INT = lambda lo, hi: {"type": "integer", "minimum": lo, "maximum": hi}

SCHEMAS = {
    "display.notify": _obj("Show a short banner on the Portal screen for a few seconds.",
        {"text": STR(200), "seconds": INT(2, 60)}, ["text"]),
    "display.show_page": _obj("Show a full-screen page: a title and Markdown text (recipe, list, answer). Replaces the current page.",
        {"title": STR(80), "markdown": STR(1500, "Gateway replies are limited to 2048 bytes")}, ["markdown"]),
    "display.show_images": _obj("Show one to six public https images, with an optional caption.",
        {"urls": {"type": "array", "minItems": 1, "maxItems": 6, "items": STR(500)}, "caption": STR(200)}, ["urls"]),
    "display.tiles": _obj("Show up to eight large tiles (label, value, optional colour) beside the clock.",
        {"tiles": {"type": "array", "minItems": 1, "maxItems": 8, "items": {
            "type": "object", "additionalProperties": False, "required": ["label", "value"],
            "properties": {"label": STR(40), "value": STR(40), "color": STR(16)}}}}, ["tiles"]),
    "display.ask": _obj("Ask the person a question with approve and reject buttons. The answer arrives later as an ask.answer event.",
        {"question_id": STR(32), "question": STR(200), "yes": STR(24), "no": STR(24)}, ["question_id", "question"]),
    "display.open_url": _obj("Open a public https web page full screen.", {"url": STR(500)}, ["url"]),
    "display.close": _obj("Close the current page, images or web page and go back to the home screen.", {}),
    "home.set_cards": _obj("Replace the cards on the home screen (up to six: title and short text).",
        {"cards": {"type": "array", "maxItems": 6, "items": {
            "type": "object", "additionalProperties": False, "required": ["title"],
            "properties": {"title": STR(60), "text": STR(200)}}}}, ["cards"]),
    "timer.set": _obj("Start a named kitchen timer that rings on the Portal.",
        {"name": STR(40), "seconds": INT(5, 86400)}, ["seconds"]),
    "timer.cancel": _obj("Cancel a running timer by name, or all timers when no name is given.", {"name": STR(40)}),
    "audio.speak": _obj("Read a short text aloud on the Portal speaker (device text-to-speech).",
        {"text": STR(500), "lang": STR(8, "fr or en")}, ["text"]),
    "audio.volume": _obj("Set the speaker volume in percent.", {"percent": INT(0, 100)}, ["percent"]),
    "lights.set": _obj("Switch or dim a Philips Hue room paired with the Portal.",
        {"room": STR(40), "on": {"type": "boolean"}, "brightness": INT(1, 100)}, ["room", "on"]),
    "ask.answer": _obj("The person answered a display.ask question on screen.",
        {"question_id": STR(32), "approved": {"type": "boolean"}}, ["question_id", "approved"], kind="event"),
}

# `button` = gros bouton « Grok » de l'écran d'accueil (événement réservé), `state` = état lisible.
CAPABILITIES = list(SCHEMAS) + ["button", "state"]
assert len(CAPABILITIES) <= 16, len(CAPABILITIES)
