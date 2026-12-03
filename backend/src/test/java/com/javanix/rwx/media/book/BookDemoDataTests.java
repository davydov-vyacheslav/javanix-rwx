package com.javanix.rwx.media.book;

import static org.assertj.core.api.Assertions.assertThat;

import com.javanix.rwx.identity.UserCreatedEvent;
import com.javanix.rwx.testkit.IntegrationTest;
import com.javanix.rwx.testkit.TestUsers;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The seeder is built by hand because the shared test context switches demo data off ({@code rwx.demo-data.enabled});
 * the repository, the schema and its constraints are real.
 */
@IntegrationTest
class BookDemoDataTests {

    @Autowired BookRepository repository;
    @Autowired TestUsers users;
    @Autowired JdbcClient jdbc;

    private BookDemoData seeder() {
        return new BookDemoData(repository, Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC));
    }

    private int count(java.util.UUID user) {
        return jdbc.sql("select count(*) from books where user_id = ?").param(user).query(Integer.class).single();
    }

    @Test
    void aNewUserGetsEveryDemoRowThroughTheRealSchema() {
        var user = users.createWithoutDefaults().id();

        seeder().on(new UserCreatedEvent(user, "en"));

        assertThat(count(user)).isEqualTo(BookDemoData.BOOKS.size());
        assertThat(jdbc.sql("select count(*) from books where user_id = ? and is_favorite").param(user).query(Integer.class).single())
                .isPositive();
    }

    @Test
    void seedingOneUserLeavesAnotherUntouched() {
        var seeded = users.createWithoutDefaults().id();
        var other = users.createWithoutDefaults().id();

        seeder().on(new UserCreatedEvent(seeded, "en"));

        assertThat(count(other)).isZero();
    }

    @Test
    void twoUsersEachGetTheirOwnCopy() {
        var a = users.createWithoutDefaults().id();
        var b = users.createWithoutDefaults().id();

        seeder().on(new UserCreatedEvent(a, "en"));
        seeder().on(new UserCreatedEvent(b, "en"));

        assertThat(count(a)).isEqualTo(count(b)).isEqualTo(BookDemoData.BOOKS.size());
    }
}
