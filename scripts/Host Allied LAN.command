#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
printf '\nBrood War • Top vs Bottom • LAN lobby “Vesper”\n'
printf '1. The Sunken Crown — west side\n2. The Glass Road — north side\n'
read -r -p "Map [1] " map
case "${map:-1}" in
  1) key=crown ;;
  2) key=road ;;
  *) echo "Choose 1 or 2."; exit 2 ;;
esac
read -r -p "How many people will join SC4J? [2] " people
case "${people:-2}" in 1|2) ;; *) echo "Choose 1 or 2."; exit 2 ;; esac
echo "Vesper defends and develops Protoss tech. Mention Vesper naturally or whisper to her."
echo "Live chat uses your signed-in Codex account for addressed messages, names and game status."
read -r -p "Live conversation? [y/N] " chat
case "${chat:-n}" in y|Y|yes|Yes) set -- --live-chat ;; n|N|no|No) set -- ;; *) echo "Choose y or n."; exit 2 ;; esac
if [[ ${1:-} == --live-chat ]]; then
    echo "Vesper can trade jokes and make up to four extra Codex calls for game events."
    read -r -p "Enable playful banter and friendly teasing? [y/N] " banter
    case "${banter:-n}" in y|Y|yes|Yes) set -- "$@" --banter ;; n|N|no|No) ;; *) echo "Choose y or n."; exit 2 ;; esac
fi
echo "Optional strategy reviews send game counts to Codex about every two minutes and use account quota."
read -r -p "Enable Codex strategy advice? [y/N] " advisor
case "${advisor:-n}" in y|Y|yes|Yes) set -- "$@" --advisor ;; n|N|no|No) ;; *) echo "Choose y or n."; exit 2 ;; esac
echo "Learn from completed matches on this Mac? History uses pseudonymous player keys."
read -r -p "Save local history and offer early patrols in live chat? [y/N] " learn
case "${learn:-n}" in y|Y|yes|Yes) set -- "$@" --learn ;; n|N|no|No) ;; *) echo "Choose y or n."; exit 2 ;; esac
echo "Each player should join Vesper via Local Area Network and select a race."
echo "This LAN lobby is discoverable on the local network. Close with Control-C."
exec ./host-ally.sh "$key" "${people:-2}" "$@"
