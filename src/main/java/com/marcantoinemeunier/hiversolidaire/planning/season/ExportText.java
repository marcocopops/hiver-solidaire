package com.marcantoinemeunier.hiversolidaire.planning.season;

/** Texte libre imprimé en tête du planning exporté : mise en forme et limite, avant l'enregistrement. */
public final class ExportText {

    /** Longueur maximale, retours à la ligne compris (colonne {@code export_text}, attribut {@code maxlength}). */
    public static final int MAX_LENGTH = 500;

    private ExportText() {
    }

    /** Texte refusé ; le message ne contient jamais la valeur reçue. */
    public static final class TooLongException extends RuntimeException {

        TooLongException() {
            super("Export text is too long");
        }
    }

    /**
     * Retours à la ligne ramenés à {@code \n} (un formulaire envoie {@code \r\n}), autres caractères de contrôle
     * remplacés par une espace, blancs retirés au début et à la fin.
     *
     * @return {@code null} si le texte est vide
     * @throws TooLongException au-delà de {@value #MAX_LENGTH} caractères
     */
    public static String normalize(String value) {
        if (value == null) {
            return null;
        }
        var text = value.replaceAll("\\r\\n?", "\n").replaceAll("[\\p{Cntrl}&&[^\n]]", " ").strip();
        if (text.length() > MAX_LENGTH) {
            throw new TooLongException();
        }
        return text.isEmpty() ? null : text;
    }
}
