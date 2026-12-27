package com.marcantoinemeunier.hiversolidaire.planning;

import com.marcantoinemeunier.hiversolidaire.planning.domain.Post;

/** Clés de message d'un poste sur une carte de journée : planning public et page « Éditer le planning ». */
public final class PostLabel {

    private PostLabel() {
    }

    /** « Partager le dîner » pour les présences au dîner, le nom du poste sinon. */
    public static String titleKey(Post post) {
        return post == Post.DINNER_PRESENCE ? "planning.card.post.DINNER_PRESENCE" : "planning.post." + post.name();
    }

    /** Précision sous le nom (« jusqu'au matin » pour la nuit), ou {@code null}. */
    public static String hintKey(Post post) {
        return post == Post.NIGHT ? "planning.post.NIGHT.hint" : null;
    }
}
