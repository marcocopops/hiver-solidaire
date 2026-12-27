package com.marcantoinemeunier.hiversolidaire.admin;

import com.marcantoinemeunier.hiversolidaire.benevole.VolunteerContact;
import com.marcantoinemeunier.hiversolidaire.planning.CoordinatorPlanning;
import com.marcantoinemeunier.hiversolidaire.planning.DayLabelFormatter;
import com.marcantoinemeunier.hiversolidaire.planning.domain.Day;
import com.marcantoinemeunier.hiversolidaire.planning.domain.Post;
import com.marcantoinemeunier.hiversolidaire.planning.persistence.RegistrationContact;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Planning d'une période avec les coordonnées des inscrits, prêt à afficher sur la page des exports et sur la page
 * imprimable : par journée (liste) et par activité et journée (calendrier). Pour les coordinateurs seulement.
 *
 * @param days journées de la période que couvre la saison
 * @param calendars mêmes journées, un calendrier par tranche
 */
record PlanningSheet(List<DaySheet> days, List<Calendar> calendars) {

    private static final Pattern FRENCH_E164 = Pattern.compile("\\+33([1-9])(\\d{2})(\\d{2})(\\d{2})(\\d{2})");

    /** Un bénévole ; {@code email} vaut {@code null} s'il est inscrit par téléphone. */
    record Person(UUID id, String name, String pseudo, String phone, String email) {

        static Person of(RegistrationContact contact) {
            return new Person(contact.volunteerId(), contact.firstName() + " " + contact.lastName(), contact.pseudo(),
                    displayPhone(contact.phone()), contact.email());
        }

        static Person of(VolunteerContact contact) {
            return new Person(contact.id(), contact.firstName() + " " + contact.lastName(), contact.pseudo(),
                    displayPhone(contact.phone()), contact.email());
        }

        /** Ce que montre le champ de recherche à côté du nom, et où il cherche aussi (back-office.js). */
        public String details() {
            return Stream.of(pseudo, phone, email).filter(value -> value != null && !value.isEmpty())
                    .collect(Collectors.joining(" · "));
        }

        /** Avant l'arobase : le calendrier autorise un retour à la ligne à cet endroit. */
        public String emailLocalPart() {
            return email.substring(0, at());
        }

        /** L'arobase et le domaine. */
        public String emailDomain() {
            return email.substring(at());
        }

        private int at() {
            return Math.max(email.lastIndexOf('@'), 0);
        }
    }

    record PostSheet(Post post, List<Person> people, int missing) {
    }

    record DaySheet(String weekday, String date, List<PostSheet> posts) {

        private PostSheet of(Post post) {
            return posts.stream().filter(sheet -> sheet.post() == post).findFirst().orElse(null);
        }
    }

    /** Une activité : une case par journée, {@code null} si l'activité n'existe pas ce jour-là (premier matin). */
    record Row(Post post, List<PostSheet> cells) {
    }

    record Calendar(List<DaySheet> days, List<Row> rows) {
    }

    /** @param daysPerCalendar nombre de journées au plus dans un calendrier */
    static PlanningSheet of(Optional<CoordinatorPlanning.Window> window, int daysPerCalendar) {
        var days = window.map(w -> w.days().stream().map(day -> day(w, day)).toList()).orElse(List.of());
        var calendars = new ArrayList<Calendar>();
        for (int start = 0; start < days.size(); start += daysPerCalendar) {
            calendars.add(calendar(days.subList(start, Math.min(start + daysPerCalendar, days.size()))));
        }
        return new PlanningSheet(days, calendars);
    }

    private static DaySheet day(CoordinatorPlanning.Window window, Day day) {
        return new DaySheet(DayLabelFormatter.weekday(day.date()), DayLabelFormatter.dayAndMonth(day.date()),
                day.posts().stream().map(post -> new PostSheet(post,
                        window.contactsOn(day.eveningOf(post).orElseThrow().date(), post).stream()
                                .map(Person::of).toList(),
                        day.missing(post))).toList());
    }

    private static Calendar calendar(List<DaySheet> days) {
        return new Calendar(days, Day.POSTS.stream()
                .map(post -> new Row(post, days.stream().map(day -> day.of(post)).toList())).toList());
    }

    /** Bénévoles inscrits sur la période, une fois chacun. */
    private List<Person> people() {
        var byId = new LinkedHashMap<UUID, Person>();
        days.forEach(day -> day.posts().forEach(post -> post.people()
                .forEach(person -> byId.putIfAbsent(person.id(), person))));
        return List.copyOf(byId.values());
    }

    /** Adresses des bénévoles de la période. */
    public EmailList emails() {
        return EmailList.of(people().stream().map(Person::email).toList());
    }

    /** Numéro français enregistré en E.164 : « 06 39 98 00 01 » ; tout autre numéro tel quel. */
    static String displayPhone(String phone) {
        return phone == null ? "" : FRENCH_E164.matcher(phone).replaceFirst("0$1 $2 $3 $4 $5");
    }
}
