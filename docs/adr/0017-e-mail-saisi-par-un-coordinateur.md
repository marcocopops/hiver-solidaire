# ADR-0017 — Adresse e-mail saisie par un coordinateur, sans vérification préalable

- **Statut** : proposé
- **Date** : 2026-12-13

## Contexte

Certains bénévoles n'arrivent pas à utiliser le site, mais veulent recevoir les e-mails de confirmation et les rappels. Jusqu'ici, un coordinateur ne pouvait créer qu'un bénévole **sans e-mail** (§6 « Fiche soirée ») : il ne reçoit rien et ne peut pas se connecter. Toute adresse en base avait été prouvée par un lien magique (ADR-0003, §7 « Création du compte »).

Le compte est retrouvé par son adresse à la connexion (`VolunteerService.findOrCreate`). Une adresse saisie par un coordinateur sert donc aussi d'identifiant de connexion.

## Options envisagées

1. **Adresse saisie, utilisée tout de suite** : le bénévole reçoit ses e-mails dès sa création et peut se connecter par lien magique, son profil déjà rempli. C'est simple. Inconvénient : une faute de frappe qui tombe sur l'adresse d'un tiers lui envoie les confirmations (pseudo, dates) et lui permet de se connecter au compte, donc de voir le nom et le téléphone du bénévole.
2. **Adresse en attente jusqu'à confirmation** : un e-mail de vérification part, et l'adresse ne sert qu'une fois confirmée. C'est plus sûr, mais il faut un nouvel état, une nouvelle table de jetons et un nouvel e-mail, pour des bénévoles qui, justement, utilisent peu les outils en ligne.
3. **Adresse pour les e-mails seulement, sans connexion** : la connexion par cette adresse serait refusée ou créerait un autre compte. Cela crée deux comptes pour une même adresse, contre la contrainte `volunteer_email_unique`, et le risque d'envoi à un tiers demeure.

## Décision

Option 1 : l'adresse saisie par le coordinateur est enregistrée normalisée (`EmailAddress`, même règle qu'à la connexion) et sert tout de suite, pour les e-mails comme pour la connexion. Une vingtaine de bénévoles, que les coordinateurs connaissent et appellent : relire l'adresse avec le bénévole suffit.

- Une adresse déjà portée par un bénévole au profil rempli est refusée : jamais de doublon, jamais de rattachement à un compte déjà utilisé.
- Une adresse dont le compte est resté sans profil (connexion commencée puis abandonnée) : ce compte est complété plutôt que refusé. C'est le cas typique d'un bénévole qui n'a pas réussi à s'inscrire.
- Le formulaire rappelle de vérifier l'adresse avec le bénévole. La fiche bénévole l'affiche en entier.
- La création reste auditée (`VOLUNTEER_CREATED`, identifiants seulement) ; l'adresse n'est jamais journalisée.

## Conséquences

- Plus de distinction de fond entre bénévole « téléphone » et bénévole « en ligne » : l'e-mail est facultatif à la création par un coordinateur.
- Une adresse en base n'est plus toujours prouvée : le cahier des charges §7 le dit. Une faute de frappe se corrige en supprimant le bénévole puis en le recréant, puisque l'adresse ne se modifie pas dans cette version.
- Le garde-fou des domaines réservés (`RecipientGuard`) s'applique à ces adresses comme aux autres.
