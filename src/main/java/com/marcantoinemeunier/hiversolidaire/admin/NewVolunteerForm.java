package com.marcantoinemeunier.hiversolidaire.admin;

import com.marcantoinemeunier.hiversolidaire.benevole.ProfileForm;

/**
 * Nouveau bénévole créé par un coordinateur (cahier des charges §6 « Fiche soirée ») : le profil, plus une adresse
 * e-mail facultative, vérifiée par {@link com.marcantoinemeunier.hiversolidaire.benevole.EmailAddress} (ADR-0017).
 */
public class NewVolunteerForm extends ProfileForm {

    /** Vide : bénévole sans e-mail, inscrit par téléphone. */
    private String email;

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }
}
