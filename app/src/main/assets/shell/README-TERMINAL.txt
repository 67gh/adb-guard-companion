Terminal intégré d'ADB Guard
============================

Ce terminal est le shell d'Android (sh + outils de base). Ce n'est pas un Linux complet :
pas de gestionnaire de paquets, pas d'apt, pas de Node. Il n'est pas interactif
au sens d'un vrai terminal (pas de vi, top, less).

Commandes utiles
  adb-guard devices                         liste « l'appareil » (mode root)
  adb-guard shell getprop ro.product.model  commande exécutée via su, selon la politique
  adb-guard shell input tap 100 200         action sensible : demande votre validation
  adb-guard-help                            affiche cette aide
  ls, cat, cp, mv, rm, mkdir, echo, grep, sed, awk, find, date, ...   outils Android (toybox)

Dans un script ou après un « ; » ou un « && », écrivez adb_guard (avec un tiret bas) au lieu de adb-guard.

Codes de sortie d'adb-guard : 3 bloqué, 4 refusé, 5 délai, 6 non pris en charge.

Dossiers (dans le stockage privé de l'application, ce terminal est dans « home »)
  bin/        scripts d'ADB Guard
  run/        échanges avec le moteur de l'application (ne pas modifier)
  logs/       journaux
  tmp/        fichiers temporaires
  AGENT_MEMORY.md   règles données à un agent

Les commandes tapées directement ici (hors adb-guard) sont exécutées sans filtrage :
c'est votre terminal. La politique s'applique à ce qui passe par adb-guard.
