# ADR-0018 — Archive locale copiée à la main, plutôt que restic vers R2

- **Statut** : proposé (remplace l'[ADR-0016](0016-sauvegardes-restic-vers-r2-dans-un-conteneur.md))
- **Date** : 2026-12-29

## Contexte

L'ADR-0016 prévoyait une sauvegarde chaque nuit, chiffrée par restic vers Cloudflare R2. Elle n'a jamais été mise en service : le porteur du projet ne veut pas de sauvegardes chez Cloudflare. Sans dépôt configuré, `backup.sh` échouait et effaçait son dump : le site tournait sans aucune sauvegarde. Il faut tout de suite un moyen simple d'en garder une copie hors du serveur, avant de décider d'une solution plus complète.

## Options envisagées

1. **Garder restic, avec un autre dépôt** (disque local, autre fournisseur) : chiffrement, intégrité et rétention déjà en place, mais un mot de passe, un dépôt et un outil à gérer pour lire une sauvegarde.
2. **Archive `pg_dump` sur le serveur, copiée par `scp`** : un seul fichier, lisible par `pg_restore` sans autre outil. Pas de chiffrement, et rien d'automatique.
3. **La même archive, chiffrée** (gpg, age) : protège les copies, mais ajoute une clé à garder ; perdue, les sauvegardes sont illisibles.

## Décision

L'option 2, à titre provisoire, choisie par le porteur du projet pour sa simplicité :

- `backup.sh`, lancé à la main, écrit `backups/hiver-solidaire-<date>-<heure>.dump` (chmod 600, dossier en 700) et affiche la commande `scp`. Le fichier ne prend son nom qu'une fois complet et relu.
- Après une sauvegarde réussie, il supprime du serveur ses archives de plus de 30 jours, durée annoncée par la notice.
- `restore.sh` lit une archive au lieu d'un dépôt restic. Sans l'intégrité que restic vérifiait, le mode production commence par restaurer l'archive dans une base jetable : une copie tronquée est refusée avant que la base soit effacée.
- restic, son réseau, `backup.env` et le ping de sauvegarde (`BACKUP_PING_URL`) disparaissent.

## Conséquences

- Plus simple : aucun compte, aucune clé, un fichier à copier. Un sous-traitant de moins.
- **La perte de données n'est plus bornée à 24 h** : on perd tout depuis la dernière archive copiée hors du serveur. Aucune alerte si l'on oublie de sauvegarder.
- **Les archives contiennent en clair les données des bénévoles** : elles se gardent sur un disque chiffré, hors de tout dépôt Git, et les copies se suppriment à la main après 30 jours. La notice ne dit plus « chiffrées ».
- Si le poste et le serveur sont au même endroit, un vol ou un incendie peut emporter les deux.
- À reprendre : une sauvegarde automatique, chiffrée, hors site et surveillée.
