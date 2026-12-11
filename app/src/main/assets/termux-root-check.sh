#!/data/data/com.termux/files/usr/bin/bash
# termux-root-check.sh — vérifie que Termux obtient le root via su (KernelSU, Magisk, APatch)
# et écrit le résultat dans root-check.txt, lu par ADB Guard Companion.
# Usage : bash termux-root-check.sh <dossier>
set -u
DIR="${1:-${ADB_GUARD_DIR:-$HOME/storage/shared/Documents/adb-guard}}"
SU_BIN="$(grep -m1 '^SU_BIN=' "$DIR/guard.conf" 2>/dev/null | cut -d= -f2 | tr -d '\r')"
[[ "${SU_BIN:-}" =~ ^[A-Za-z0-9/._-]+$ ]] || SU_BIN=su
SU_BIN="${ADB_GUARD_SU:-$SU_BIN}"

echo "== Test du root ($SU_BIN) =="
echo "Si le gestionnaire root demande l'autorisation pour Termux, acceptez."
if ! command -v "$SU_BIN" >/dev/null 2>&1; then
  ROOT=absent; SHELLUID=absent; DETAIL="su introuvable dans le PATH de Termux"
else
  OUT0="$("$SU_BIN" -c id 2>&1)"; echo "su -c id      -> $OUT0"
  OUT2="$("$SU_BIN" -c id 2000 2>&1)"; echo "su -c id 2000 -> $OUT2"
  case "$OUT0" in *"uid=0("*|*"uid=0 "*) ROOT=ok ;; *) ROOT=fail ;; esac
  case "$OUT2" in *"uid=2000("*|*"uid=2000 "*) SHELLUID=ok ;; *) SHELLUID=fail ;; esac
  DETAIL="$(printf '%s' "$OUT0" | tr '\t\r\n' '   ' | cut -c1-200)"
fi

{
  echo "ROOT=$ROOT"
  echo "UID2000=$SHELLUID"
  echo "DATE=$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "DETAIL=$DETAIL"
} > "$DIR/root-check.txt"

echo "Résultat : root=$ROOT, utilisateur shell (2000)=$SHELLUID"
[ "$SHELLUID" = ok ] || [ "$ROOT" != ok ] || echo "Conseil : votre su ne gère pas l'uid 2000, choisissez « root complet (uid 0) » dans l'application."
if [ -t 0 ] && [ -z "${ADB_GUARD_NO_PAUSE:-}" ]; then
  echo
  read -r -p "Appuyez sur Entrée pour fermer... " _
fi
[ "$ROOT" = ok ]
