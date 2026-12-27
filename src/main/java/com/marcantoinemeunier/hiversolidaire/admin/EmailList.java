package com.marcantoinemeunier.hiversolidaire.admin;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Adresses de bénévoles à coller dans un e-mail, une fois chacune, par ordre alphabétique. Pour les coordinateurs
 * seulement.
 *
 * @param withoutEmail nombre de bénévoles sans adresse, que l'e-mail n'atteindra pas
 */
record EmailList(List<String> addresses, long withoutEmail) {

    /** @param emails une valeur par bénévole, {@code null} s'il n'a pas d'adresse */
    static EmailList of(Collection<String> emails) {
        return new EmailList(emails.stream().filter(Objects::nonNull).distinct().sorted().toList(),
                emails.stream().filter(Objects::isNull).count());
    }

    /** Séparées par un point-virgule. */
    public String joined() {
        return String.join("; ", addresses);
    }
}
