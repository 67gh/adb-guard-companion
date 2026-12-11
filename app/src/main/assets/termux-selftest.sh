#!/data/data/com.termux/files/usr/bin/bash
# termux-selftest.sh — test de bout en bout : adb-guard installé, moyen d'exécution
# (ADB ou root) fonctionnel, et circuit de validation par l'application.
# Usage : bash termux-selftest.sh <dossier>. Écrit selftest-status.txt.
set -u
DIR="${1:-${ADB_GUARD_DIR:-$HOME/storage/shared/Documents/adb-guard}}"
GUARD="${ADB_GUARD_CMD:-adb-guard}"
STATUS_FILE="$DIR/selftest-status.txt"
export ADB_GUARD_DIR="$DIR"

finish() {
  local code="$1" msg="$2"
  echo "$msg"
  if [ -d "$DIR" ]; then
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

echo "== Auto-test ADB Guard =="
command -v "$GUARD" >/dev/null 2>&1 || finish 1 "ÉCHEC : adb-guard n'est pas installé (étape 3 de l'application)"

echo "1/2 adb-guard devices (autorisé par la politique par défaut)"
OUT="$("$GUARD" devices 2>&1)"; code=$?
echo "$OUT"
[ "$code" = 0 ] || finish 1 "ÉCHEC : « devices » a renvoyé le code $code"
printf '%s\n' "$OUT" | grep -qE '[[:space:]]device$' \
  || finish 1 "ÉCHEC : aucun appareil connecté (mode ADB : refaites la connexion ; mode root : testez le root)"

echo
echo "2/2 commande soumise à validation : approuvez-la (ou refusez-la) dans ADB Guard"
OUT="$("$GUARD" shell echo adb-guard-selftest 2>&1)"; code=$?
echo "$OUT"
case "$code" in
  0) printf '%s\n' "$OUT" | grep -q adb-guard-selftest \
       && finish 0 "OK : exécution et validation fonctionnent" \
       || finish 1 "ÉCHEC : commande approuvée mais sortie inattendue" ;;
  4) finish 0 "OK : circuit de validation fonctionnel (commande refusée)" ;;
  3) finish 1 "ÉCHEC : « shell echo » est bloqué par votre policy.conf" ;;
  5) finish 1 "ÉCHEC : délai expiré, aucune réponse reçue de l'application" ;;
  *) finish 1 "ÉCHEC : code $code" ;;
esac
