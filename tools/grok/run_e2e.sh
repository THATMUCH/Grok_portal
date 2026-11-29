#!/usr/bin/env bash
# Test de bout en bout, isolé (config dans ./.e2e-config) : gateway réelle + Portal simulé + appels MCP.
set -uo pipefail
cd "$(dirname "$0")"
GW="${GW:-grok-gadgets-gateway}"
export XDG_CONFIG_HOME="$PWD/e2e-config"; rm -rf "$XDG_CONFIG_HOME" && mkdir -p "$XDG_CONFIG_HOME"
$GW init >/dev/null
$GW enroll portal-salon --token-file "$XDG_CONFIG_HOME/portal.token" >/dev/null
$GW serve > e2e-gateway.log 2>&1 & GPID=$!
trap 'kill $GPID $SPID 2>/dev/null || true' EXIT
sleep 3
python3 portal_sim.py --token-file "$XDG_CONFIG_HOME/portal.token" --duration 60 --auto-answer --press-button > e2e-portal.log 2>&1 & SPID=$!
sleep 2
r() { $GW rehearse --device portal-salon --command "$1" --args "$2" --protocol modern; }
r display.notify   '{"text":"Bonjour Thomas 👋","seconds":5}'
r display.tiles    '{"tiles":[{"label":"Paris","value":"7 °C"},{"label":"Pluie","value":"30 %","color":"blue"}]}'
r display.show_page '{"title":"Recette","markdown":"## Crêpes\n- 250 g farine\n- 4 œufs"}'
r timer.set        '{"name":"pâtes","seconds":540}'
r lights.set       '{"room":"Salon","on":true,"brightness":40}'
r display.ask      '{"question_id":"q1","question":"J’allume le chauffage ?"}'
r display.open_url '{"url":"http://example.com"}' || echo "(échec attendu : URL non https refusée par le Portal)"
echo "--- journal du Portal simulé"; cat e2e-portal.log
