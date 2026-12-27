package com.marcantoinemeunier.hiversolidaire.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** Période des exports : prochaine semaine par défaut, 31 jours au plus, bornes comprises. */
class ExportPeriodTest {

    private static final LocalDate FIRST_EVENING = LocalDate.of(2027, 1, 4);
    private static final ExportPeriod NEXT_WEEK = week(LocalDate.of(2027, 1, 11));

    private static ExportPeriod week(LocalDate monday) {
        return new ExportPeriod(monday, monday.plusDays(6));
    }

    @Test
    void the_next_week_runs_from_the_following_monday_to_sunday() {
        // Du lundi 11 au dimanche 17 janvier : toujours la semaine du lundi 18.
        for (var day = LocalDate.of(2027, 1, 11); day.isBefore(LocalDate.of(2027, 1, 18)); day = day.plusDays(1)) {
            assertThat(ExportPeriod.nextWeek(day, FIRST_EVENING)).as(day.toString())
                    .isEqualTo(week(LocalDate.of(2027, 1, 18)));
        }
    }

    @Test
    void before_the_season_the_next_week_is_its_first_week() {
        assertThat(ExportPeriod.nextWeek(LocalDate.of(2026, 12, 14), FIRST_EVENING)).isEqualTo(week(FIRST_EVENING));
        assertThat(ExportPeriod.nextWeek(LocalDate.of(2027, 1, 3), FIRST_EVENING)).isEqualTo(week(FIRST_EVENING));
        // Saison qui commence un mercredi : sa première semaine part du lundi, même si l'on est déjà ce lundi.
        assertThat(ExportPeriod.nextWeek(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 6)))
                .isEqualTo(week(LocalDate.of(2027, 1, 4)));
    }

    @Test
    void from_the_first_evening_or_without_a_season_the_next_week_follows_today() {
        assertThat(ExportPeriod.nextWeek(FIRST_EVENING, FIRST_EVENING)).isEqualTo(NEXT_WEEK);
        assertThat(ExportPeriod.nextWeek(LocalDate.of(2027, 1, 6), null)).isEqualTo(NEXT_WEEK);
    }

    @Test
    void without_dates_the_period_is_the_next_week() {
        assertThat(ExportPeriod.orDefault(null, null, NEXT_WEEK)).isEqualTo(NEXT_WEEK);
    }

    @Test
    void a_single_missing_date_is_not_replaced_by_the_default() {
        assertThatThrownBy(() -> ExportPeriod.orDefault("2027-01-12", null, NEXT_WEEK))
                .isInstanceOf(ExportPeriod.InvalidPeriodException.class);
    }

    @Test
    void valid_dates_are_kept() {
        var period = ExportPeriod.parse("2027-01-12", "2027-01-12");

        assertThat(period.from()).isEqualTo(LocalDate.of(2027, 1, 12));
        assertThat(period.to()).isEqualTo(LocalDate.of(2027, 1, 12));
    }

    @Test
    void up_to_31_days_are_accepted() {
        var period = ExportPeriod.parse("2027-01-01", "2027-01-31");

        assertThat(period.to()).isEqualTo(LocalDate.of(2027, 1, 31));
    }

    @Test
    void more_than_31_days_are_refused() {
        assertThatThrownBy(() -> ExportPeriod.parse("2027-01-01", "2027-02-01"))
                .isInstanceOf(ExportPeriod.InvalidPeriodException.class)
                .extracting("messageKey").isEqualTo("admin.exports.error.tooLong");
    }

    @Test
    void an_end_before_the_start_is_refused() {
        assertThatThrownBy(() -> ExportPeriod.parse("2027-01-10", "2027-01-04"))
                .isInstanceOf(ExportPeriod.InvalidPeriodException.class)
                .extracting("messageKey").isEqualTo("admin.exports.error.order");
    }

    @Test
    void malformed_or_missing_dates_are_refused() {
        for (var pair : new String[][] {{"hier", "2027-01-04"}, {"2027-01-04", ""}, {"2027-02-30", "2027-03-01"},
                {null, "2027-01-04"}, {"2027-01-04", null}}) {
            assertThatThrownBy(() -> ExportPeriod.parse(pair[0], pair[1])).as(pair[0] + " " + pair[1])
                    .isInstanceOf(ExportPeriod.InvalidPeriodException.class)
                    .extracting("messageKey").isEqualTo("admin.exports.error.date");
        }
    }
}
