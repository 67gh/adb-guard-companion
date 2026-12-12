# Profil du terminal intégré d'ADB Guard (chargé au démarrage de chaque session).
# Les noms de fonction avec tiret ne sont pas portables : la saisie « adb-guard ... »
# au début d'une ligne est traduite par l'application ; dans un script, utilisez adb_guard.
export PS1='$ '
alias ll='ls -l'
alias la='ls -la'
adb_guard() { sh "$HOME/bin/adb-guard.sh" "$@"; }
adb_guard_help() { cat "$HOME/README-TERMINAL.txt"; }
cd "$HOME" 2>/dev/null
echo "ADB Guard — terminal intégré. Essayez : adb-guard devices   |   adb-guard-help"
