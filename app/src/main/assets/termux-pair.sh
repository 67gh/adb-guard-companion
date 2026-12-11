#!/data/data/com.termux/files/usr/bin/bash
# termux-pair.sh — appairage et connexion ADB sans fil en boucle locale.
# Usage : bash termux-pair.sh <port_association|-> <code|-> [port_connexion]
# Les ports et le code viennent de l'écran Débogage sans fil, saisis par l'utilisateur.
set -u
PAIR_PORT="${1:--}"
CODE="${2:--}"
CONNECT_PORT="${3:-}"
ADB_BIN="${ADB_GUARD_ADB:-adb}"

is_port() { [[ "$1" =~ ^[0-9]{1,5}$ ]] && [ "$1" -ge 1 ] && [ "$1" -le 65535 ]; }

if [ "$PAIR_PORT" != "-" ]; then
  is_port "$PAIR_PORT" || { echo "ERREUR : port d'association invalide"; exit 2; }
  [[ "$CODE" =~ ^[0-9]{6}$ ]] || { echo "ERREUR : le code d'association doit faire 6 chiffres"; exit 2; }
  echo "== Association avec 127.0.0.1:$PAIR_PORT =="
  OUT="$("$ADB_BIN" pair "127.0.0.1:$PAIR_PORT" "$CODE" 2>&1)"
  echo "$OUT"
  case "$OUT" in *"Successfully paired"*) ;; *) echo "ERREUR : association échouée"; exit 1 ;; esac
fi

if [ -n "$CONNECT_PORT" ]; then
  is_port "$CONNECT_PORT" || { echo "ERREUR : port de connexion invalide"; exit 2; }
  echo "== Connexion à 127.0.0.1:$CONNECT_PORT =="
  OUT="$("$ADB_BIN" connect "127.0.0.1:$CONNECT_PORT" 2>&1)"
  echo "$OUT"
  case "$OUT" in *"connected to"*) ;; *) echo "ERREUR : connexion échouée"; exit 1 ;; esac
fi

echo "== Appareils =="
"$ADB_BIN" devices
