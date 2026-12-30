# shellcheck shell=bash
# Fonctions communes à backup.sh, restore.sh et update.sh. Sourcé par ces scripts, jamais exécuté seul.
# Voir deploy/README.md (« Sauvegardes ») et docs/exploitation/runbook.md.

# Dossier des archives de backup.sh, à côté des scripts. HS_BACKUP_DIR (chemin absolu) le remplace dans les tests.
# shellcheck disable=SC2034,SC2154 # lu par backup.sh et restore.sh ; script_dir vient du script qui source ce fichier
readonly BACKUP_DIR="${HS_BACKUP_DIR:-$script_dir/backups}"

log() {
    printf '%s %s\n' "$(date '+%Y-%m-%dT%H:%M:%S%z')" "$*"
}

die() {
    log "ERREUR : $*" >&2
    exit 1
}

# Valeur d'une variable d'un fichier « CLÉ=valeur » (.env), lue sans exécuter le fichier.
env_value() {
    local key=$1 file=$2
    [[ -r $file ]] || return 0
    sed -n "s/^${key}=//p" "$file" | tail -n 1 | sed -e 's/^"\(.*\)"$/\1/' -e "s/^'\(.*\)'$/\1/"
}

# Ping d'un service de surveillance des tâches (healthchecks.io) : « start », puis le code de sortie (0 = succès).
# Seul le code part, jamais de log. Sans URL configurée, rien n'est envoyé. L'URL n'est jamais écrite dans le log.
ping_monitor() {
    local url=$1 suffix=$2
    [[ -n $url ]] || return 0
    curl -fsS -m 10 --retry 3 -o /dev/null "${url%/}/${suffix}" \
        || log "Avertissement : ping de surveillance impossible (${suffix})"
}

# Conteneur de la base de production (service « db »). HS_DB_CONTAINER le remplace dans les tests.
db_container() {
    if [[ -n ${HS_DB_CONTAINER:-} ]]; then
        printf '%s' "$HS_DB_CONTAINER"
        return
    fi
    local id
    id=$(docker compose ps -q db)
    [[ -n $id ]] || die "conteneur db introuvable : la base tourne-t-elle ? (docker compose ps)"
    printf '%s' "$id"
}

# Commande dans le conteneur de la base (DB_CONTAINER, fixé par l'appelant). Les variables POSTGRES_* sont celles du
# conteneur : le script ne lit jamais le mot de passe de la base. db_exec ne lit rien sur l'entrée standard (elle
# garde la réponse aux confirmations) ; db_pipe lui transmet son entrée.
db_exec() {
    docker exec "$DB_CONTAINER" "$@" </dev/null
}

db_pipe() {
    docker exec -i "$DB_CONTAINER" "$@"
}

# psql sur la base de production (requêtes sur l'entrée standard), en tant que son propriétaire, par le socket local.
db_psql() {
    # shellcheck disable=SC2016 # variables développées dans le conteneur
    db_pipe sh -c 'exec psql -X -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1 "$@"' psql "$@"
}

# Archive la plus récente du dossier des archives (la date est dans le nom), ou rien s'il n'y en a pas.
latest_archive() {
    find "$BACKUP_DIR" -maxdepth 1 -type f -name 'hiver-solidaire-*.dump' 2>/dev/null | LC_ALL=C sort | tail -n 1
}
