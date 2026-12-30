#!/usr/bin/env bash
# Restauration d'une archive de backup.sh (ADR-0018, runbook « Restaurer la base »).
#
#   restore.sh [ARCHIVE]                contrôle : restaure dans une base jetable, vérifie, efface (par défaut)
#   restore.sh --production ARCHIVE     remplace la base de production, après confirmation et sauvegarde préalable
#
# ARCHIVE : chemin d'un fichier .dump, ou son seul nom s'il est dans backups/. Pour un contrôle, la plus récente de
# backups/ par défaut ; en production, il faut la nommer.
#
# Le contrôle restaure dans un PostgreSQL jetable (même image que la production, sans réseau, données en mémoire,
# supprimé à la fin) : la production n'est pas touchée. Le mode production commence par ce même contrôle : une archive
# abîmée (copie interrompue) est refusée avant que la base soit effacée.
set -euo pipefail
umask 077

caller_dir=$PWD
script_dir=$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")" && pwd)
cd "$script_dir"
# shellcheck source=deploy/lib.sh
. "$script_dir/lib.sh"
export COMPOSE_FILE="${COMPOSE_FILE:-compose.prod.yaml}"

readonly CHECK_SQL="$script_dir/restore-check.sql"

production=false
if [[ ${1:-} == --production ]]; then
    production=true
    shift
fi
[[ $# -le 1 && ${1:-} != -* ]] || die "usage : restore.sh [ARCHIVE] | restore.sh --production ARCHIVE"
requested=${1:-}

scratch=""
app_stopped=false
database_dropped=false

finish() {
    local status=$?
    if [[ -n $scratch ]]; then
        docker rm -f "$scratch" >/dev/null 2>&1 || true
    fi
    if ((status != 0)) && $database_dropped; then
        log "ÉCHEC après l'effacement de la base de production : l'appli reste ARRÊTÉE."
        log "Relancer la restauration (runbook « Restaurer la base ») avec une autre archive, par exemple ${pre_backup:-la précédente}."
    elif ((status != 0)) && $app_stopped; then
        log "ÉCHEC : la base n'a pas été effacée, redémarrage de l'appli."
        docker compose up -d app || true
    fi
    exit "$status"
}
trap finish EXIT
trap 'exit 130' INT TERM

# Archive demandée : chemin relatif au dossier de l'appelant, sinon nom d'une archive de backups/.
if [[ -z $requested ]]; then
    ! $production || die "préciser l'archive à restaurer en production (ls ${BACKUP_DIR})"
    archive=$(latest_archive)
    [[ -n $archive ]] || die "aucune archive dans ${BACKUP_DIR} : lancer backup.sh"
elif [[ $requested == /* ]]; then
    archive=$requested
elif [[ -f $caller_dir/$requested ]]; then
    archive=$caller_dir/$requested
else
    archive=$BACKUP_DIR/$requested
fi
[[ -f $archive && -r $archive ]] || die "archive introuvable ou illisible par cet utilisateur : ${archive}"

DB_CONTAINER=$(db_container)

# La date vient de l'archive elle-même : celle du fichier change quand on le copie.
contents=$(db_pipe pg_restore --list <"$archive") || die "archive illisible par pg_restore : ${archive}"
created=$(sed -n 's/^; *Archive created at //p' <<<"$contents")
[[ -n $created ]] || die "date de création absente de l'archive : ${archive}"
created_seconds=$(date -d "$created" +%s) || die "date de l'archive illisible : ${created}"
created=$(date -d "@$created_seconds" '+%Y-%m-%d %H:%M')
log "Archive ${archive}, créée le ${created} (il y a $((($(date +%s) - created_seconds) / 3600)) h)"

# Mesures de restore-check.sql, « mesure=valeur », sur la base de production ou sur la base jetable.
production_report() {
    db_psql -At -F= <"$CHECK_SQL"
}
scratch_report() {
    docker exec -i "$scratch" psql -X -q -U restore -d restore -v ON_ERROR_STOP=1 -At -F= <"$CHECK_SQL"
}

# Compare les mesures et refuse une base sans historique Flyway, avec une migration en échec ou sans soirée.
verify() {
    local restored=$1 reference=$2 reference_label=$3
    printf '%-16s %12s %12s\n' mesure sauvegarde "$reference_label"
    local key value
    while IFS='=' read -r key value; do
        printf '%-16s %12s %12s\n' "$key" "$value" "$(sed -n "s/^${key}=//p" <<<"$reference")"
    done <<<"$restored"
    [[ -n $(sed -n 's/^flyway_version=//p' <<<"$restored") ]] || die "aucune migration Flyway dans la sauvegarde"
    [[ $(sed -n 's/^flyway_failed=//p' <<<"$restored") == 0 ]] || die "migration Flyway en échec dans la sauvegarde"
    (($(sed -n 's/^evenings=//p' <<<"$restored") > 0)) || die "aucune soirée dans la sauvegarde"
}

restore_into_scratch() {
    local image
    image=$(docker inspect --format '{{.Config.Image}}' "$DB_CONTAINER")
    scratch="hiver-solidaire-restore-check-$$"
    log "Base jetable ${scratch} (${image}), sans réseau"
    # Sans réseau ni volume, détruite à la fin : l'authentification « trust » n'ouvre rien.
    docker run -d --rm --name "$scratch" --network none --read-only \
        --tmpfs /tmp --tmpfs /run/postgresql --user postgres \
        --cap-drop ALL --security-opt no-new-privileges --memory 512m --pids-limit 256 \
        -e PGDATA=/tmp/pgdata -e POSTGRES_USER=restore -e POSTGRES_DB=restore -e POSTGRES_HOST_AUTH_METHOD=trust \
        "$image" >/dev/null
    local attempt
    for attempt in $(seq 1 60); do
        # TCP local : le serveur provisoire de l'initialisation n'écoute que sur le socket.
        if docker exec "$scratch" pg_isready -q -h 127.0.0.1 -U restore -d restore; then
            break
        fi
        ((attempt < 60)) || die "la base jetable ne démarre pas"
        sleep 1
    done
    log "Restauration dans la base jetable"
    docker exec -i "$scratch" pg_restore -U restore -d restore --no-owner --no-privileges \
        --exit-on-error --single-transaction <"$archive"
}

restore_into_scratch
verify "$(scratch_report)" "$(production_report)" production
if ! $production; then
    log "Contrôle réussi : l'archive se restaure. Noter la date dans le runbook (« Tests de restauration »)."
    exit 0
fi

# --- Production ---------------------------------------------------------------------------------------------------
# shellcheck disable=SC2016 # variable développée dans le conteneur
database=$(db_exec sh -c 'printf %s "$POSTGRES_DB"')
log "ATTENTION : la base de production « ${database} » va être REMPLACÉE par l'archive du ${created}."
log "Tout ce qui a été fait depuis le ${created} sera perdu (inscriptions, comptes, envois)."
read -r -p "Pour confirmer, tapez le nom de la base (${database}) : " answer
[[ $answer == "$database" ]] || die "confirmation incorrecte, rien n'a été modifié"

log "Sauvegarde préalable de la base actuelle"
pre_backup=""
# Sans suppression des archives de plus de 30 jours : celle qu'on va restaurer en est peut-être une.
if "$script_dir/backup.sh" --no-prune; then
    pre_backup=$(latest_archive)
    log "Sauvegarde préalable : ${pre_backup}"
else
    log "La sauvegarde préalable a échoué (base illisible ?)."
    read -r -p "Pour restaurer quand même, sans sauvegarde de l'état actuel, tapez RESTAURER SANS SAUVEGARDE : " answer
    [[ $answer == "RESTAURER SANS SAUVEGARDE" ]] || die "abandon, rien n'a été modifié"
fi

# Verrou de update.sh : le cron de mise à jour ne relancera pas l'appli pendant la restauration.
exec 8<"$script_dir/update.sh"
flock -w 600 8 || die "une mise à jour est en cours depuis 10 minutes : réessayer plus tard"

log "Arrêt de l'appli"
app_stopped=true
docker compose stop app

log "Recréation de la base « ${database} »"
database_dropped=true
# Deux instructions hors transaction (DROP DATABASE l'exige). Nom pris dans le conteneur, cité par psql (:"db").
# shellcheck disable=SC2016 # variables développées dans le conteneur
db_pipe sh -c 'exec psql -X -q -U "$POSTGRES_USER" -d postgres -v ON_ERROR_STOP=1 -v db="$POSTGRES_DB"' <<'SQL'
DROP DATABASE IF EXISTS :"db" WITH (FORCE);
CREATE DATABASE :"db";
SQL

log "Restauration de l'archive"
# shellcheck disable=SC2016 # variables développées dans le conteneur
db_pipe sh -c 'exec pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --exit-on-error --single-transaction' \
    <"$archive"
verify "$(production_report)" "" ""

log "Redémarrage de l'appli"
docker compose up -d app
database_dropped=false
app_stopped=false
app_id=$(docker compose ps -q app)
for attempt in $(seq 1 90); do
    health=$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{end}}' "$app_id")
    [[ $health == healthy ]] && break
    ((attempt < 90)) || die "l'appli n'est pas « healthy » après 3 minutes (docker compose logs app)"
    sleep 2
done
log "Restauration terminée : base revenue au ${created}, appli en service. Sauvegarde préalable : ${pre_backup:-aucune}."
log "À faire : prévenir les coordinateurs (runbook), vérifier le planning et /sante."
