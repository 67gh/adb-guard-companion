#!/usr/bin/env bash
# Tests réels du garde-fou avec un faux binaire adb (exécutés en CI).
set -u
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SCRIPT="$ROOT/app/src/main/assets/adb-guard.sh"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
D="$WORK/guard"; mkdir -p "$D"
cp "$ROOT/app/src/main/assets/policy.conf" "$D/policy.conf"
printf '#!/usr/bin/env bash\necho "FAKE_ADB $*"\n' > "$WORK/adb"; chmod +x "$WORK/adb"
export ADB_GUARD_DIR="$D" ADB_GUARD_ADB="$WORK/adb" ADB_GUARD_NO_LAUNCH=1
PASS=0; FAIL=0

responder() { # $1 = APPROVE|DENY
  for _ in $(seq 1 100); do
    for f in "$D"/pending/*.req; do
      [ -f "$f" ] || continue
      echo "$1" > "$D/responses/$(basename "$f" .req).resp"; return
    done
    sleep 0.1
  done
}
check() { # nom, code attendu, code obtenu, statut attendu dans le journal
  local last; last="$(tail -n 1 "$D/audit.log" | cut -f2)"
  if [ "$2" = "$3" ] && [ "$4" = "$last" ]; then PASS=$((PASS+1)); echo "OK   $1"
  else FAIL=$((FAIL+1)); echo "FAIL $1 (code $3 attendu $2, journal $last attendu $4)"; fi
}
run() { bash "$SCRIPT" "$@" >"$WORK/out" 2>"$WORK/err"; echo $?; }

c=$(run devices); check "devices autorisé" 0 "$c" ALLOWED
grep -q "FAKE_ADB devices" "$WORK/out" && PASS=$((PASS+1)) || { FAIL=$((FAIL+1)); echo "FAIL adb non appelé"; }
c=$(run shell reboot); check "reboot bloqué" 3 "$c" BLOCKED
c=$(run shell pm uninstall com.x); check "pm uninstall bloqué" 3 "$c" BLOCKED
responder APPROVE & c=$(ADB_GUARD_TIMEOUT=10 run shell input tap 10 20); wait
check "input tap approuvé" 0 "$c" APPROVED
grep -q "CONFIRM_UI" "$D/audit.log" && PASS=$((PASS+1)) || { FAIL=$((FAIL+1)); echo "FAIL CONFIRM_UI absent"; }
responder DENY & c=$(ADB_GUARD_TIMEOUT=10 run install app.apk); wait
check "install refusé" 4 "$c" DENIED
c=$(ADB_GUARD_TIMEOUT=1 run shell getprop x\; input tap 1 1); check "métacaractère -> confirmation" 5 "$c" TIMEOUT
grep -P "\tREQUIRE_CONFIRM\t" "$D/audit.log" | grep -q getprop && PASS=$((PASS+1)) || { FAIL=$((FAIL+1)); echo "FAIL métacaractère non confirmé"; }
c=$(ADB_GUARD_TIMEOUT=1 run shell ls); check "défaut CONFIRM + délai" 5 "$c" TIMEOUT
[ -z "$(ls -A "$D/pending")" ] && [ -z "$(ls -A "$D/responses")" ] && PASS=$((PASS+1)) || { FAIL=$((FAIL+1)); echo "FAIL fichiers temporaires restants"; }
mv "$D/policy.conf" "$D/p.bak"; c=$(ADB_GUARD_TIMEOUT=1 run devices); check "sans politique -> CONFIRM" 5 "$c" TIMEOUT
c=$(ADB_GUARD_DIR=/nonexistent run devices); [ "$c" = 2 ] && PASS=$((PASS+1)) || { FAIL=$((FAIL+1)); echo "FAIL dossier absent"; }
c=$(run); [ "$c" = 2 ] && PASS=$((PASS+1)) || { FAIL=$((FAIL+1)); echo "FAIL sans argument"; }

# --- termux-install.sh ---
INST="$ROOT/app/src/main/assets/termux-install.sh"
BIN="$WORK/bin"; mkdir -p "$BIN"; RC="$WORK/bashrc"
cp "$SCRIPT" "$D/adb-guard.sh"
PATH="$WORK:$PATH" ADB_GUARD_BIN_DIR="$BIN" ADB_GUARD_RC="$RC" bash "$INST" "$D" >/dev/null 2>&1
c=$?
[ "$c" = 0 ] && [ -x "$BIN/adb-guard" ] && grep -q "^export ADB_GUARD_DIR=\"$D\"$" "$RC" && PASS=$((PASS+1)) && echo "OK   install" || { FAIL=$((FAIL+1)); echo "FAIL install ($c)"; }
PATH="$WORK:$PATH" ADB_GUARD_BIN_DIR="$BIN" ADB_GUARD_RC="$RC" bash "$INST" "$D" >/dev/null 2>&1
[ "$(grep -c ADB_GUARD_DIR "$RC")" = 1 ] && PASS=$((PASS+1)) && echo "OK   install idempotente" || { FAIL=$((FAIL+1)); echo "FAIL install répétée"; }
ADB_GUARD_BIN_DIR="$BIN" ADB_GUARD_RC="$RC" bash "$INST" "$WORK/vide" >/dev/null 2>&1
[ "$?" = 1 ] && PASS=$((PASS+1)) && echo "OK   install sans fichiers -> erreur" || { FAIL=$((FAIL+1)); echo "FAIL install sans fichiers"; }

# --- termux-pair.sh ---
PAIR="$ROOT/app/src/main/assets/termux-pair.sh"
cat > "$WORK/adbpair" <<'FAKE'
#!/usr/bin/env bash
case "$1" in
  pair) [ "$3" = 123456 ] && echo "Successfully paired to $2" || echo "Failed: Wrong password" ;;
  connect) echo "connected to $2" ;;
  devices) echo "List of devices attached" ;;
esac
FAKE
chmod +x "$WORK/adbpair"
pr() { ADB_GUARD_ADB="$WORK/adbpair" bash "$PAIR" "$@" >/dev/null 2>&1; echo $?; }
[ "$(pr 37000 123456 41000)" = 0 ] && PASS=$((PASS+1)) && echo "OK   appairage + connexion" || { FAIL=$((FAIL+1)); echo "FAIL appairage"; }
[ "$(pr 37000 999999)" = 1 ] && PASS=$((PASS+1)) && echo "OK   mauvais code -> échec" || { FAIL=$((FAIL+1)); echo "FAIL mauvais code"; }
[ "$(pr 37000 12ab56)" = 2 ] && PASS=$((PASS+1)) && echo "OK   code invalide refusé" || { FAIL=$((FAIL+1)); echo "FAIL code invalide"; }
[ "$(pr 99999 123456)" = 2 ] && PASS=$((PASS+1)) && echo "OK   port invalide refusé" || { FAIL=$((FAIL+1)); echo "FAIL port invalide"; }
[ "$(pr - - 41000)" = 0 ] && PASS=$((PASS+1)) && echo "OK   connexion seule" || { FAIL=$((FAIL+1)); echo "FAIL connexion seule"; }

echo "Résultat : $PASS réussis, $FAIL échoués"
[ "$FAIL" -eq 0 ]
