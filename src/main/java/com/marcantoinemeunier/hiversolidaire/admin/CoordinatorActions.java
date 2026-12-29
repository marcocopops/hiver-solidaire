package com.marcantoinemeunier.hiversolidaire.admin;

import com.marcantoinemeunier.hiversolidaire.admin.AuditLog.Action;
import com.marcantoinemeunier.hiversolidaire.admin.AuditLog.Target;
import com.marcantoinemeunier.hiversolidaire.benevole.AccountDeletionService;
import com.marcantoinemeunier.hiversolidaire.benevole.IdentityForm;
import com.marcantoinemeunier.hiversolidaire.benevole.ProfileForm;
import com.marcantoinemeunier.hiversolidaire.benevole.VolunteerService;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationChoice;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationService;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationService.CoordinatorChange;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationService.CoordinatorOutcome;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationService.Registered;
import com.marcantoinemeunier.hiversolidaire.notification.CoordinatorAlerts;
import com.marcantoinemeunier.hiversolidaire.planning.CoordinatorPlanning;
import com.marcantoinemeunier.hiversolidaire.planning.season.SeasonForm;
import com.marcantoinemeunier.hiversolidaire.planning.season.SeasonSettingsService;
import com.marcantoinemeunier.hiversolidaire.planning.persistence.RegistrationContact;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Actions des coordinateurs : chacune dans une transaction qui écrit aussi sa ligne du journal d'audit
 * ({@link AuditLog}). Une action refusée ou sans effet n'écrit rien.
 */
@Service
class CoordinatorActions {

    private final AuditLog audit;
    private final CoordinatorAlerts alerts;
    private final VolunteerService volunteers;
    private final RegistrationService registrations;
    private final AccountDeletionService deletion;
    private final SeasonSettingsService seasons;
    private final CoordinatorPlanning planning;

    CoordinatorActions(AuditLog audit, CoordinatorAlerts alerts, VolunteerService volunteers,
            RegistrationService registrations, AccountDeletionService deletion, SeasonSettingsService seasons,
            CoordinatorPlanning planning) {
        this.planning = planning;
        this.audit = audit;
        this.alerts = alerts;
        this.volunteers = volunteers;
        this.registrations = registrations;
        this.deletion = deletion;
        this.seasons = seasons;
    }

    /** Export CSV : la période extraite est inscrite au journal, avant la lecture. */
    @Transactional
    List<RegistrationContact> exportRegistrations(UUID coordinatorId, LocalDate from, LocalDate to) {
        audit.record(coordinatorId, Action.REGISTRATIONS_EXPORTED, Target.period(from, to));
        return planning.load(from, to).map(window -> window.contacts().values().stream()
                .flatMap(List::stream).toList()).orElse(List.of());
    }

    /** Page imprimable : la consultation est inscrite au journal (elle contient des coordonnées). */
    @Transactional
    Optional<CoordinatorPlanning.Window> printablePlanning(UUID coordinatorId, LocalDate from, LocalDate to) {
        audit.record(coordinatorId, Action.PRINTABLE_PLANNING_VIEWED, Target.period(from, to));
        return planning.load(from, to);
    }

    /** Texte libre des exports ; réenregistrer le même texte n'écrit rien. */
    @Transactional
    void updateExportText(UUID coordinatorId, UUID seasonId, String text) {
        if (seasons.updateExportText(seasonId, text)) {
            audit.record(coordinatorId, Action.EXPORT_TEXT_UPDATED, Target.season(seasonId));
        }
    }

    /** Rappels de la veille aux bénévoles, activés ou coupés ; redemander le même état n'écrit rien. */
    @Transactional
    void updateReminders(UUID coordinatorId, UUID seasonId, boolean enabled) {
        if (seasons.updateReminders(seasonId, enabled)) {
            audit.record(coordinatorId, enabled ? Action.REMINDERS_ENABLED : Action.REMINDERS_DISABLED,
                    Target.season(seasonId));
        }
    }

    /** Réglages de la saison et régénération de ses soirées (refus si une soirée supprimée a des inscriptions). */
    @Transactional
    void updateSeason(UUID coordinatorId, UUID seasonId, SeasonForm form, String contact) {
        seasons.update(seasonId, form, contact);
        audit.record(coordinatorId, Action.SEASON_UPDATED, Target.season(seasonId));
    }

    /** Nouvelle saison ; la saison d'exemple est supprimée dans la même transaction si elle était la saison courante. */
    @Transactional
    void createSeason(UUID coordinatorId, SeasonForm form, String contact) {
        var created = seasons.create(form, contact);
        if (created.replacedSampleId() != null) {
            audit.record(coordinatorId, Action.SAMPLE_SEASON_DELETED, Target.season(created.replacedSampleId()));
        }
        audit.record(coordinatorId, Action.SEASON_CREATED, Target.season(created.seasonId()));
    }

    /**
     * Correction du nom, du prénom et du pseudo (pseudo usurpé, §11 question 8).
     *
     * @throws VolunteerService.PseudoTakenException si un autre bénévole a déjà ce pseudo
     */
    @Transactional
    void correctIdentity(UUID coordinatorId, UUID volunteerId, IdentityForm form, String pseudo) {
        if (volunteers.contact(volunteerId).isEmpty()) {
            throw new AdminSupport.NotFoundException();
        }
        volunteers.correctIdentity(volunteerId, form, pseudo);
        audit.record(coordinatorId, Action.VOLUNTEER_IDENTITY_CORRECTED, Target.volunteer(volunteerId));
    }

    /**
     * Suppression sur demande du bénévole (§6), par l'anonymisation d'ADR-0008 : ses inscriptions à venir sont
     * annulées (y compris après R6), ses sessions et ses liens supprimés. Un coordinateur ne supprime pas son propre
     * compte ici : il passe par « Mon compte ».
     */
    @Transactional
    void deleteVolunteer(UUID coordinatorId, UUID volunteerId) {
        if (coordinatorId.equals(volunteerId) || volunteers.contact(volunteerId).isEmpty()) {
            throw new AdminSupport.NotFoundException();
        }
        deletion.delete(volunteerId);
        audit.record(coordinatorId, Action.VOLUNTEER_DELETED, Target.volunteer(volunteerId));
    }

    /** Annulation d'une inscription, même après la limite de R6. */
    @Transactional
    CoordinatorChange cancel(UUID coordinatorId, UUID registrationId) {
        var change = registrations.cancelByCoordinator(registrationId);
        if (change.outcome() == CoordinatorOutcome.DONE) {
            audit.record(coordinatorId, Action.REGISTRATION_CANCELLED,
                    Target.registration(registrationId, change.volunteerId(), change.eveningId()));
        }
        return change;
    }

    /** Déplacement vers une autre soirée (R1 à R4 et R7 sur la soirée cible). */
    @Transactional
    CoordinatorChange move(UUID coordinatorId, UUID registrationId, LocalDate targetEveningDate) {
        var change = registrations.moveByCoordinator(registrationId, targetEveningDate);
        if (change.outcome() == CoordinatorOutcome.DONE) {
            audit.record(coordinatorId, Action.REGISTRATION_MOVED, Target.move(registrationId, change.volunteerId(),
                    change.eveningId(), change.targetEveningId()));
        }
        return change;
    }

    /** Inscription d'un bénévole existant par un coordinateur (par téléphone), mêmes règles qu'en ligne. */
    @Transactional
    Registered register(UUID coordinatorId, UUID volunteerId, RegistrationChoice choice) {
        if (volunteers.contact(volunteerId).isEmpty() || !volunteers.profileCompleted(volunteerId)) {
            throw new AdminSupport.NotFoundException();
        }
        var registered = registrations.registerByCoordinator(volunteerId, choice);
        if (registered.decision().accepted()) {
            audit.record(coordinatorId, Action.REGISTRATION_CREATED,
                    Target.registration(registered.registrationId(), volunteerId, registered.eveningId()));
        }
        return registered;
    }

    /**
     * Nouveau bénévole, avec ou sans e-mail (ADR-0017).
     *
     * @param email adresse normalisée, ou vide pour un bénévole inscrit par téléphone
     * @throws VolunteerService.PseudoTakenException si le pseudo est déjà pris
     * @throws VolunteerService.EmailTakenException si un bénévole a déjà cette adresse
     */
    @Transactional
    UUID createVolunteer(UUID coordinatorId, ProfileForm form, String pseudo, Optional<String> email) {
        var id = volunteers.createByCoordinator(form, pseudo, email);
        audit.record(coordinatorId, Action.VOLUNTEER_CREATED, Target.volunteer(id));
        return id;
    }

    @Transactional
    void handleAlert(UUID coordinatorId, UUID alertId) {
        if (alerts.markHandled(alertId, coordinatorId)) {
            audit.record(coordinatorId, Action.ALERT_HANDLED, Target.alert(alertId));
        }
    }

    @Transactional
    void markReviewed(UUID coordinatorId, UUID volunteerId) {
        if (!volunteers.markReviewed(volunteerId)) {
            throw new AdminSupport.NotFoundException();
        }
        audit.record(coordinatorId, Action.VOLUNTEER_REVIEWED, Target.volunteer(volunteerId));
    }
}
