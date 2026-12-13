package com.marcantoinemeunier.hiversolidaire.benevole;

import java.time.Instant;
import java.util.UUID;

/**
 * Coordonnées d'un bénévole, pour le back-office seulement (cahier des charges §2 : seuls les coordinateurs les voient).
 * Jamais journalisées, jamais rendues sur une page publique.
 *
 * @param email nul pour un bénévole inscrit par téléphone (sans e-mail, il ne peut pas se connecter)
 * @param signalled nouveau bénévole à signaler aux coordinateurs (§2) : profil rempli depuis moins de
 *     {@link VolunteerService#NEW_FOR}, pas encore vu par un coordinateur
 */
public record VolunteerContact(UUID id, String lastName, String firstName, String pseudo, String phone, String email,
        Instant createdAt, boolean signalled) {
}
