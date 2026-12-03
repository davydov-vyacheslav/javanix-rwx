package com.javanix.rwx.reminders.subscription;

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
class SubscriptionDemoDataTests {

    @Autowired SubscriptionRepository repository;
    @Autowired TestUsers users;
    @Autowired JdbcClient jdbc;

    private SubscriptionDemoData seeder() {
        return new SubscriptionDemoData(repository, Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC));
    }

    private int count(java.util.UUID user) {
        return jdbc.sql("select count(*) from subscriptions where user_id = ?").param(user).query(Integer.class).single();
    }

    @Test
    void aNewUserGetsEveryDemoRowThroughTheRealSchema() {
        var user = users.createWithoutDefaults().id();

        seeder().on(new UserCreatedEvent(user, "en"));

        assertThat(count(user)).isEqualTo(SubscriptionDemoData.SUBSCRIPTIONS.size());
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

        assertThat(count(a)).isEqualTo(count(b)).isEqualTo(SubscriptionDemoData.SUBSCRIPTIONS.size());
    }
}
