package com.javanix.rwx.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.javanix.portal.testkit.Api;
import com.javanix.rwx.testkit.IntegrationTest;
import com.javanix.rwx.testkit.TestUsers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class PortalTests {

    @Autowired Api api;
    @Autowired TestUsers users;

    @Test
    void configuredUrlIsReturnedToASignedInUser() {
        var res = api.as(users.create()).get("/api/v1/portal").expect(200);
        assertThat(res.<String>json("$.appsUrl")).isEqualTo("https://auth.example.com/apps.json");
    }

    @Test
    void anonymousIsProblem401() {
        api.get("/api/v1/portal").expectProblem(401, "unauthorized");
    }
}
