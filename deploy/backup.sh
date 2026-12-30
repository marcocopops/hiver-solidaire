#!/usr/bin/env bash
# Sauvegarde de la base dans une archive locale, à copier ensuite sur le poste du porteur du projet (ADR-0018).
# Lancée à la main sur le serveur (deploy/README.md, « Sauvegardes ») :
#
#   backup.sh              crée backups/hiver-solidaire-<date>-<heure>.dump, affiche la commande scp, puis supprime du
#                          serveur les archives de plus de 30 jours (durée annoncée par la notice)
#   backup.sh --no-prune   sans cette suppression (sauvegarde préalable de restore.sh : l'archive qu'on restaure peut
#                          avoir plus de 30 jours)
#
# L'archive N'EST PAS chiffrée : elle contient les noms, e-mails et téléphones des bénévoles. Lisible par son seul
# propriétaire (chmod 600). Elle ne contient pas .env, à garder dans un gestionnaire de mots de passe.
set -euo pipefail
umask 077

script_dir=$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")" && pwd)
cd "$script_dir"
# shellcheck source=deploy/lib.sh
. "$script_dir/lib.sh"
export COMPOSE_FILE="${COMPOSE_FILE:-compose.prod.yaml}"

readonly RETENTION_DAYS=30

prune=true
if [[ ${1:-} == --no-prune && $# -eq 1 ]]; then
    prune=false
elif [[ $# -gt 0 ]]; then
    die "usage : backup.sh [--no-prune]"
fi

partial=""
finish() {
    local status=$?
    [[ -z $partial ]] || rm -f -- "$partial"
    ((status == 0)) || log "ÉCHEC de la sauvegarde (code ${status})"
    exit "$status"
}
trap finish EXIT
trap 'exit 130' INT TERM

# Une seule sauvegarde à la fois (verrou sur le script lui-même).
exec 9<"$script_dir/backup.sh"
flock -n 9 || die "une sauvegarde est déjà en cours"

install -d -m 700 -- "$BACKUP_DIR" || die "dossier des archives impossible à créer : ${BACKUP_DIR}"
DB_CONTAINER=$(db_container)

# Écrite sous un nom caché, renommée une fois complète et relue : un fichier .dump est toujours une sauvegarde entière.
archive_name() {
    printf '%s/hiver-solidaire-%s.dump' "$BACKUP_DIR" "$(date +%Y-%m-%d-%H%M%S)"
}
archive=$(archive_name)
while [[ -e $archive ]]; do
    # Deux sauvegardes dans la même seconde : jamais d'écrasement, la suivante attend la seconde d'après.
    sleep 1
    archive=$(archive_name)
done
partial=$(mktemp "$BACKUP_DIR/.partial.XXXXXX")

log "Dump de la base"
# shellcheck disable=SC2016 # variables développées dans le conteneur
db_exec sh -c 'exec pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" --format=custom' >"$partial"
db_pipe pg_restore --list <"$partial" >/dev/null || die "dump illisible par pg_restore"
mv -- "$partial" "$archive"
partial=""
log "Archive créée : ${archive} ($(stat -c %s "$archive") octets)"

if $prune; then
    # Seulement les archives de ce script, et seulement après une sauvegarde réussie.
    find "$BACKUP_DIR" -maxdepth 1 -type f -name 'hiver-solidaire-*.dump' -mmin "+$((RETENTION_DAYS * 24 * 60))" \
        -print -delete | while IFS= read -r old; do
        log "Archive de plus de ${RETENTION_DAYS} jours supprimée : ${old}"
    done
fi

log "Sauvegarde terminée. À lancer sur votre poste, hors d'un dépôt Git (données personnelles) :"
printf "  mkdir -p -m 700 ~/sauvegardes-hs && scp -p '%s@%s:%s' ~/sauvegardes-hs/\n" "$(id -un)" "$(uname -n)" "$archive"
