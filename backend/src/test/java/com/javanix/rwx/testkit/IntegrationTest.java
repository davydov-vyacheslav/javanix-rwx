package com.javanix.rwx.testkit;

import com.javanix.portal.testkit.PortalIntegrationTest;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.event.RecordApplicationEvents;

/**
 * Full-stack test on real Postgres, an OIDC stub and MockMvc (the shared {@link PortalIntegrationTest}) plus this app's
 * fixtures (the provider stub, the users). Every class using it shares one cached Spring context, so do not add
 * per-class configuration (properties, extra beans) to it.
 *
 * <p>Testkit, reused by every module: inject {@link com.javanix.portal.testkit.Api} and {@link TestUsers}.
 * <pre>{@code
 * var f = users.two();                                        // users A and B, each with a real session
 * api.as(f.a()).patch("/api/v1/settings", body).expect(200);  // CSRF token is added to non-GET calls
 * api.as(f.b()).get("/api/v1/settings").expect(200);          // isolation check: B sees only B's record
 * api.get("/api/v1/me").expectProblem(401, "unauthorized");   // anonymous
 * api.as(f.a()).noCsrf().delete(path).expectProblem(403, "csrf");
 * }</pre>
 * Test data is never cleaned up; ids are random, so assert on your own users' rows only.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@PortalIntegrationTest
@RecordApplicationEvents
@Import(TestInfra.class)
public @interface IntegrationTest {
}
