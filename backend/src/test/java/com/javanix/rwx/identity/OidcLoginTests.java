package com.javanix.rwx.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.javanix.rwx.identity.internal.persistence.CredentialRepository;
import com.javanix.portal.identity.UserPrincipal;
import com.javanix.portal.testkit.Api;
import com.javanix.portal.testkit.Api.Res;
import com.javanix.rwx.testkit.IntegrationTest;
import com.javanix.portal.testkit.OidcStub;
import com.javanix.rwx.testkit.TestUsers;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.session.SessionRepository;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class OidcLoginTests {

    static final String CALLBACK = "/api/v1/auth/oidc/callback?";
    @Autowired Api api;
    @Autowired MockMvc mvc;
    @Autowired TestUsers users;
    @Autowired SessionRepository<?> sessions;
    @Autowired CredentialRepository credentials;
    @Autowired OidcStub idp;
    @Autowired ApplicationEvents events;

    /** The authorization redirect the browser would follow, and the pre-auth session it belongs to. */
    record Started(Cookie session, String location, String state) {
    }

    @AfterEach
    void resetStub() {
        idp.failTokenEndpoint = false;
        idp.signWithForeignKey = false;
    }

    @Test
    void firstLoginCreatesUserAndCredentialAndAFreshSession() {
        var sub = newSub();
        var started = start();
        idp.issueCode("c1", started.location(), c -> c.subject(sub));
        var done = callback(started, "code=c1&state=" + started.state()).expect(302);
        var fresh = done.cookie("SESSION");

        assertThat(done.header("Location")).isEqualTo("/");
        assertThat(fresh.getValue()).as("session fixation").isNotEqualTo(started.session().getValue());
        api.withCookie(started.session()).get("/api/v1/me").expect(401);
        var me = api.withCookie(fresh).get("/api/v1/me").expect(200);
        assertThat(me.<String>json("$.displayName")).isEqualTo("Octo Cat");
        assertThat(me.<String>json("$.avatarUrl")).isEqualTo("https://a/x.png");
        var credential = credentials.findByTypeAndExternalId("oidc", sub).orElseThrow();
        assertThat(credential.getUserId().toString()).isEqualTo(me.<String>json("$.id"));
    }

    @Test
    void newSubCreatesOneUserAndPublishesTheEventOnceSecondLoginReusesIt() {
        var sub = newSub();
        var first = login(sub, c -> { }).expect(302).cookie("SESSION");
        var firstId = api.withCookie(first).get("/api/v1/me").expect(200).<String>json("$.id");
        var second = login(sub, c -> { }).expect(302).cookie("SESSION");
        var secondId = api.withCookie(second).get("/api/v1/me").expect(200).<String>json("$.id");

        assertThat(secondId).isEqualTo(firstId);
        assertThat(events.stream(UserCreatedEvent.class).filter(e -> e.userId().toString().equals(firstId)))
                .hasSize(1);
        assertThat(credentials.findByUserId(UUID.fromString(firstId))).hasSize(1);
    }

    @Test
    void renamedProfileUpdatesTheCredentialMetadataOnly() {
        var sub = newSub();
        login(sub, c -> c.claim("preferred_username", "old").claim("name", "Old").claim("picture", "https://a/1.png"))
                .expect(302);
        var userId = credentials.findByTypeAndExternalId("oidc", sub).orElseThrow().getUserId();
        login(sub, c -> c.claim("preferred_username", "new").claim("name", "New").claim("picture", "https://a/2.png"))
                .expect(302);

        var credential = credentials.findByTypeAndExternalId("oidc", sub).orElseThrow();
        assertThat(credential.getUserId()).isEqualTo(userId);
        assertThat(credential.login() + "|" + credential.name() + "|" + credential.avatarUrl())
                .isEqualTo("new|New|https://a/2.png");
    }

    @Test
    void missingNameFallsBackToTheLoginAndNoPictureIsNull() {
        var sub = newSub();
        var fresh = login(sub, c -> c.claim("name", null).claim("picture", null)).expect(302).cookie("SESSION");

        var me = api.withCookie(fresh).get("/api/v1/me").expect(200);
        assertThat(me.<String>json("$.displayName")).isEqualTo("octo");
        assertThat(me.<String>json("$.avatarUrl")).isNull();
    }

    @Test
    void sessionIsShortLivedBeforeLoginAndFullTtlAfterwards() {
        var started = start();
        assertThat(maxInactive(started.session())).isEqualTo(600);

        idp.issueCode("c2", started.location());
        var done = callback(started, "code=c2&state=" + started.state()).expect(302);

        assertThat(maxInactive(done.cookie("SESSION"))).isEqualTo(30 * 24 * 3600);
        assertThat(done.setCookie("SESSION")).contains("HttpOnly", "SameSite=Lax", "Max-Age=2592000");
    }

    @ParameterizedTest
    @ValueSource(strings = {"code=ok&state=forged", "code=ok", "code=never-issued&state={state}",
            "error=access_denied&state={state}", "state={state}"})
    void badCallbackIsGenericFailureAndStartsNoSession(String query) {
        var started = start();
        idp.issueCode("ok", started.location());

        assertFailed(callback(started, query.replace("{state}", started.state())));
        api.withCookie(started.session()).get("/api/v1/me").expect(401);
    }

    static Stream<Arguments> badIdTokens() {
        Consumer<JWTClaimsSet.Builder> wrongIssuer = c -> c.issuer("http://evil.example");
        Consumer<JWTClaimsSet.Builder> wrongAudience = c -> c.audience("another-client");
        Consumer<JWTClaimsSet.Builder> expired = c -> c.expirationTime(new Date(System.currentTimeMillis() - 600_000));
        Consumer<JWTClaimsSet.Builder> wrongNonce = c -> c.claim("nonce", "not-the-one");
        Consumer<JWTClaimsSet.Builder> noNonce = c -> c.claim("nonce", null);
        Consumer<JWTClaimsSet.Builder> noSub = c -> c.subject(null);
        Consumer<JWTClaimsSet.Builder> noUsername = c -> c.claim("preferred_username", null);
        Consumer<JWTClaimsSet.Builder> blankUsername = c -> c.claim("preferred_username", " ");
        return Stream.of(
                Arguments.of("issuer", wrongIssuer),
                Arguments.of("audience", wrongAudience),
                Arguments.of("expiry", expired),
                Arguments.of("nonce", wrongNonce),
                Arguments.of("missing nonce", noNonce),
                Arguments.of("missing sub", noSub),
                Arguments.of("missing preferred_username", noUsername),
                Arguments.of("blank preferred_username", blankUsername));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("badIdTokens")
    void invalidIdTokenFailsGenerically(String name, Consumer<JWTClaimsSet.Builder> tweak) {
        var sub = newSub();
        assertFailed(login(sub, tweak));
        assertThat(credentials.findByTypeAndExternalId("oidc", sub)).isEmpty();
    }

    @Test
    void badSignatureFailsGenerically() {
        idp.signWithForeignKey = true;
        var sub = newSub();

        assertFailed(login(sub, c -> { }));
        assertThat(credentials.findByTypeAndExternalId("oidc", sub)).isEmpty();
    }

    @Test
    void callbackWithoutPreAuthSessionFails() {
        assertFailed(api.get(CALLBACK + "code=x&state=y"));
    }

    @Test
    void stateIsSingleUse() {
        var started = start();
        idp.issueCode("c3", started.location());
        var query = "code=c3&state=" + started.state();
        callback(started, query).expect(302);
        assertFailed(callback(started, query));
    }

    @Test
    void providerFailureFails() {
        var started = start();
        idp.issueCode("c4", started.location());
        idp.failTokenEndpoint = true;
        assertFailed(callback(started, "code=c4&state=" + started.state()));
    }

    @ParameterizedTest
    @CsvSource({"authorization_code, http://app/cb, 200", "authorization_code, http://other/cb, 400",
            "refresh_token, http://app/cb, 400"})
    void theProviderChecksGrantTypeAndRedirectUriOfTheCodeExchange(String grantType, String redirectUri, int status)
            throws Exception {
        var verifier = "v".repeat(43);
        var challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        var code = UUID.randomUUID().toString();
        idp.issueCode(code, idp.issuer() + "/oauth2/authorize?nonce=n&redirect_uri=http://app/cb&code_challenge=" + challenge);

        var form = UriComponentsBuilder.newInstance().queryParam("grant_type", grantType).queryParam("code", code)
                .queryParam("redirect_uri", redirectUri).queryParam("code_verifier", verifier).build().getQuery();
        var basic = Base64.getEncoder().encodeToString(
                (OidcStub.CLIENT_ID + ":" + OidcStub.CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));
        var response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(idp.issuer() + "/oauth2/token"))
                .header("Authorization", "Basic " + basic).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.discarding());

        assertThat(response.statusCode()).isEqualTo(status);
    }

    @Test
    void disabledAccountFails() {
        var sub = newSub();
        login(sub, c -> { }).expect(302);
        var userId = credentials.findByTypeAndExternalId("oidc", sub).orElseThrow().getUserId();
        users.setDisabled(userId, true);

        assertFailed(login(sub, c -> { }));
    }

    @Test
    void forgedCallbackNeverEndsASignedInSession() {
        var user = users.create();
        api.as(user).get(CALLBACK + "state=x").expect(302);
        api.as(user).get(CALLBACK + "error=access_denied");
        api.as(user).get("/api/v1/me").expect(200);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ru,en;q=0.5", "uk-UA", "de"})
    void signUpLocaleComesFromTheCallbacksAcceptLanguage(String header) throws Exception {
        var started = start();
        idp.issueCode("loc", started.location(), c -> c.subject(newSub()));
        var done = new Res(mvc.perform(MockMvcRequestBuilders.get(CALLBACK + "code=loc&state=" + started.state())
                .cookie(started.session()).header("Accept-Language", header)).andReturn().getResponse()).expect(302);

        var expected = header.startsWith("ru") ? "ru" : header.startsWith("uk") ? "uk" : "en";
        assertThat(api.withCookie(done.cookie("SESSION")).get("/api/v1/settings").expect(200).<String>json("$.locale"))
                .isEqualTo(expected);
    }

    @Test
    void tokensAndSecretAreNeverLoggedOrStored(CapturedOutput output) {
        var fresh = login(newSub(), c -> { }).expect(302).cookie("SESSION");
        assertFailed(login(newSub(), c -> c.issuer("http://evil.example")));

        // "eyJ" opens every serialized JWT; the session keeps the ID token string (the logout hint) and nothing else
        assertThat(output.getAll()).doesNotContain(OidcStub.ACCESS_TOKEN, OidcStub.CLIENT_SECRET, "eyJ");
        var session = sessions.findById(sessionId(fresh));
        assertThat(session).isNotNull();
        for (var name : session.getAttributeNames()) {
            assertThat(String.valueOf(session.<Object>getAttribute(name))).as(name)
                    .doesNotContain(OidcStub.ACCESS_TOKEN);
        }
        assertThat(credentials.findAll()).noneMatch(c -> String.valueOf(c.getData()).contains("eyJ"));
    }

    @Test
    void sessionStoreRoundTripsThePrincipalWithItsIdToken() throws Exception {
        var sub = newSub();
        var fresh = login(sub, c -> { }).expect(302).cookie("SESSION");

        // findById deserializes the row written by the real JDBC store
        var session = sessions.findById(sessionId(fresh));
        var context = session.<SecurityContext>getAttribute("SPRING_SECURITY_CONTEXT");
        var principal = (UserPrincipal) context.getAuthentication().getPrincipal();
        // only the token string is stored, not the parsed token
        assertThat(principal.idToken()).isInstanceOf(String.class);
        assertThat(SignedJWT.parse(principal.idToken()).getJWTClaimsSet().getSubject()).isEqualTo(sub);
    }

    @Test
    void logoutReturnsTheEndSessionUrlWithTheStoredHintAndEndsTheSession(CapturedOutput output) throws Exception {
        var sub = newSub();
        var fresh = login(sub, c -> { }).expect(302).cookie("SESSION");

        var out = api.withCookie(fresh).post("/api/v1/auth/logout").expect(200);

        var url = UriComponentsBuilder.fromUriString(out.<String>json("$.redirectUrl")).build();
        assertThat(url.getScheme() + "://" + url.getHost() + ":" + url.getPort() + url.getPath())
                .isEqualTo(idp.issuer() + "/connect/logout");
        var hint = UriUtils.decode(url.getQueryParams().getFirst("id_token_hint"), StandardCharsets.UTF_8);
        assertThat(SignedJWT.parse(hint).getJWTClaimsSet().getSubject()).isEqualTo(sub);
        assertThat(UriUtils.decode(url.getQueryParams().getFirst("post_logout_redirect_uri"), StandardCharsets.UTF_8))
                .isEqualTo("http://localhost/");
        assertThat(out.cookie("SESSION").getMaxAge()).isZero();
        api.withCookie(fresh).get("/api/v1/me").expectProblem(401, null);
        assertThat(output.getAll()).doesNotContain(hint);
    }

    private Started start() {
        var res = api.get("/oauth2/authorization/idp").expect(302);
        var location = res.header("Location");
        var uri = URI.create(location);
        var query = UriComponentsBuilder.fromUri(uri).build().getQueryParams();
        assertThat(location).startsWith(idp.issuer() + "/oauth2/authorize?");
        assertThat(query.getFirst("client_id")).isEqualTo(OidcStub.CLIENT_ID);
        assertThat(query.getFirst("scope")).isEqualTo("openid%20profile");
        assertThat(query.getFirst("response_type")).isEqualTo("code");
        assertThat(query.getFirst("nonce")).isNotBlank();
        assertThat(query.getFirst("redirect_uri")).endsWith("/api/v1/auth/oidc/callback");
        // the stub rejects a code exchange without the matching verifier, so a completed login proves PKCE is sent
        assertThat(query.getFirst("code_challenge_method")).isEqualTo("S256");
        return new Started(res.cookie("SESSION"), location,
                UriUtils.decode(query.getFirst("state"), StandardCharsets.UTF_8));
    }

    private Res callback(Started started, String query) {
        return api.withCookie(started.session()).get(CALLBACK + query);
    }

    private Res login(String sub, Consumer<JWTClaimsSet.Builder> tweak) {
        var started = start();
        var code = UUID.randomUUID().toString();
        idp.issueCode(code, started.location(), c -> {
            c.subject(sub);
            tweak.accept(c);
        });
        return callback(started, "code=" + code + "&state=" + started.state());
    }

    private static String newSub() {
        return "sub-" + UUID.randomUUID();
    }

    // a failed login may expire the pre-auth cookie, but must never set a live one
    private static void assertFailed(Res res) {
        res.expect(302);
        assertThat(res.header("Location")).isEqualTo("/login?error");
        var cookie = res.cookie("SESSION");
        assertThat(cookie == null || cookie.getMaxAge() == 0).as("no live SESSION cookie").isTrue();
    }

    private int maxInactive(Cookie session) {
        return (int) sessions.findById(sessionId(session)).getMaxInactiveInterval().toSeconds();
    }

    private static String sessionId(Cookie session) {
        return new String(Base64.getDecoder().decode(session.getValue()), StandardCharsets.UTF_8);
    }
}
