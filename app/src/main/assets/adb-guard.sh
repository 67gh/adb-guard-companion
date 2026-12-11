#!/data/data/com.termux/files/usr/bin/bash
# adb-guard.sh — garde-fou ADB pour un agent local dans Termux.
# Déployé par ADB Guard Companion. Usage : adb-guard <arguments adb...>
#
# Codes de sortie : code de la commande si exécutée ; 2 = configuration ; 3 = bloqué ;
#                   4 = refusé ; 5 = délai expiré ; 6 = non pris en charge en mode root.
#
# Deux modes (guard.conf, écrit par l'application) :
#   BACKEND=adb  : ADB sans fil en 127.0.0.1 (par défaut)
#   BACKEND=root : su (KernelSU / Magisk / APatch), sans débogage sans fil.
#                  ROOT_UID=2000 (utilisateur shell, comme adb) ou 0 (root complet).
#
# IMPORTANT : ce script est un garde-fou contre les erreurs d'un agent coopératif,
# pas une frontière de sécurité. Un processus Termux peut appeler adb directement.
set -u

GUARD_DIR="${ADB_GUARD_DIR:-$HOME/storage/shared/Documents/adb-guard}"
POLICY="$GUARD_DIR/policy.conf"
AUDIT="$GUARD_DIR/audit.log"
PENDING_DIR="$GUARD_DIR/pending"
RESP_DIR="$GUARD_DIR/responses"
ADB_BIN="${ADB_GUARD_ADB:-adb}"
COMPANION="com.adbguard.companion/.MainActivity"

# Lecture de guard.conf : clés connues et valeurs validées uniquement (jamais « source »).
BACKEND=adb
ROOT_UID=2000
SU_BIN=su
CONF_TIMEOUT=120
AUDIT_MAX_KB=1024
if [ -f "$GUARD_DIR/guard.conf" ]; then
  while IFS='=' read -r key value || [ -n "$key" ]; do
    value="${value%$'\r'}"
    case "$key" in
      BACKEND) case "$value" in adb|root) BACKEND="$value" ;; esac ;;
      ROOT_UID) [[ "$value" =~ ^[0-9]{1,5}$ ]] && ROOT_UID="$value" ;;
      SU_BIN) [[ "$value" =~ ^[A-Za-z0-9/._-]+$ ]] && SU_BIN="$value" ;;
      TIMEOUT) [[ "$value" =~ ^[0-9]{1,4}$ ]] && [ "$value" -ge 5 ] && [ "$value" -le 3600 ] && CONF_TIMEOUT="$value" ;;
      AUDIT_MAX_KB) [[ "$value" =~ ^[0-9]{1,6}$ ]] && [ "$value" -ge 16 ] && AUDIT_MAX_KB="$value" ;;
    esac
  done < "$GUARD_DIR/guard.conf"
fi
BACKEND="${ADB_GUARD_BACKEND:-$BACKEND}"
SU_BIN="${ADB_GUARD_SU:-$SU_BIN}"
TIMEOUT="${ADB_GUARD_TIMEOUT:-$CONF_TIMEOUT}"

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
# Rotation simple : au-delà de AUDIT_MAX_KB, audit.log devient audit.log.1 (une seule archive).
rotate_audit() {
  [ -f "$AUDIT" ] || return 0
  local size
  size="$(wc -c < "$AUDIT" 2>/dev/null | tr -d ' ')"
  if [ -n "$size" ] && [ "$size" -gt $((AUDIT_MAX_KB * 1024)) ]; then
    mv -f "$AUDIT" "$AUDIT.1" 2>/dev/null || true
  fi
}
log() { rotate_audit; printf '%s\t%s\t%s\t%s\n' "$(now)" "$1" "$2" "$CMD" >> "$AUDIT"; }

# Exécute une chaîne via su avec l'utilisateur choisi.
su_run() {
  if [ "$ROOT_UID" = 0 ]; then "$SU_BIN" -c "$1"; else "$SU_BIN" -c "$1" "$ROOT_UID"; fi
}

unsupported() {
  log UNSUPPORTED "$ID"
  echo "adb-guard: non pris en charge en mode root : $1" >&2
  exit 6
}

# Chemins acceptés pour push / pull / install en mode root (pas de guillemets ni d'espaces).
safe_path() { [[ "$1" =~ ^[A-Za-z0-9._/@+-]+$ ]]; }

# Traduction des sous-commandes adb courantes vers su.
run_root() {
  local args=("$@")
  if [ "${args[0]:-}" = "-s" ]; then args=("${args[@]:2}"); fi
  local sub="${args[0]:-}"
  local rest=("${args[@]:1}")
  case "$sub" in
    devices) printf 'List of devices attached\nroot-local\tdevice\n\n'; exit 0 ;;
    get-state) echo device; exit 0 ;;
    get-serialno) echo root-local; exit 0 ;;
    version) echo "adb-guard mode root ($SU_BIN, uid $ROOT_UID)"; exit 0 ;;
    shell|exec-out)
      [ "${#rest[@]}" -gt 0 ] || unsupported "shell interactif"
      su_run "${rest[*]}"
      exit $?
      ;;
    push)
      [ "${#rest[@]}" -eq 2 ] && safe_path "${rest[0]}" && safe_path "${rest[1]}" || unsupported "push (2 chemins simples attendus)"
      [ -f "${rest[0]}" ] || unsupported "fichier local introuvable : ${rest[0]}"
      su_run "cat > '${rest[1]}'" < "${rest[0]}"
      exit $?
      ;;
    pull)
      [ "${#rest[@]}" -eq 2 ] && safe_path "${rest[0]}" && safe_path "${rest[1]}" || unsupported "pull (2 chemins simples attendus)"
      local dest="${rest[1]}"
      [ -d "$dest" ] && dest="$dest/$(basename "${rest[0]}")"
      su_run "cat '${rest[0]}'" > "$dest"
      exit $?
      ;;
    install)
      local flags=() apk="" a
      for a in "${rest[@]}"; do
        case "$a" in
          -r|-d|-g|-t) flags+=("$a") ;;
          -*) unsupported "option install $a" ;;
          *) apk="$a" ;;
        esac
      done
      [ -n "$apk" ] && safe_path "$apk" && [ -f "$apk" ] || unsupported "install (APK local introuvable)"
      local size
      size="$(wc -c < "$apk" | tr -d ' ')"
      su_run "pm install ${flags[*]} -S $size" < "$apk"
      exit $?
      ;;
    *) unsupported "adb $sub" ;;
  esac
}

execute() {
  if [ "$BACKEND" = root ]; then run_root "$@"; else exec "$ADB_BIN" "$@"; fi
}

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
    execute "$@"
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
    execute "$@"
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
