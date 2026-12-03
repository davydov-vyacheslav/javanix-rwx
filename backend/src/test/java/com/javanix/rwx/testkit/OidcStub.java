package com.javanix.rwx.testkit;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stand-in for the portal IdP: token and JWKS endpoints. Signs ID tokens with a test key, and enforces the client
 * secret, grant type, one-time codes bound to their redirect_uri, and the PKCE verifier like the real server. The test performs the authorization redirect
 * itself and hands that redirect to {@link #issueCode}, which binds the code to its {@code nonce} and PKCE challenge.
 */
public class OidcStub {

    public static final String CLIENT_ID = "test-client";
    public static final String CLIENT_SECRET = "test-secret";
    public static final String SUB = "idp-sub-4242";
    /** Never reaches the application's session, store or logs. */
    public static final String ACCESS_TOKEN = "stubbed_access_token_value";

    private static final String BASIC = "Basic " + Base64.getEncoder()
            .encodeToString((CLIENT_ID + ":" + CLIENT_SECRET).getBytes(StandardCharsets.UTF_8));

    record TokenResponse(String accessToken, String tokenType, String idToken) {
    }

    record ErrorResponse(String error) {
    }

    private record Grant(String idToken, String codeChallenge, String redirectUri) {
    }

    private static final JsonMapper JSON = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();

    private final RSAKey key = generate("test-key");
    private final RSAKey foreignKey = generate("test-key"); // same kid, other key: a real signature mismatch
    private final HttpServer server;
    private final Map<String, Grant> codes = new ConcurrentHashMap<>();
    public volatile boolean failTokenEndpoint;
    /** ID tokens are signed by a key the JWKS does not publish. */
    public volatile boolean signWithForeignKey;

    OidcStub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/oauth2/token", this::token);
        server.createContext("/oauth2/jwks", this::jwks);
        server.start();
    }

    public String issuer() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void stop() {
        server.stop(0);
    }

    /** A code for the default profile (sub, preferred_username, name, picture). */
    public void issueCode(String code, String authorizationRedirect) {
        issueCode(code, authorizationRedirect, claims -> { });
    }

    /** {@code tweak} may replace or remove (set to null) any claim of the default profile. */
    public void issueCode(String code, String authorizationRedirect, Consumer<JWTClaimsSet.Builder> tweak) {
        var query = UriComponentsBuilder.fromUri(URI.create(authorizationRedirect)).build().getQueryParams();
        var now = new Date();
        var claims = new JWTClaimsSet.Builder()
                .issuer(issuer())
                .subject(SUB)
                .audience(CLIENT_ID)
                .issueTime(now)
                .expirationTime(new Date(now.getTime() + 60_000))
                .claim("nonce", decode(query.getFirst("nonce")))
                .claim("preferred_username", "octo")
                .claim("name", "Octo Cat")
                .claim("picture", "https://a/x.png");
        tweak.accept(claims);
        codes.put(code, new Grant(sign(claims.build()), decode(query.getFirst("code_challenge")),
                decode(query.getFirst("redirect_uri"))));
    }

    private String sign(JWTClaimsSet claims) {
        var signing = signWithForeignKey ? foreignKey : key;
        try {
            var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signing.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(signing));
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private void token(HttpExchange ex) throws IOException {
        if (failTokenEndpoint) {
            reply(ex, 502, Map.of());
            return;
        }
        var form = UriComponentsBuilder.newInstance()
                .query(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).build().getQueryParams();
        var grant = codes.remove(decode(form.getFirst("code")));
        var verifier = decode(form.getFirst("code_verifier"));
        var ok = grant != null && "authorization_code".equals(form.getFirst("grant_type"))
                && grant.redirectUri().equals(decode(form.getFirst("redirect_uri"))) && BASIC.equals(ex.getRequestHeaders().getFirst("Authorization"))
                && verifier != null && grant.codeChallenge().equals(s256(verifier));
        reply(ex, ok ? 200 : 400, ok ? new TokenResponse(ACCESS_TOKEN, "Bearer", grant.idToken())
                : new ErrorResponse("invalid_grant"));
    }

    private void jwks(HttpExchange ex) throws IOException {
        var body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        ex.getResponseBody().write(body);
        ex.close();
    }

    private static String s256(String verifier) {
        try {
            var digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String decode(String value) {
        return value == null ? null : UriUtils.decode(value, StandardCharsets.UTF_8);
    }

    private static RSAKey generate(String kid) {
        try {
            return new RSAKeyGenerator(2048).keyID(kid).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void reply(HttpExchange ex, int status, Object body) throws IOException {
        var bytes = JSON.writeValueAsBytes(body);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
