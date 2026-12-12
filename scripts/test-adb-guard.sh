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
export ADB_GUARD_DIR="$D" ADB_GUARD_ADB="$WORK/adb" ADB_GUARD_NO_LAUNCH=1 ADB_GUARD_NO_PAUSE=1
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
grep -qx STATUS=ok "$D/install-status.txt" && PASS=$((PASS+1)) && echo "OK   install-status.txt écrit" || { FAIL=$((FAIL+1)); echo "FAIL install-status"; }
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
cp "$PAIR" "$D/termux-pair.sh"; PAIR="$D/termux-pair.sh"
pr() { ADB_GUARD_ADB="$WORK/adbpair" bash "$PAIR" "$@" >/dev/null 2>&1; echo $?; }
[ "$(pr 37000 123456 41000)" = 0 ] && PASS=$((PASS+1)) && echo "OK   appairage + connexion" || { FAIL=$((FAIL+1)); echo "FAIL appairage"; }
[ "$(pr 37000 999999)" = 1 ] && PASS=$((PASS+1)) && echo "OK   mauvais code -> échec" || { FAIL=$((FAIL+1)); echo "FAIL mauvais code"; }
grep -qx STATUS=fail "$D/pair-status.txt" && ! grep -q 999999 "$D/pair-status.txt" && PASS=$((PASS+1)) && echo "OK   pair-status.txt sans le code" || { FAIL=$((FAIL+1)); echo "FAIL pair-status"; }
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

# --- Délai et rotation via guard.conf ---
T="$WORK/conf"; mkdir -p "$T"; printf 'TIMEOUT=7\nAUDIT_MAX_KB=16\n' > "$T/guard.conf"
head -c 20000 /dev/zero | tr '\0' 'x' > "$T/audit.log"
start=$(date +%s); ADB_GUARD_DIR="$T" bash "$SCRIPT" shell ls >/dev/null 2>&1; c=$?; el=$(( $(date +%s) - start ))
[ "$c" = 5 ] && [ "$el" -ge 6 ] && [ "$el" -le 10 ] && okk "TIMEOUT de guard.conf appliqué (${el}s)" || kko "timeout conf ($c, ${el}s)"
[ -f "$T/audit.log.1" ] && [ "$(wc -l < "$T/audit.log")" -le 2 ] && okk "rotation du journal" || kko "rotation"
printf 'TIMEOUT=1\n' > "$T/guard.conf"
ADB_GUARD_DIR="$T" bash "$SCRIPT" shell ls >/dev/null 2>&1 &
gp=$!; sleep 1.5
grep -qx timeout=120 "$T"/pending/*.req 2>/dev/null && okk "TIMEOUT hors bornes ignoré (120 par défaut)" || kko "timeout bornes"
for f in "$T"/pending/*.req; do echo DENY > "$T/responses/$(basename "$f" .req).resp"; done; wait $gp

# --- termux-selftest.sh (de bout en bout, faux adb) ---
ST="$ROOT/app/src/main/assets/termux-selftest.sh"
S2="$WORK/self"; mkdir -p "$S2"; cp "$ROOT/app/src/main/assets/policy.conf" "$S2/"
printf '#!/usr/bin/env bash\ncase "$1" in devices) printf "List of devices attached\\n127.0.0.1:41000\\tdevice\\n\\n";; shell) shift; echo "$*";; esac\n' > "$WORK/adbself"
chmod +x "$WORK/adbself"
printf '#!/usr/bin/env bash\nexec bash "%s" "$@"\n' "$SCRIPT" > "$WORK/adb-guard"; chmod +x "$WORK/adb-guard"
respond_in() { for _ in $(seq 1 100); do for f in "$1"/pending/*.req; do [ -f "$f" ] || continue; echo "$2" > "$1/responses/$(basename "$f" .req).resp"; return; done; sleep 0.1; done; }
respond_in "$S2" APPROVE &
PATH="$WORK:$PATH" ADB_GUARD_ADB="$WORK/adbself" ADB_GUARD_TIMEOUT=10 bash "$ST" "$S2" >/dev/null 2>&1; c=$?; wait
[ "$c" = 0 ] && grep -qx STATUS=ok "$S2/selftest-status.txt" && okk "auto-test : approuvé" || kko "auto-test approuvé ($c)"
respond_in "$S2" DENY &
PATH="$WORK:$PATH" ADB_GUARD_ADB="$WORK/adbself" ADB_GUARD_TIMEOUT=10 bash "$ST" "$S2" >/dev/null 2>&1; c=$?; wait
[ "$c" = 0 ] && grep -q "refusée" "$S2/selftest-status.txt" && okk "auto-test : refus reconnu" || kko "auto-test refus ($c)"
printf '#!/usr/bin/env bash\necho "List of devices attached"\n' > "$WORK/adbnone"; chmod +x "$WORK/adbnone"
PATH="$WORK:$PATH" ADB_GUARD_ADB="$WORK/adbnone" bash "$ST" "$S2" >/dev/null 2>&1; c=$?
[ "$c" = 1 ] && grep -q "aucun appareil" "$S2/selftest-status.txt" && okk "auto-test : aucun appareil détecté" || kko "auto-test sans appareil ($c)"

# --- Client du terminal intégré (sh) + faux moteur ---
CL="$ROOT/app/src/main/assets/shell/adb-guard-client.sh"
H="$WORK/home"; mkdir -p "$H/run/req" "$H/run/resp"
SH_BIN="$(command -v dash || command -v sh)"
engine() { # $1 = code, $2 = texte ; traite une seule demande
  for _ in $(seq 1 100); do
    for f in "$H"/run/req/*.req; do
      [ -f "$f" ] || continue
      id="$(basename "$f" .req)"; cmd="$(cat "$f")"; rm -f "$f"
      printf '%s|%s\n' "$cmd" "$2" > "$H/run/resp/.$id.tmp"; mv "$H/run/resp/.$id.tmp" "$H/run/resp/$id.out"
      echo "$1" > "$H/run/resp/.$id.c"; mv "$H/run/resp/.$id.c" "$H/run/resp/$id.code"; return
    done
    sleep 0.1
  done
}
cr() { HOME="$H" ADB_GUARD_RUN="$H/run" "$SH_BIN" "$CL" "$@" > "$WORK/cout" 2>"$WORK/cerr"; echo $?; }
engine 0 "ok" & c=$(cr shell getprop x); wait
[ "$c" = 0 ] && grep -qx "shell getprop x|ok" "$WORK/cout" && okk "client terminal : sortie et code 0" || kko "client terminal ($c: $(cat "$WORK/cout"))"
engine 3 "bloqué" & c=$(cr shell reboot); wait
[ "$c" = 3 ] && okk "client terminal : code 3 propagé" || kko "client terminal code 3 ($c)"
[ -z "$(ls -A "$H/run/resp")" ] && okk "client terminal : fichiers de réponse nettoyés" || kko "client terminal nettoyage"
c=$(ADB_GUARD_WAIT=1 cr devices); [ "$c" = 5 ] && [ -z "$(ls -A "$H/run/req")" ] && okk "client terminal : délai sans moteur -> 5" || kko "client terminal délai ($c)"
c=$(cr); [ "$c" = 2 ] && okk "client terminal : sans argument -> 2" || kko "client terminal usage ($c)"
c=$(HOME="$WORK/nowhere" "$SH_BIN" "$CL" devices >/dev/null 2>&1; echo $?); [ "$c" = 2 ] && okk "client terminal : environnement absent -> 2" || kko "client terminal env ($c)"

echo "Résultat : $PASS réussis, $FAIL échoués"
[ "$FAIL" -eq 0 ]
