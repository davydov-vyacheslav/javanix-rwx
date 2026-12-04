package com.javanix.rwx.common;

import static org.assertj.core.api.Assertions.assertThat;

import com.javanix.rwx.media.common.MediaUrls;
import com.javanix.portal.testkit.Api;
import com.javanix.rwx.testkit.Items;
import com.javanix.rwx.testkit.TestInfra;
import com.javanix.portal.testkit.PortalTestInfra;
import com.javanix.portal.testkit.TestPostgres;
import com.javanix.rwx.testkit.TestUsers;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;

/**
 * The per-user bounds and the request body bound, with small values so that they can be reached. A context of its
 * own: the shared one of IntegrationTest must not carry per-class properties.
 */
@SpringBootTest(properties = {"rwx.limits.max-books=2", "rwx.limits.max-movies=1", "rwx.limits.max-subscriptions=2",
        "rwx.limits.max-licenses=1", "portal.limits.max-body-bytes=2000"})
@AutoConfigureMockMvc
@Import({PortalTestInfra.class, TestInfra.class, TestPostgres.class})
class LimitsTests {

    private static final String SUBSCRIPTION = "{\"id\":\"%s\",\"name\":\"%s\",\"renewalPattern\":\"monthly\","
            + "\"remindDays\":3,\"expiryDate\":\"2026-03-15\"}";

    @Autowired Api api;
    @Autowired TestUsers users;

    private static String subscription(UUID id) {
        return SUBSCRIPTION.formatted(id, "Plan");
    }

    @Test
    void aBookBeyondTheBoundIsRefusedAndNothingIsStored() {
        var user = api.as(users.create());
        Items.post(user, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Dune")).expect(201);
        Items.post(user, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Emma")).expect(201);

        Items.post(user, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Ulysses")).expectProblem(422, "limit_reached");

        assertThat(user.get("/api/v1/books").expect(200).<java.util.List<?>>json("$")).hasSize(2);
    }

    @Test
    void aRepeatOfAnExistingIdIsNeverRefusedByTheBound() {
        var user = api.as(users.create());
        var first = UUID.randomUUID();
        Items.post(user, "/api/v1/books", first, MediaUrls.draft("Dune")).expect(201);
        Items.post(user, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Emma")).expect(201);

        Items.post(user, "/api/v1/books", first, MediaUrls.draft("Dune")).expect(200);
    }

    @Test
    void deletingAnItemFreesItsPlace() {
        var user = api.as(users.create());
        var first = UUID.randomUUID();
        Items.post(user, "/api/v1/books", first, MediaUrls.draft("Dune")).expect(201);
        Items.post(user, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Emma")).expect(201);
        Items.post(user, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Ulysses")).expectProblem(422, "limit_reached");

        user.delete("/api/v1/books/" + first).expect(204);

        Items.post(user, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Ulysses")).expect(201);
    }

    @Test
    void theListsAreCountedApartAndPerUser() {
        var one = api.as(users.create());
        var other = api.as(users.create());
        Items.post(one, "/api/v1/movies", UUID.randomUUID(), MediaUrls.draft("Solaris")).expect(201);
        Items.post(one, "/api/v1/movies", UUID.randomUUID(), MediaUrls.draft("Heat")).expectProblem(422, "limit_reached");

        // another list of the same user, and the same list of another user, are not affected
        Items.post(one, "/api/v1/books", UUID.randomUUID(), MediaUrls.draft("Dune")).expect(201);
        Items.post(other, "/api/v1/movies", UUID.randomUUID(), MediaUrls.draft("Solaris")).expect(201);
    }

    @Test
    void subscriptionsAndLicensesHaveTheirOwnBounds() {
        var user = api.as(users.create());
        var first = UUID.randomUUID();
        user.send(HttpMethod.POST, "/api/v1/subscriptions", subscription(first)).expect(201);
        user.send(HttpMethod.POST, "/api/v1/subscriptions", subscription(UUID.randomUUID())).expect(201);

        user.send(HttpMethod.POST, "/api/v1/subscriptions", subscription(UUID.randomUUID()))
                .expectProblem(422, "limit_reached");
        // a repeat at the bound answers with the stored record
        user.send(HttpMethod.POST, "/api/v1/subscriptions", subscription(first)).expect(200);

        user.send(HttpMethod.POST, "/api/v1/licenses", subscription(UUID.randomUUID())).expect(201);
        user.send(HttpMethod.POST, "/api/v1/licenses", subscription(UUID.randomUUID())).expectProblem(422, "limit_reached");
    }

    @Test
    void aBodyAboveTheBoundIsRefusedBeforeAuthenticationAndNothingIsStored() {
        var user = users.create();
        var big = SUBSCRIPTION.formatted(UUID.randomUUID(), "x".repeat(2500));

        api.as(user).send(HttpMethod.POST, "/api/v1/subscriptions", big).expectProblem(413, "payload_too_large");
        // an anonymous request gets the same answer: the filter runs ahead of the security chain
        api.noCsrf().send(HttpMethod.POST, "/api/v1/subscriptions", big).expectProblem(413, "payload_too_large");

        assertThat(api.as(user).get("/api/v1/subscriptions").expect(200).<java.util.List<?>>json("$")).isEmpty();
    }
}
