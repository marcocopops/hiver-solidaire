package com.marcantoinemeunier.hiversolidaire.planning;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Libellé d'une journée (cahier des charges, §5, ADR-0009) : « Lun. 4 janv. », ou « lun. 4 janv. » dans une phrase
 * (« Petit-déjeuner du mar. 5 janv. »). Le premier du mois s'écrit « 1er ».
 */
public final class DayLabelFormatter {

    private static final DateTimeFormatter DAY_OF_WEEK = DateTimeFormatter.ofPattern("EEE", Locale.FRENCH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM", Locale.FRENCH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H 'h' mm", Locale.FRENCH);

    private static final DateTimeFormatter WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.FRENCH);
    private static final DateTimeFormatter FULL_MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.FRENCH);
    private static final DateTimeFormatter PERIOD_BOUND = DateTimeFormatter.ofPattern("dd MMMM", Locale.FRENCH);

    private DayLabelFormatter() {
    }

    /** En tête de carte ou de ligne : « Lun. 4 janv. ». */
    public static String format(LocalDate day) {
        var inline = inline(day);
        return Character.toUpperCase(inline.charAt(0)) + inline.substring(1);
    }

    /** Dans une phrase : « lun. 4 janv. ». */
    public static String inline(LocalDate day) {
        var dayOfMonth = day.getDayOfMonth() == 1 ? "1er" : String.valueOf(day.getDayOfMonth());
        return DAY_OF_WEEK.format(day) + " " + dayOfMonth + " " + MONTH.format(day);
    }

    /** Colonne du calendrier des exports : « Lundi ». */
    public static String weekday(LocalDate day) {
        var name = WEEKDAY.format(day);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** Sous le jour de la semaine : « 4 janvier », « 1er février ». */
    public static String dayAndMonth(LocalDate day) {
        return (day.getDayOfMonth() == 1 ? "1er" : String.valueOf(day.getDayOfMonth())) + " " + FULL_MONTH.format(day);
    }

    /** Borne d'une période, sur deux chiffres : « 04 janvier ». */
    public static String periodBound(LocalDate day) {
        return PERIOD_BOUND.format(day);
    }

    /** Date limite de désinscription (R6), calculée, jamais une formule : « jeu. 7 janv. à 23 h 59 ». */
    public static String deadline(LocalDateTime deadline) {
        return inline(deadline.toLocalDate()) + " à " + TIME.format(deadline);
    }
}
