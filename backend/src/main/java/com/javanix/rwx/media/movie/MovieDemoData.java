package com.javanix.rwx.media.movie;

import com.javanix.rwx.api.model.MovieSourceId;
import com.javanix.rwx.datasource.MovieItem;
import com.javanix.rwx.datasource.MovieRef;
import com.javanix.rwx.datasource.MovieType;
import com.javanix.rwx.datasource.TvStatus;
import com.javanix.rwx.identity.UserCreatedEvent;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The demo movies and series every new account starts with (real TMDb items, so posters and links work).
 * Synchronous on purpose: it runs in the sign-up transaction. Switched off with {@code rwx.demo-data.enabled=false}.
 */
@Component
@ConditionalOnProperty(name = "rwx.demo-data.enabled", havingValue = "true", matchIfMissing = true)
class MovieDemoData {

    /** A demo title; {@code seasons} and {@code tvStatus} are null for a movie. */
    record Demo(MovieType type, String tmdbId, String title, int year, String rating, String poster,
            String description, Integer seasons, TvStatus tvStatus, String status, boolean favorite) {
    }

    static final List<Demo> TITLES = List.of(
            new Demo(MovieType.MOVIE, "27205", "Inception", 2010, "4.5", "4Kc9ij5DeAwexVwVoT0fGHWK5WM",
                    "A thief who steals secrets from dreams is offered one last job: plant an idea.", null, null,
                    "seen", true),
            new Demo(MovieType.MOVIE, "157336", "Interstellar", 2014, "5.0", "6KiSSndIMLj1swkpPNq2lYppDVQ",
                    "Explorers use a wormhole to look for a new home for humanity.", null, null, "seen", true),
            new Demo(MovieType.MOVIE, "550", "Fight Club", 1999, null, "74RcH5EIo9IrPIgsZw7mGd989tW",
                    "An insomniac and a soap salesman start an underground club.", null, null, "planned", false),
            new Demo(MovieType.TV, "1396", "Breaking Bad", 2008, "5.0", "rB2zuh010Qh7LS1qgqG319kTx0H",
                    "A chemistry teacher with cancer turns to making drugs.", 5, TvStatus.ENDED, "seen", true),
            new Demo(MovieType.TV, "70523", "Dark", 2017, null, "pIlwYFoSOzqTJjMoLpgxBeiN2Pl",
                    "A missing child sets four families on a hunt for answers across three generations.", 3,
                    TvStatus.ENDED, "planned", false));

    private final MovieRepository movies;

    private final Clock clock;

    MovieDemoData(MovieRepository movies, Clock clock) {
        this.movies = movies;
        this.clock = clock;
    }

    @EventListener
    void on(UserCreatedEvent event) {
        var now = clock.instant();
        for (int i = 0; i < TITLES.size(); i++) {
            movies.saveAndFlush(entity(event.userId(), TITLES.get(i), now.minusSeconds(i)));
        }
    }

    static MovieEntity entity(UUID userId, Demo demo, Instant now) {
        var ref = new MovieRef(MovieSourceId.TMDB, demo.type(), demo.tmdbId());
        var item = new MovieItem(ref,
                "https://www.themoviedb.org/" + demo.type().value() + "/" + demo.tmdbId(), demo.title(), demo.title(),
                demo.description(), "https://image.tmdb.org/t/p/w342/" + demo.poster() + ".jpg", demo.year(),
                demo.rating() == null ? null : new BigDecimal(demo.rating()), demo.tvStatus(), demo.seasons());
        var movie = new MovieEntity(userId, UUID.randomUUID(), demo.tmdbId(), item, now);
        movie.apply(demo.status(), demo.favorite(), null, null, now);
        return movie;
    }

}
