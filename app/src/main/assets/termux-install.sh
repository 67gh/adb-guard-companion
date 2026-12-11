#!/data/data/com.termux/files/usr/bin/bash
# termux-install.sh — installe ou met à jour adb-guard dans Termux.
# Lancé par ADB Guard Companion (RUN_COMMAND) ou à la main : bash termux-install.sh <dossier>
set -u
DIR="${1:-${ADB_GUARD_DIR:-$HOME/storage/shared/Documents/adb-guard}}"
BIN_DIR="${ADB_GUARD_BIN_DIR:-${PREFIX:-/data/data/com.termux/files/usr}/bin}"
RC="${ADB_GUARD_RC:-$HOME/.bashrc}"

echo "== Installation d'adb-guard =="
if [ ! -f "$DIR/adb-guard.sh" ]; then
  echo "ERREUR : $DIR/adb-guard.sh introuvable."
  echo "Lancez « termux-setup-storage », puis le déploiement depuis l'application."
  exit 1
fi

BACKEND="$(grep -m1 '^BACKEND=' "$DIR/guard.conf" 2>/dev/null | cut -d= -f2 | tr -d '\r')"
if [ "$BACKEND" = root ]; then
  echo "Mode root : android-tools n'est pas nécessaire."
elif ! command -v adb >/dev/null 2>&1; then
  if command -v pkg >/dev/null 2>&1; then
    echo "Installation d'android-tools..."
    pkg install -y android-tools || { echo "ERREUR : pkg install a échoué"; exit 1; }
  else
    echo "ERREUR : adb absent et pkg indisponible"
    exit 1
  fi
fi

cp "$DIR/adb-guard.sh" "$BIN_DIR/adb-guard" && chmod 700 "$BIN_DIR/adb-guard" || {
  echo "ERREUR : copie vers $BIN_DIR impossible"
  exit 1
}

touch "$RC"
if grep -q '^export ADB_GUARD_DIR=' "$RC"; then
  sed -i "s|^export ADB_GUARD_DIR=.*|export ADB_GUARD_DIR=\"$DIR\"|" "$RC"
else
  printf 'export ADB_GUARD_DIR="%s"\n' "$DIR" >> "$RC"
fi

echo "OK : $BIN_DIR/adb-guard installé, ADB_GUARD_DIR=$DIR"
echo "Ouvrez une nouvelle session Termux (ou « source ~/.bashrc ») avant d'utiliser adb-guard."
