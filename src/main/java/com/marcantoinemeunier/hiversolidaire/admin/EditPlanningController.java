package com.marcantoinemeunier.hiversolidaire.admin;

import com.marcantoinemeunier.hiversolidaire.benevole.VolunteerService;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationChoice;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationService;
import com.marcantoinemeunier.hiversolidaire.inscription.RegistrationService.CoordinatorOutcome;
import com.marcantoinemeunier.hiversolidaire.planning.CoordinatorPlanning;
import com.marcantoinemeunier.hiversolidaire.planning.CoordinatorPlanning.Window;
import com.marcantoinemeunier.hiversolidaire.planning.DayLabelFormatter;
import com.marcantoinemeunier.hiversolidaire.planning.PostLabel;
import com.marcantoinemeunier.hiversolidaire.planning.domain.Day;
import com.marcantoinemeunier.hiversolidaire.planning.domain.DayOffer;
import com.marcantoinemeunier.hiversolidaire.planning.domain.DayStatus;
import com.marcantoinemeunier.hiversolidaire.planning.domain.Post;
import com.marcantoinemeunier.hiversolidaire.planning.domain.Registration;
import com.marcantoinemeunier.hiversolidaire.planning.persistence.RegistrationContact;
import jakarta.servlet.http.HttpServletResponse;
import java.security.Principal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Page « Éditer le planning » (cahier des charges §6) : les cartes du planning public, où chaque participation et chaque
 * place à pourvoir ouvre une fenêtre. La fenêtre est un fragment lu en GET, sans effet ; l'action est un POST protégé par
 * CSRF, avec les mêmes règles et le même journal d'audit que la fiche journée ({@link CoordinatorActions}). La réponse
 * est la carte à jour (htmx). Sans JavaScript, les liens mènent aux pages de confirmation de {@link DayController}.
 */
@Controller
class EditPlanningController {

    private static final String TO_COMPLETE = "a-completer";
    private static final String POST_PARAM = "poste";

    private final CoordinatorPlanning planning;
    private final CoordinatorActions actions;
    private final RegistrationService registrations;
    private final VolunteerService volunteers;

    EditPlanningController(CoordinatorPlanning planning, CoordinatorActions actions, RegistrationService registrations,
            VolunteerService volunteers) {
        this.planning = planning;
        this.actions = actions;
        this.registrations = registrations;
        this.volunteers = volunteers;
    }

    /**
     * Une participation sur un poste. Une même participation peut tenir deux postes (« préparer et partager ») : elle
     * paraît alors deux fois, avec le même identifiant.
     *
     * @param name prénom et nom : la page est réservée aux coordinateurs, le planning public ne montre que les pseudos
     * @param changeable faux si sa soirée est passée : l'historique ne se modifie pas
     * @param changed vient d'être inscrite : mise en évidence
     */
    record Participation(String registrationId, String name, boolean changeable, boolean changed) {
    }

    /**
     * Un poste de la journée.
     *
     * @param missing places à pourvoir jusqu'au minimum (R5)
     * @param fillable une inscription est encore possible sur ce poste : la place ouvre une fenêtre
     * @param extra rang de la personne qu'on peut encore ajouter au-delà du minimum (2 pour la nuit), ou {@code null}
     * @param freed vient d'être libéré : mis en évidence
     */
    record PostRow(String post, String titleKey, String hintKey, List<Participation> people, int missing,
            boolean fillable, Integer extra, boolean freed) {
    }

    record DayCard(String date, String label, String statusKey, boolean open, List<PostRow> posts) {
    }

    /** Ce qui vient de changer sur une carte : participation ajoutée, ou postes libérés. */
    private record Change(UUID added, Set<Post> freed) {

        static final Change NONE = new Change(null, Set.of());
    }

    @GetMapping("/admin/planning")
    String page(@RequestParam(name = "filtre", required = false) String filter, Model model) {
        var toComplete = TO_COMPLETE.equals(filter);
        var days = planning.loadUpcoming().map(window -> window.days().stream()
                .filter(day -> !toComplete || day.status() == DayStatus.INCOMPLETE)
                .map(day -> card(window, day, day.status() == DayStatus.INCOMPLETE, Change.NONE))
                .toList()).orElse(List.of());
        model.addAttribute("days", days);
        model.addAttribute("toComplete", toComplete);
        return "admin/planning";
    }

    // --- Supprimer une participation ---

    @GetMapping("/admin/planning/supprimer")
    String removalWindow(@RequestParam(name = DayController.REGISTRATION_PARAM) String registrationParam, Model model) {
        var contact = planning.registration(AdminSupport.id(registrationParam))
                .orElseThrow(AdminSupport.NotFoundException::new);
        describeRemoval(contact, model);
        return "admin/fragments :: removalWindow";
    }

    /** Une participation déjà supprimée (autre coordinateur, double clic) n'est pas une erreur : la carte est à jour. */
    @PostMapping("/admin/planning/supprimer")
    String remove(@RequestParam(name = DayController.REGISTRATION_PARAM) String registrationParam,
            @RequestParam(name = DayController.DAY_PARAM) String dayParam, Principal principal, Model model,
            HttpServletResponse response) {
        var date = AdminSupport.date(dayParam);
        var id = AdminSupport.id(registrationParam);
        var contact = planning.registration(id);
        var change = actions.cancel(AdminSupport.coordinatorId(principal), id);
        if (change.outcome() == CoordinatorOutcome.PAST && contact.isPresent()) {
            describeRemoval(contact.get(), model);
            model.addAttribute("refusal", "admin.refused.past");
            addCard(date, Change.NONE, model);
            return refused(response, "admin/fragments :: removalRefused");
        }
        var freed = contact.map(c -> c.type().coveredPosts(c.dishChoice())).orElse(Set.of());
        addCard(date, new Change(null, freed), model);
        model.addAttribute("done", "admin.planning.removed");
        return "admin/fragments :: planningChanged";
    }

    private void describeRemoval(RegistrationContact contact, Model model) {
        var posts = Day.POSTS.stream().filter(contact.type().coveredPosts(contact.dishChoice())::contains)
                .map(PostLabel::titleKey).toList();
        model.addAttribute("registrationId", contact.registrationId().toString());
        model.addAttribute("date", contact.activityDate().toString());
        model.addAttribute("label", DayLabelFormatter.format(contact.activityDate()));
        model.addAttribute("person", PlanningSheet.Person.of(contact));
        model.addAttribute("optionKey", optionKey(RegistrationChoice.choiceParam(contact.type(), contact.dishChoice())));
        model.addAttribute("freedPosts", posts);
        model.addAttribute("pickupWarning", registrations.leavesPickupWithoutMeal(contact.volunteerId(),
                contact.eveningDate(), contact.type(), contact.dishChoice()));
    }

    // --- Inscrire un bénévole sur une place ---

    @GetMapping("/admin/planning/inscrire")
    String registrationWindow(@RequestParam(name = DayController.DAY_PARAM) String dayParam,
            @RequestParam(name = POST_PARAM) String postParam, Model model) {
        var date = AdminSupport.date(dayParam);
        describeRegistration(window(date), date, post(postParam), null, null, model);
        if (((List<?>) model.getAttribute("options")).isEmpty()) {
            // La place a été prise depuis l'affichage de la page.
            throw new AdminSupport.NotFoundException();
        }
        return "admin/fragments :: registrationWindow";
    }

    /** Inscrit le bénévole, ou garde la fenêtre ouverte avec le motif du refus et la carte à jour derrière elle. */
    @PostMapping("/admin/planning/inscrire")
    String register(@RequestParam(name = DayController.DAY_PARAM) String dayParam,
            @RequestParam(name = POST_PARAM) String postParam,
            @RequestParam(name = DayController.VOLUNTEER_PARAM) String volunteerParam,
            @RequestParam(name = RegistrationChoice.CHOICE_PARAM) String choiceParam, Principal principal, Model model,
            HttpServletResponse response) {
        var post = post(postParam);
        var volunteerId = AdminSupport.id(volunteerParam);
        var choice = RegistrationChoice.parse(dayParam, choiceParam).orElseThrow(AdminSupport.NotFoundException::new);
        var registered = actions.register(AdminSupport.coordinatorId(principal), volunteerId, choice);
        if (!registered.decision().accepted()) {
            describeRegistration(window(choice.day()), choice.day(), post, volunteerId, choice.choiceParam(), model);
            model.addAttribute("refusal", "admin.refusal." + registered.decision().name());
            addCard(choice.day(), Change.NONE, model);
            return refused(response, "admin/fragments :: registrationRefused");
        }
        addCard(choice.day(), new Change(registered.registrationId(), Set.of()), model);
        model.addAttribute("done", "admin.planning.registered");
        return "admin/fragments :: planningChanged";
    }

    /** @param selected participation cochée ; {@code null} ou plus proposée : la première */
    private void describeRegistration(Window window, LocalDate date, Post post, UUID volunteerId, String selected,
            Model model) {
        var options = options(planning.offers(window, day(window, date)), post);
        model.addAttribute("date", date.toString());
        model.addAttribute("label", DayLabelFormatter.inline(date));
        model.addAttribute("post", post.name());
        model.addAttribute("titleKey", PostLabel.titleKey(post));
        model.addAttribute("options", options);
        model.addAttribute("selectedOption", options.contains(selected) || options.isEmpty() ? selected
                : options.getFirst());
        model.addAttribute("candidates", volunteers.activeWithProfile().stream().map(PlanningSheet.Person::of).toList());
        model.addAttribute("volunteerId", volunteerId);
    }

    /**
     * Participations qui remplissent ce poste, d'abord celles dont c'est le poste propre : pour le dîner, récupérer un
     * repas qui attend passe avant préparer un plat et rester.
     */
    private static List<String> options(DayOffer offers, Post post) {
        return offers.available().stream()
                .filter(offer -> offer.type().coveredPosts(offer.dishChoice()).contains(post))
                .sorted(Comparator.comparing(offer ->
                        Registration.of(offer.type(), offer.dishChoice()).ownPost() != post))
                .map(offer -> RegistrationChoice.choiceParam(offer.type(), offer.dishChoice()))
                .toList();
    }

    static String optionKey(String choice) {
        return "admin.planning.option." + choice;
    }

    private static Post post(String param) {
        return Arrays.stream(Post.values()).filter(post -> post.name().equals(param)).findFirst()
                .orElseThrow(AdminSupport.NotFoundException::new);
    }

    /** Refus : la réponse va dans la fenêtre, au lieu de remplacer la carte. */
    private static String refused(HttpServletResponse response, String view) {
        response.setHeader("HX-Retarget", "#fenetre");
        response.setHeader("HX-Reswap", "innerHTML");
        return view;
    }

    // --- Cartes ---

    private Window window(LocalDate date) {
        return planning.load(date, date).orElseThrow(AdminSupport.NotFoundException::new);
    }

    private static Day day(Window window, LocalDate date) {
        return window.day(date).orElseThrow(AdminSupport.NotFoundException::new);
    }

    /** Carte relue après une action : toujours dépliée, même si la journée vient d'être complétée. */
    private void addCard(LocalDate date, Change change, Model model) {
        var window = window(date);
        model.addAttribute("card", card(window, day(window, date), true, change));
    }

    private DayCard card(Window window, Day day, boolean open, Change change) {
        var offers = planning.offers(window, day);
        return new DayCard(day.date().toString(), DayLabelFormatter.format(day.date()),
                day.status().name().toLowerCase(Locale.ROOT), open,
                day.posts().stream().map(post -> row(window, day, post, offers, change)).toList());
    }

    private PostRow row(Window window, Day day, Post post, DayOffer offers, Change change) {
        var evening = day.eveningOf(post).orElseThrow();
        var changeable = !evening.isPast(planning.today());
        // Sans nom : compte supprimé, compté mais pas nommé, comme sur le planning public.
        var people = window.contactsOn(evening.date(), post).stream()
                .filter(contact -> contact.lastName() != null)
                .map(contact -> new Participation(contact.registrationId().toString(),
                        PlanningSheet.Person.of(contact).name(), changeable,
                        contact.registrationId().equals(change.added())))
                .sorted(Comparator.comparing(Participation::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        var missing = day.missing(post);
        var fillable = !options(offers, post).isEmpty();
        return new PostRow(post.name(), PostLabel.titleKey(post), PostLabel.hintKey(post), people, missing, fillable,
                missing == 0 && fillable ? evening.occupied(post) + 1 : null, change.freed().contains(post));
    }
}
