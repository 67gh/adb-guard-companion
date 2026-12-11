#!/data/data/com.termux/files/usr/bin/bash
# termux-install.sh — installe ou met à jour adb-guard dans Termux.
# Lancé par ADB Guard Companion (RUN_COMMAND) ou à la main : bash termux-install.sh <dossier>
# Écrit install-status.txt dans le dossier pour que l'application affiche le résultat.
set -u
DIR="${1:-${ADB_GUARD_DIR:-$HOME/storage/shared/Documents/adb-guard}}"
BIN_DIR="${ADB_GUARD_BIN_DIR:-${PREFIX:-/data/data/com.termux/files/usr}/bin}"
RC="${ADB_GUARD_RC:-$HOME/.bashrc}"
STATUS_FILE="$DIR/install-status.txt"

# Termux ferme aussitôt une session terminée avec succès : on attend Entrée
# pour que le résultat reste lisible.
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

echo "== Installation d'adb-guard =="
echo "Dossier : $DIR"
[ -f "$DIR/adb-guard.sh" ] || finish 1 "ERREUR : $DIR/adb-guard.sh introuvable. Lancez « termux-setup-storage », puis « Déployer » dans l'application."

BACKEND="$(grep -m1 '^BACKEND=' "$DIR/guard.conf" 2>/dev/null | cut -d= -f2 | tr -d '\r')"
if [ "$BACKEND" = root ]; then
  echo "Mode root : android-tools n'est pas nécessaire."
elif ! command -v adb >/dev/null 2>&1; then
  if command -v pkg >/dev/null 2>&1; then
    echo "Installation d'android-tools..."
    pkg install -y android-tools || finish 1 "ERREUR : pkg install android-tools a échoué"
  else
    finish 1 "ERREUR : adb absent et pkg indisponible"
  fi
fi

cp "$DIR/adb-guard.sh" "$BIN_DIR/adb-guard" && chmod 700 "$BIN_DIR/adb-guard" \
  || finish 1 "ERREUR : copie vers $BIN_DIR impossible"

touch "$RC"
if grep -q '^export ADB_GUARD_DIR=' "$RC"; then
  sed -i "s|^export ADB_GUARD_DIR=.*|export ADB_GUARD_DIR=\"$DIR\"|" "$RC"
else
  printf 'export ADB_GUARD_DIR="%s"\n' "$DIR" >> "$RC"
fi

echo "Ouvrez une nouvelle session Termux (ou « source ~/.bashrc ») avant d'utiliser adb-guard."
finish 0 "OK : adb-guard installé dans $BIN_DIR (mode ${BACKEND:-adb})"
