# Portal Grok

Transforme un **Meta Portal** (testé sur un **Portal Mini**, 800×1280, Android 10) en gadget
[Grok Gadgets](https://grokgadgets.org/) : un écran d'accueil que **Grok Bot** peut piloter
(bandeaux, pages, images, tuiles, recettes, questions oui/non, cartes, minuteurs, volume, radio, réveils,
lumières Philips Hue).

> **Projet non officiel.** Ni Meta, ni SpaceXSI, ni le projet Grok Gadgets ne le fournissent ou ne le soutiennent.
> Basé sur [THATMUCH/Muse_portal](https://github.com/THATMUCH/Muse_portal) (Apache 2.0) : voir
> [Origine et licence](#origine-et-licence).

<p align="center"><img src="docs/screenshots/grok/home-avatar.png" alt="Accueil du Portal Mini avec l'avatar Grok" width="640"></p>

## L'avatar

Un dessin original (disque sombre, visière, deux yeux), pas le logo de xAI ou de Grok. Au repos l'anneau
respire et les yeux clignent ; pendant quelques secondes après chaque commande de Grok, l'anneau s'illumine
et des barres s'animent ; il est grisé quand la passerelle est injoignable. Sources : `docs/avatar/`
(`avatar.svg`, `icon.svg`), intégré en SVG dans `app/src/main/assets/welcome.html`.

| Au repos | Actif |
|---|---|
| <img src="docs/avatar/idle.png" width="200"> | <img src="docs/avatar/active.png" width="200"> |

## Comment ça marche

```
Grok Bot ──HTTPS + OAuth──▶ tunnel (Cloudflare) ──▶ passerelle grok-gadgets-gateway (Mac, 127.0.0.1:8766 /mcp)
                                                         ▲
Portal ──USB (adb reverse tcp:8765)──▶ 127.0.0.1:8765 ───┘   (protocole Grok Gadgets 0.1.0)
```

- `core/src/main/kotlin/com/portalmuse/core/GrokGadget.kt` : client Kotlin du protocole 0.1.0 (hello,
  long-poll, ack + état, événements, reconnexion). Tests : `GrokGadgetTest`.
- `app/src/main/kotlin/com/portalmuse/gadget/GrokBridge.kt` : offre à la passerelle 16 capacités (maximum du
  protocole), réutilisant les commandes d'écran existantes. Le résultat d'une commande est dans l'état
  (`last_result`). La réponse à `display.ask` arrive plus tard en événement `ask.answer`.
- Le Portal n'a **pas de canal voix/chat** vers Grok : c'est Grok qui agit sur le Portal.
- Retiré par rapport à Muse_portal : appairage Bluetooth Muse, « Hey Muse » (détecteur natif), appels,
  messages. Le code de session Muse reste dans `core/` mais n'est plus démarré.

## Construire et installer

Prérequis : Android Studio (JDK fourni), SDK Android 35 (plus besoin du NDK ni de CMake), un Portal avec ADB.

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :core:test :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Ne lancez pas Gradle avec `XDG_CONFIG_HOME` défini : Android utiliserait une autre clé de debug et
`adb install -r` refuserait la mise à jour (signature différente).

## Passerelle et premier test (USB)

```bash
python3 -m venv .venv && .venv/bin/pip install --pre grok-gadgets-gateway
.venv/bin/grok-gadgets-gateway init
.venv/bin/grok-gadgets-gateway enroll portal-mini --token-file ~/portal-mini.token
.venv/bin/grok-gadgets-gateway serve --request-log ~/grok-gadgets-requests.jsonl
adb reverse tcp:8765 tcp:8765
```

Configuration du Portal (une fois) : un fichier `grok.json`
`{"host":"127.0.0.1","port":8765,"device_id":"portal-mini","token":"<contenu du fichier jeton>"}`
poussé dans `/sdcard/Android/data/com.grokportal.gadget/files/grok.json`. L'appli le chiffre (Keystore)
puis l'efface. Ne le committez jamais.

```bash
.venv/bin/grok-gadgets-gateway rehearse --device portal-mini --command display.notify \
  --args '{"title":"Grok","message":"Bonjour"}'
```

Simulateur Python sans Portal : `tools/grok/portal_sim.py` et `tools/grok/run_e2e.sh`.

## Connecter Grok Bot

Voir le [guide du tunnel de Grok Gadgets](https://github.com/adidshaft/grok-gadgets-gateway/blob/main/docs/tunnel.md) :
`serve --allowed-host <nom-du-tunnel> --oauth`, tunnel vers `http://127.0.0.1:8766` uniquement (jamais 8765),
puis dans Grok Bot un serveur MCP **Remote HTTPS** `https://<nom-du-tunnel>/mcp` avec connexion OAuth, et
`grok-gadgets-gateway oauth approve <CODE> --name grok-bot` sur le Mac.

## Origine et licence

Ce dépôt est dérivé de [THATMUCH/Muse_portal](https://github.com/THATMUCH/Muse_portal) (Apache License 2.0),
dont il garde l'historique. L'ancien README et ses captures sont archivés dans `docs/muse_portal/`. Fichiers modifiés depuis Muse_portal : voir `git log` à partir du commit
« Grok Gadgets protocol 0.1.0 client and bridge ». Licence : Apache 2.0, voir [LICENSE](LICENSE) et
[NOTICE](NOTICE). Grok Gadgets (https://github.com/adidshaft/grok-gadgets) est un projet indépendant sous
Apache 2.0 ; seul son protocole public est implémenté ici.
