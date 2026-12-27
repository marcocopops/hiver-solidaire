package com.marcantoinemeunier.hiversolidaire.planning.season;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Texte libre des exports : retours à la ligne gardés, 500 caractères au plus. */
class ExportTextTest {

    @Test
    void line_breaks_are_kept_and_unified() {
        assertThat(ExportText.normalize("  un\r\ndeux\rtrois\n\nquatre \n")).isEqualTo("un\ndeux\ntrois\n\nquatre");
    }

    @Test
    void other_control_characters_become_spaces() {
        assertThat(ExportText.normalize("a\tb\u0000c")).isEqualTo("a b c");
    }

    @Test
    void a_blank_text_is_no_text() {
        assertThat(ExportText.normalize(null)).isNull();
        assertThat(ExportText.normalize(" \r\n ")).isNull();
    }

    @Test
    void up_to_500_characters_are_accepted_a_line_break_counting_for_one() {
        assertThat(ExportText.normalize("a".repeat(249) + "\r\n" + "b".repeat(250))).hasSize(500);
        assertThatThrownBy(() -> ExportText.normalize("a".repeat(501)))
                .isInstanceOf(ExportText.TooLongException.class).hasMessageNotContaining("aaa");
    }
}
