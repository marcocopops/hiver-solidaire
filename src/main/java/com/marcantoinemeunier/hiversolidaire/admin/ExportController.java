package com.marcantoinemeunier.hiversolidaire.admin;

import com.marcantoinemeunier.hiversolidaire.benevole.VolunteerContact;
import com.marcantoinemeunier.hiversolidaire.benevole.VolunteerService;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationChoice;
import com.marcantoinemeunier.hiversolidaire.planning.CoordinatorPlanning;
import com.marcantoinemeunier.hiversolidaire.planning.DayLabelFormatter;
import com.marcantoinemeunier.hiversolidaire.planning.domain.Post;
import com.marcantoinemeunier.hiversolidaire.planning.persistence.RegistrationContact;
import com.marcantoinemeunier.hiversolidaire.planning.season.ExportText;
import com.marcantoinemeunier.hiversolidaire.planning.season.SeasonSettings;
import com.marcantoinemeunier.hiversolidaire.planning.season.SeasonSettingsService;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.Comparator;
import java.util.List;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Exports (cahier des charges §6, §8 « Plan B ») sur une période choisie (prochaine semaine par défaut, 31 jours au
 * plus) : planning avec les coordonnées, en calendrier ou en liste, mis à jour par htmx dès qu'un réglage change, page
 * imprimable que le navigateur enregistre en PDF (aucune bibliothèque PDF), et CSV des inscriptions. Le planning à
 * l'écran est une consultation, comme la fiche d'un bénévole : il n'est pas audité. La page imprimable et le CSV
 * extraient des coordonnées : ce sont des POST protégés par CSRF et inscrits au journal d'audit, dont les réponses ne
 * sont pas mises en cache ({@code no-store}). L'écran et la page imprimable viennent du même fragment
 * ({@code admin/fragments :: sheet}). Le référent de la période n'est pas enregistré : il voyage dans les paramètres,
 * par son identifiant technique seulement. Le texte libre imprimé au-dessus de lui est enregistré sur la saison.
 */
@Controller
class ExportController {

    private final CoordinatorPlanning planning;
    private final CoordinatorActions actions;
    private final VolunteerService volunteers;
    private final SeasonSettingsService seasons;
    private final MessageSource messages;

    ExportController(CoordinatorPlanning planning, CoordinatorActions actions, VolunteerService volunteers,
            SeasonSettingsService seasons, MessageSource messages) {
        this.planning = planning;
        this.actions = actions;
        this.volunteers = volunteers;
        this.seasons = seasons;
        this.messages = messages;
    }

    /** Présentation du planning, à l'écran et sur la page imprimable ; toute autre valeur donne le calendrier. */
    enum Display {
        CALENDAR("calendrier"),
        LIST("liste");

        private final String param;

        Display(String param) {
            this.param = param;
        }

        public String param() {
            return param;
        }

        static Display of(String param) {
            return LIST.param.equals(param) ? LIST : CALENDAR;
        }
    }

    /** Paramètres communs aux routes de la page, tels que reçus. */
    record Settings(String du, String au, String referent, String affichage) {
    }

    /** Page des exports ; sans JavaScript, le bouton « Afficher » y renvoie les réglages en GET. */
    @GetMapping("/admin/exports")
    String exports(Settings settings, Model model) {
        show(settings, model);
        return "admin/exports";
    }

    /**
     * Fragment htmx : le planning de la période et, hors de leur place ({@code hx-swap-oob}), ce qui en dépend en haut
     * de la page (retour à la prochaine semaine, adresses e-mail, boutons d'export).
     */
    @GetMapping("/admin/exports/tableau")
    String table(Settings settings, Model model) {
        show(settings, model);
        return "admin/fragments :: exportPartial";
    }

    /**
     * CSV des inscriptions actives dont le jour d'activité tombe dans la période (bornes comprises), ou, si la période
     * est refusée, la page des exports avec le message (400, sans audit) : d'où le type de retour {@code Object}, que
     * Spring MVC traite selon la valeur rendue ({@link ResponseEntity} ou {@link ModelAndView}).
     */
    @PostMapping("/admin/exports/inscriptions.csv")
    Object csv(Settings settings, Principal principal, Model model) {
        ExportPeriod period;
        try {
            period = ExportPeriod.parse(settings.du(), settings.au());
        } catch (ExportPeriod.InvalidPeriodException e) {
            return refused(settings, e, model);
        }
        var from = period.from();
        var to = period.to();
        var contacts = actions.exportRegistrations(AdminSupport.coordinatorId(principal), from, to);
        var body = new StringBuilder(Csv.BOM);
        body.append(Csv.row(List.of(message("admin.csv.day"), message("admin.csv.activity"),
                message("admin.csv.registration"), message("profile.lastName"), message("profile.firstName"),
                message("profile.pseudo"), message("profile.phone"), message("account.email"))));
        contacts.stream()
                .filter(contact -> !contact.activityDate().isBefore(from) && !contact.activityDate().isAfter(to))
                .sorted(Comparator.comparing(RegistrationContact::activityDate)
                        .thenComparing(contact -> order(contact)))
                .forEach(contact -> body.append(Csv.row(List.of(contact.activityDate().toString(),
                        message(activityKey(contact)),
                        message("registration.option." + RegistrationChoice.choiceParam(contact.type(),
                                contact.dishChoice())),
                        nullToEmpty(contact.lastName()), nullToEmpty(contact.firstName()),
                        nullToEmpty(contact.pseudo()), nullToEmpty(contact.phone()), nullToEmpty(contact.email())))));
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("inscriptions-" + from + "-" + to + ".csv").build().toString())
                .body(body.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Texte libre des exports, enregistré quand on quitte le champ (htmx : fragment « Enregistré ») ou par le bouton
     * « Enregistrer » sans JavaScript (retour à la page, avec ses réglages).
     */
    @PostMapping("/admin/exports/texte")
    String saveText(@RequestParam("texte") String text, Settings settings,
            @RequestHeader(name = "HX-Request", required = false) String htmx, Principal principal,
            RedirectAttributes redirect) {
        save(text, principal);
        if (htmx != null) {
            return "admin/fragments :: textSaved";
        }
        redirect.addAttribute("du", settings.du());
        redirect.addAttribute("au", settings.au());
        redirect.addAttribute("referent", settings.referent());
        redirect.addAttribute("affichage", settings.affichage());
        return "redirect:/admin/exports";
    }

    private void save(String text, Principal principal) {
        var season = seasons.current().map(SeasonSettings::id).orElseThrow(AdminSupport.NotFoundException::new);
        try {
            actions.updateExportText(AdminSupport.coordinatorId(principal), season, ExportText.normalize(text));
        } catch (ExportText.TooLongException e) {
            throw new RefusedTextException();
        }
    }

    /** Texte trop long : le champ le limite déjà, seule une requête forgée arrive ici. */
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    static class RefusedTextException extends RuntimeException {
    }

    /**
     * Page imprimable, dans la présentation choisie sur la page des exports ; l'image PNG est dessinée par exports.js à
     * partir de cette même réponse, donc auditée de la même façon.
     *
     * @param text texte libre modifié mais pas encore enregistré au moment du clic, absent sinon
     */
    @PostMapping("/admin/exports/impression")
    ModelAndView printable(Settings settings, @RequestParam(name = "texte", required = false) String text,
            Principal principal, Model model) {
        ExportPeriod period;
        try {
            period = ExportPeriod.parse(settings.du(), settings.au());
        } catch (ExportPeriod.InvalidPeriodException e) {
            return refused(settings, e, model);
        }
        if (text != null) {
            save(text, principal);
        }
        var window = actions.printablePlanning(AdminSupport.coordinatorId(principal), period.from(), period.to());
        // Une page par semaine : le calendrier imprimé ne défile pas.
        describe(period, PlanningSheet.of(window, ExportPeriod.WEEK_DAYS), model);
        model.addAttribute("display", Display.of(settings.affichage()));
        model.addAttribute("referent", referent(settings, volunteers.activeWithProfile()));
        model.addAttribute("exportText", exportText());
        return new ModelAndView("admin/impression");
    }

    /** Planning de la période saisie, ou message d'erreur et boutons d'export désactivés. */
    private void show(Settings settings, Model model) {
        var nextWeek = nextWeek();
        try {
            var period = ExportPeriod.orDefault(settings.du(), settings.au(), nextWeek);
            // À l'écran, un seul calendrier, qui défile à droite au-delà d'une semaine.
            var sheet = PlanningSheet.of(planning.load(period.from(), period.to()), ExportPeriod.MAX_DAYS);
            model.addAttribute("from", period.from().toString());
            model.addAttribute("to", period.to().toString());
            model.addAttribute("period", period);
            model.addAttribute("isNextWeek", period.equals(nextWeek));
            describe(period, sheet, model);
            common(settings, nextWeek, model);
        } catch (ExportPeriod.InvalidPeriodException e) {
            show(settings, e, nextWeek, model);
        }
    }

    private void show(Settings settings, ExportPeriod.InvalidPeriodException e, ExportPeriod nextWeek, Model model) {
        // Les champs gardent la saisie : th:value l'échappe, et un champ date ignore une valeur mal formée.
        model.addAttribute("from", settings.du());
        model.addAttribute("to", settings.au());
        model.addAttribute("isNextWeek", false);
        model.addAttribute("error", e.messageKey());
        model.addAttribute("maxDays", ExportPeriod.MAX_DAYS);
        common(settings, nextWeek, model);
    }

    private static void describe(ExportPeriod period, PlanningSheet sheet, Model model) {
        model.addAttribute("sheet", sheet);
        model.addAttribute("fromLabel", DayLabelFormatter.periodBound(period.from()));
        model.addAttribute("toLabel", DayLabelFormatter.periodBound(period.to()));
    }

    private void common(Settings settings, ExportPeriod nextWeek, Model model) {
        var active = volunteers.activeWithProfile();
        var referent = referent(settings, active);
        model.addAttribute("candidates", active.stream().map(PlanningSheet.Person::of).toList());
        model.addAttribute("referent", referent);
        model.addAttribute("referentId", referent == null ? "" : referent.id().toString());
        model.addAttribute("display", Display.of(settings.affichage()));
        model.addAttribute("exportText", exportText());
        model.addAttribute("exportTextMax", ExportText.MAX_LENGTH);
        model.addAttribute("displays", Display.values());
        model.addAttribute("nextWeekFrom", nextWeek.from().toString());
        model.addAttribute("nextWeekTo", nextWeek.to().toString());
    }

    /** Texte libre de la saison courante, ou {@code null}. */
    private String exportText() {
        return seasons.current().flatMap(season -> seasons.exportText(season.id())).orElse(null);
    }

    private ExportPeriod nextWeek() {
        return ExportPeriod.nextWeek(planning.today(),
                planning.currentSeason().map(season -> season.toDomain().firstEvening()).orElse(null));
    }

    /** Référent choisi, ou {@code null} : identifiant absent, mal formé, ou bénévole supprimé depuis. */
    private static PlanningSheet.Person referent(Settings settings, List<VolunteerContact> active) {
        return active.stream().filter(volunteer -> volunteer.id().toString().equals(settings.referent())).findFirst()
                .map(PlanningSheet.Person::of).orElse(null);
    }

    /** Impression ou CSV demandés pour une période refusée : la page des exports avec le message, sans audit. */
    private ModelAndView refused(Settings settings, ExportPeriod.InvalidPeriodException e, Model model) {
        show(settings, e, nextWeek(), model);
        return new ModelAndView("admin/exports", HttpStatus.BAD_REQUEST);
    }

    private static int order(RegistrationContact contact) {
        return switch (contact.type()) {
            case BREAKFAST -> 0;
            case PREPARE_AND_SHARE, PREPARE_AT_HOME -> 1;
            case PICK_UP_AND_SHARE -> 2;
            case NIGHT_AND_DINNER -> 3;
        };
    }

    private static String activityKey(RegistrationContact contact) {
        return switch (contact.type()) {
            case BREAKFAST -> "admin.csv.activity.BREAKFAST";
            case NIGHT_AND_DINNER -> "admin.csv.activity.NIGHT";
            default -> contact.type().coveredPosts(contact.dishChoice()).contains(Post.DINNER_PRESENCE)
                    ? "admin.csv.activity.DINNER" : "admin.csv.activity.DINNER_AT_HOME";
        };
    }

    private String message(String key) {
        return messages.getMessage(key, null, LocaleContextHolder.getLocale());
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
