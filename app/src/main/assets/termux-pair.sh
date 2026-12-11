#!/data/data/com.termux/files/usr/bin/bash
# termux-pair.sh — appairage et connexion ADB sans fil en boucle locale.
# Usage : bash termux-pair.sh <port_association|-> <code|-> [port_connexion]
# Les ports et le code viennent de l'écran Débogage sans fil, saisis par l'utilisateur.
# Écrit pair-status.txt (sans le code) à côté du script pour l'application.
set -u
PAIR_PORT="${1:--}"
CODE="${2:--}"
CONNECT_PORT="${3:-}"
ADB_BIN="${ADB_GUARD_ADB:-adb}"
DIR="$(cd "$(dirname "$0")" 2>/dev/null && pwd)"
STATUS_FILE="$DIR/pair-status.txt"

finish() {
  local code="$1" msg="$2"
  echo "$msg"
  if [ -n "$DIR" ] && [ -d "$DIR" ]; then
    {
      if [ "$code" = 0 ]; then echo "STATUS=ok"; else echo "STATUS=fail"; fi
      echo "DATE=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
      echo "DETAIL=$(printf '%s' "$msg" | tr '\t\r\n' '   ' | cut -c1-200)"
    } > "$STATUS_FILE" 2>/dev/null
  fi
  if [ -t 0 ] && [ -z "${ADB_GUARD_NO_PAUSE:-}" ]; then
    echo
    read -r -p "Appuyez sur Entrée pour fermer... " _
  fi
  exit "$code"
}

is_port() { [[ "$1" =~ ^[0-9]{1,5}$ ]] && [ "$1" -ge 1 ] && [ "$1" -le 65535 ]; }

command -v "$ADB_BIN" >/dev/null 2>&1 || finish 1 "ERREUR : adb introuvable (lancez d'abord l'installation)"

if [ "$PAIR_PORT" != "-" ]; then
  is_port "$PAIR_PORT" || finish 2 "ERREUR : port d'association invalide"
  [[ "$CODE" =~ ^[0-9]{6}$ ]] || finish 2 "ERREUR : le code d'association doit faire 6 chiffres"
  echo "== Association avec 127.0.0.1:$PAIR_PORT =="
  OUT="$("$ADB_BIN" pair "127.0.0.1:$PAIR_PORT" "$CODE" 2>&1)"
  echo "$OUT"
  case "$OUT" in *"Successfully paired"*) ;; *) finish 1 "ERREUR : association échouée ($OUT)" ;; esac
fi

if [ -n "$CONNECT_PORT" ]; then
  is_port "$CONNECT_PORT" || finish 2 "ERREUR : port de connexion invalide"
  echo "== Connexion à 127.0.0.1:$CONNECT_PORT =="
  OUT="$("$ADB_BIN" connect "127.0.0.1:$CONNECT_PORT" 2>&1)"
  echo "$OUT"
  case "$OUT" in *"connected to"*) ;; *) finish 1 "ERREUR : connexion échouée ($OUT)" ;; esac
fi

echo "== Appareils =="
"$ADB_BIN" devices
finish 0 "OK : appairage/connexion terminés"
