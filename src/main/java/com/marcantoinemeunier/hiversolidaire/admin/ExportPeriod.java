package com.marcantoinemeunier.hiversolidaire.admin;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

/**
 * Période des exports (tableau à l'écran, page imprimable, CSV), bornes comprises, selon le jour de l'activité.
 * Bornée à {@value #MAX_DAYS} jours : la page reste rapide et une saison s'exporte en quelques fois.
 */
record ExportPeriod(LocalDate from, LocalDate to) {

    /** Durée maximale d'une période, en jours. */
    static final int MAX_DAYS = 31;
    /** Une semaine, du lundi au dimanche. */
    static final int WEEK_DAYS = 7;

    /**
     * Prochaine semaine, du lundi au dimanche : celle qui suit la semaine en cours (un lundi, la semaine d'après) ou,
     * tant que la saison n'a pas commencé, celle de sa première soirée.
     *
     * @param firstEvening première soirée de la saison courante, {@code null} sans saison
     */
    static ExportPeriod nextWeek(LocalDate today, LocalDate firstEvening) {
        var monday = firstEvening != null && today.isBefore(firstEvening)
                ? firstEvening.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                : today.with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        return new ExportPeriod(monday, monday.plusDays(WEEK_DAYS - 1));
    }

    /** Période saisie ; {@code nextWeek} si aucune date n'est donnée (première ouverture de la page). */
    static ExportPeriod orDefault(String from, String to, ExportPeriod nextWeek) {
        return from == null && to == null ? nextWeek : parse(from, to);
    }

    /**
     * Période saisie, les deux dates exigées.
     *
     * @throws InvalidPeriodException date absente ou mal formée, fin avant le début, plus de {@value #MAX_DAYS} jours
     */
    static ExportPeriod parse(String from, String to) {
        var start = date(from);
        var end = date(to);
        if (end.isBefore(start)) {
            throw new InvalidPeriodException("admin.exports.error.order");
        }
        if (ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
            throw new InvalidPeriodException("admin.exports.error.tooLong");
        }
        return new ExportPeriod(start, end);
    }

    private static LocalDate date(String value) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new InvalidPeriodException("admin.exports.error.date");
        }
    }

    /** Période refusée : clé du message à afficher, jamais la valeur reçue. */
    static final class InvalidPeriodException extends RuntimeException {

        private final String messageKey;

        InvalidPeriodException(String messageKey) {
            super(messageKey, null, false, false);
            this.messageKey = messageKey;
        }

        String messageKey() {
            return messageKey;
        }
    }
}
