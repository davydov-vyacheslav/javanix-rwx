package com.javanix.rwx.reminders.license;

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
class LicenseDemoDataTests {

    @Autowired LicenseRepository repository;
    @Autowired TestUsers users;
    @Autowired JdbcClient jdbc;

    private LicenseDemoData seeder() {
        return new LicenseDemoData(repository, Clock.fixed(Instant.parse("2026-12-02T10:00:00Z"), ZoneOffset.UTC));
    }

    private int count(java.util.UUID user) {
        return jdbc.sql("select count(*) from licenses where user_id = ?").param(user).query(Integer.class).single();
    }

    @Test
    void aNewUserGetsEveryDemoRowThroughTheRealSchema() {
        var user = users.createWithoutDefaults().id();

        seeder().on(new UserCreatedEvent(user, "en"));

        assertThat(count(user)).isEqualTo(LicenseDemoData.LICENSES.size());
        assertThat(jdbc.sql("select count(*) from licenses where user_id = ? and license_key is not null and license_key not like 'DEMO-%%'")
                .param(user).query(Integer.class).single()).isZero();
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

        assertThat(count(a)).isEqualTo(count(b)).isEqualTo(LicenseDemoData.LICENSES.size());
    }
}
