#!/system/bin/sh
# adb-guard (terminal intégré) : transmet la commande au moteur de l'application,
# qui applique la politique, demande la validation si nécessaire, puis exécute.
# Exécuté avec « sh adb-guard.sh <commande adb> » (Android interdit d'exécuter
# directement un fichier du stockage de l'application, mais pas de le lire avec sh).
#
# Codes de sortie : code de la commande ; 2 = environnement ; 3 = bloqué ; 4 = refusé ;
#                   5 = délai ou pas de réponse ; 6 = non pris en charge.
RUN="${ADB_GUARD_RUN:-$HOME/run}"
WAIT="${ADB_GUARD_WAIT:-900}"

if [ "$#" -eq 0 ]; then
  echo "usage: adb-guard <commande adb>   (ex. adb-guard shell getprop ro.product.model)" >&2
  exit 2
fi
if [ ! -d "$RUN/req" ] || [ ! -d "$RUN/resp" ]; then
  echo "adb-guard: environnement non installé (application > Préparation > Réparer / réinstaller)" >&2
  exit 2
fi

CMD="$*"
ID="$$-$(date +%s)-${RANDOM:-0}"
while [ -e "$RUN/resp/$ID.code" ] || [ -e "$RUN/req/$ID.req" ]; do ID="$ID-1"; done

# Écriture atomique : le moteur ne voit jamais une demande à moitié écrite.
printf '%s\n' "$CMD" > "$RUN/req/.$ID.tmp" && mv "$RUN/req/.$ID.tmp" "$RUN/req/$ID.req" || {
  echo "adb-guard: écriture de la demande impossible" >&2
  exit 2
}

i=0
MAXI=$((WAIT * 5))
while [ ! -f "$RUN/resp/$ID.code" ]; do
  sleep 0.2 2>/dev/null || sleep 1
  i=$((i + 1))
  if [ "$i" -gt "$MAXI" ]; then
    rm -f "$RUN/req/$ID.req"
    echo "adb-guard: pas de réponse de l'application (est-elle ouverte ?)" >&2
    exit 5
  fi
done

CODE="$(head -n 1 "$RUN/resp/$ID.code" | tr -d '\r\n ')"
[ -f "$RUN/resp/$ID.out" ] && cat "$RUN/resp/$ID.out"
rm -f "$RUN/resp/$ID.out" "$RUN/resp/$ID.code"
case "$CODE" in ''|*[!0-9]*) CODE=1 ;; esac
exit "$CODE"
