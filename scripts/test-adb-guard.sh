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

# --- Mode root (faux su) ---
R="$WORK/root"; mkdir -p "$R"
cat > "$WORK/su" <<'FAKE'
#!/usr/bin/env bash
# Faux su : su -c "cmd" [uid]
[ "$1" = "-c" ] || exit 99
CMD="$2"; UIDV="${3:-0}"
export FAKE_UID="$UIDV"
exec bash -c "$CMD"
FAKE
cat > "$WORK/pm" <<'FAKE'
#!/usr/bin/env bash
# Faux pm : compte les octets reçus sur stdin
[ "$1" = install ] || exit 1
n="$(wc -c | tr -d ' ')"
for a in "$@"; do last="$a"; done
[ "$n" = "$last" ] && echo "Success $*" || { echo "Failure size $n != $last"; exit 1; }
FAKE
chmod +x "$WORK/su" "$WORK/pm"
printf 'BACKEND=root\nROOT_UID=2000\nSU_BIN=%s\n' "$WORK/su" > "$R/guard.conf"
cat > "$R/policy.conf" <<'POL'
BLOCK (^|[ /])(su|ksud|magisk|apd|reboot)( |$)
ALLOW ^(-s [^ ]+ )?(devices|shell echo|shell id|push|pull|install|reverse)( |$)
POL
rr() { ADB_GUARD_DIR="$R" PATH="$WORK:$PATH" bash "$SCRIPT" "$@" >"$WORK/out" 2>"$WORK/err"; echo $?; }
rlast() { tail -n 1 "$R/audit.log" | cut -f2; }
okk() { PASS=$((PASS+1)); echo "OK   $1"; }
kko() { FAIL=$((FAIL+1)); echo "FAIL $1"; }

c=$(rr devices); [ "$c" = 0 ] && grep -q "root-local" "$WORK/out" && okk "root: devices" || kko "root: devices"
c=$(rr shell echo bonjour); [ "$c" = 0 ] && grep -qx bonjour "$WORK/out" && okk "root: shell via su" || kko "root: shell ($c)"
c=$(rr shell echo '$FAKE_UID'); grep -qx 2000 "$WORK/out" && okk "root: uid 2000 transmis" || kko "root: uid ($(cat "$WORK/out"))"
c=$(rr -s x shell echo ok); grep -qx ok "$WORK/out" && okk "root: préfixe -s ignoré" || kko "root: -s"
echo "contenu" > "$WORK/f.txt"
c=$(rr push "$WORK/f.txt" "$WORK/remote.txt"); [ "$c" = 0 ] && grep -qx contenu "$WORK/remote.txt" && okk "root: push" || kko "root: push"
c=$(rr pull "$WORK/remote.txt" "$WORK/back.txt"); [ "$c" = 0 ] && grep -qx contenu "$WORK/back.txt" && okk "root: pull" || kko "root: pull"
head -c 1234 /dev/urandom > "$WORK/a.apk"
c=$(rr install -r "$WORK/a.apk"); [ "$c" = 0 ] && grep -q "Success install -r -S 1234" "$WORK/out" && okk "root: install via pm -S" || kko "root: install ($(cat "$WORK/out"))"
c=$(rr reverse tcp:1 tcp:1); [ "$c" = 6 ] && [ "$(rlast)" = UNSUPPORTED ] && okk "root: commande non prise en charge -> 6" || kko "root: unsupported ($c)"
c=$(rr push "$WORK/f.txt" "/x y"); [ "$c" = 6 ] && okk "root: chemin dangereux refusé" || kko "root: chemin ($c)"
c=$(rr shell /system/bin/su -c id); [ "$c" = 3 ] && okk "root: su bloqué même par chemin" || kko "root: su ($c)"
sed -i 's/ROOT_UID=2000/ROOT_UID=0/' "$R/guard.conf"
c=$(rr shell echo '$FAKE_UID'); grep -qx 0 "$WORK/out" && okk "root: uid 0" || kko "root: uid 0"
printf 'BACKEND=root\nSU_BIN=$(touch %s/pwned)\n' "$WORK" > "$R/guard.conf"
c=$(rr devices); [ ! -e "$WORK/pwned" ] && okk "guard.conf : valeur malveillante ignorée" || kko "guard.conf injection"

# --- termux-root-check.sh ---
RC_SCRIPT="$ROOT/app/src/main/assets/termux-root-check.sh"
printf 'BACKEND=root\nSU_BIN=%s\n' "$WORK/su" > "$R/guard.conf"
cat > "$WORK/su" <<'FAKE'
#!/usr/bin/env bash
[ "$1" = "-c" ] || exit 99
if [ -n "${3:-}" ]; then echo "uid=$3(shell) gid=$3(shell)"; else echo "uid=0(root) gid=0(root)"; fi
FAKE
chmod +x "$WORK/su"
bash "$RC_SCRIPT" "$R" >/dev/null 2>&1
grep -qx ROOT=ok "$R/root-check.txt" && grep -qx UID2000=ok "$R/root-check.txt" && okk "root-check : ok" || kko "root-check"
printf '#!/usr/bin/env bash\necho "Permission denied"\nexit 1\n' > "$WORK/su"
bash "$RC_SCRIPT" "$R" >/dev/null 2>&1; c=$?
[ "$c" = 1 ] && grep -qx ROOT=fail "$R/root-check.txt" && okk "root-check : refus détecté" || kko "root-check refus"

# install.sh en mode root : n'exige pas adb
cp "$SCRIPT" "$R/adb-guard.sh"; printf 'BACKEND=root\n' > "$R/guard.conf"
PATH="/usr/bin:/bin" ADB_GUARD_BIN_DIR="$BIN" ADB_GUARD_RC="$WORK/rc2" bash "$INST" "$R" >/dev/null 2>&1
[ "$?" = 0 ] && okk "install en mode root sans adb" || kko "install root"

echo "Résultat : $PASS réussis, $FAIL échoués"
[ "$FAIL" -eq 0 ]
