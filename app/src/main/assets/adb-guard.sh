#!/data/data/com.termux/files/usr/bin/bash
# adb-guard.sh — garde-fou ADB pour un agent local dans Termux.
# Déployé par ADB Guard Companion. Usage : adb-guard <arguments adb...>
#
# Codes de sortie : code d'adb si exécuté ; 2 = configuration ; 3 = bloqué ;
#                   4 = refusé ; 5 = délai de validation expiré.
#
# IMPORTANT : ce script est un garde-fou contre les erreurs d'un agent coopératif,
# pas une frontière de sécurité. Un processus Termux peut appeler adb directement.
set -u

GUARD_DIR="${ADB_GUARD_DIR:-$HOME/storage/shared/Documents/adb-guard}"
POLICY="$GUARD_DIR/policy.conf"
AUDIT="$GUARD_DIR/audit.log"
PENDING_DIR="$GUARD_DIR/pending"
RESP_DIR="$GUARD_DIR/responses"
TIMEOUT="${ADB_GUARD_TIMEOUT:-120}"
ADB_BIN="${ADB_GUARD_ADB:-adb}"
COMPANION="com.adbguard.companion/.MainActivity"

if [ "$#" -eq 0 ]; then
  echo "usage: adb-guard <arguments adb...>" >&2
  exit 2
fi
if [ ! -d "$GUARD_DIR" ]; then
  echo "adb-guard: dossier introuvable : $GUARD_DIR (définissez ADB_GUARD_DIR)" >&2
  exit 2
fi
mkdir -p "$PENDING_DIR" "$RESP_DIR" || exit 2

# Commande sur une ligne, sans tabulation (format du journal).
CMD="$(printf '%s' "$*" | tr '\t\r\n' '   ')"

now() { date -u +%Y-%m-%dT%H:%M:%SZ; }
log() { printf '%s\t%s\t%s\t%s\n' "$(now)" "$1" "$2" "$CMD" >> "$AUDIT"; }

# Première règle correspondante de policy.conf ; défaut : CONFIRM.
classify() {
  local line action re
  if [ -f "$POLICY" ]; then
    while IFS= read -r line || [ -n "$line" ]; do
      line="${line%$'\r'}"
      case "$line" in ''|'#'*) continue ;; esac
      action="${line%% *}"
      re="${line#* }"
      [ "$action" = "$line" ] && continue
      case "$action" in ALLOW|BLOCK|CONFIRM|CONFIRM_UI) ;; *) continue ;; esac
      if [[ "$CMD" =~ $re ]]; then
        echo "$action"
        return
      fi
    done < "$POLICY"
  fi
  echo CONFIRM
}

ID="$(date +%s)-$$-$RANDOM"
DECISION="$(classify)"

case "$DECISION" in
  ALLOW)
    log ALLOWED "$ID"
    exec "$ADB_BIN" "$@"
    ;;
  BLOCK)
    log BLOCKED "$ID"
    echo "adb-guard: BLOQUÉ par la politique : adb $CMD" >&2
    exit 3
    ;;
esac

STATUS=REQUIRE_CONFIRM
[ "$DECISION" = CONFIRM_UI ] && STATUS=CONFIRM_UI

REQ="$PENDING_DIR/$ID.req"
TMP="$PENDING_DIR/.$ID.tmp"
{
  echo "id=$ID"
  echo "status=$STATUS"
  echo "created=$(now)"
  echo "timeout=$TIMEOUT"
  echo "command=$CMD"
} > "$TMP" && mv "$TMP" "$REQ" || exit 2
log "$STATUS" "$ID"

if [ -z "${ADB_GUARD_NO_LAUNCH:-}" ]; then
  am start -n "$COMPANION" >/dev/null 2>&1 || true
  if command -v termux-notification >/dev/null 2>&1; then
    termux-notification --id adbguard --title "ADB Guard : validation requise" \
      --content "adb $CMD" >/dev/null 2>&1 || true
  fi
fi
echo "adb-guard: validation requise ($STATUS, id $ID, ${TIMEOUT}s) : adb $CMD" >&2

RESP="$RESP_DIR/$ID.resp"
ANSWER=""
i=0
while [ "$i" -lt "$TIMEOUT" ]; do
  if [ -f "$RESP" ]; then
    ANSWER="$(head -n 1 "$RESP" | tr -d '\r\n ')"
    break
  fi
  sleep 1
  i=$((i + 1))
done
rm -f "$REQ" "$RESP"

case "$ANSWER" in
  APPROVE)
    log APPROVED "$ID"
    exec "$ADB_BIN" "$@"
    ;;
  "")
    log TIMEOUT "$ID"
    echo "adb-guard: délai expiré, commande non exécutée" >&2
    exit 5
    ;;
  *)
    log DENIED "$ID"
    echo "adb-guard: refusé par l'utilisateur" >&2
    exit 4
    ;;
esac
