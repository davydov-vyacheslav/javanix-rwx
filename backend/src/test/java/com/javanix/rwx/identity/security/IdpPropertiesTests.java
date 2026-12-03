package com.javanix.rwx.identity.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class IdpPropertiesTests {

    private static final String[] VALID = {"rwx.auth.idp.issuer=http://127.0.0.1:1", "rwx.auth.idp.client-id=rwx",
            "rwx.auth.idp.client-secret=s3cret"};

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(IdpProperties.class)
    static class Props {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Props.class);

    @ParameterizedTest
    @ValueSource(strings = {"issuer", "client-id", "client-secret"})
    void aBlankRequiredValueFailsStartup(String name) {
        runner.withPropertyValues(VALID).withPropertyValues("rwx.auth.idp." + name + "=")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void anIssuerWithATrailingSlashFailsStartup() {
        runner.withPropertyValues(VALID).withPropertyValues("rwx.auth.idp.issuer=http://127.0.0.1:1/")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void anInternalUrlWithATrailingSlashFailsStartup() {
        runner.withPropertyValues(VALID).withPropertyValues("rwx.auth.idp.internal-url=http://idp.internal/")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void aBlankInternalUrlMeansTheIssuer() {
        runner.withPropertyValues(VALID).withPropertyValues("rwx.auth.idp.internal-url=").run(context -> assertThat(
                context.getBean(IdpProperties.class).registration().getProviderDetails().getTokenUri())
                .isEqualTo("http://127.0.0.1:1/oauth2/token"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"issuer", "client-id", "client-secret"})
    void aMissingRequiredValueFailsStartup(String name) {
        var present = Arrays.stream(VALID).filter(p -> !p.startsWith("rwx.auth.idp." + name + "=")).toArray(String[]::new);
        runner.withPropertyValues(present).run(context -> assertThat(context).hasFailed());
    }

    @Test
    void registrationIsBuiltWithoutContactingTheIdp() {
        // nothing listens on 127.0.0.1:1: discovery would fail here, so this is what lets RWX start while the IdP is down
        runner.withPropertyValues(VALID).run(context -> {
            var registration = context.getBean(IdpProperties.class).registration();
            assertThat(registration.getRegistrationId()).isEqualTo("idp");
            assertThat(registration.getProviderDetails().getAuthorizationUri()).isEqualTo("http://127.0.0.1:1/oauth2/authorize");
            assertThat(registration.getProviderDetails().getTokenUri()).isEqualTo("http://127.0.0.1:1/oauth2/token");
            assertThat(registration.getProviderDetails().getJwkSetUri()).isEqualTo("http://127.0.0.1:1/oauth2/jwks");
            assertThat(registration.getProviderDetails().getIssuerUri()).isEqualTo("http://127.0.0.1:1");
            assertThat(registration.getRedirectUri()).isEqualTo("{baseUrl}/api/v1/auth/oidc/callback");
            assertThat(registration.getScopes()).containsExactlyInAnyOrder("openid", "profile");
        });
    }

    @Test
    void internalUrlCarriesTheServerSideCallsOnly() {
        runner.withPropertyValues(VALID).withPropertyValues("rwx.auth.idp.internal-url=http://idp.internal")
                .run(context -> {
                    var details = context.getBean(IdpProperties.class).registration().getProviderDetails();
                    assertThat(details.getAuthorizationUri()).isEqualTo("http://127.0.0.1:1/oauth2/authorize");
                    assertThat(details.getTokenUri()).isEqualTo("http://idp.internal/oauth2/token");
                    assertThat(details.getJwkSetUri()).isEqualTo("http://idp.internal/oauth2/jwks");
                    assertThat(details.getIssuerUri()).isEqualTo("http://127.0.0.1:1");
                });
    }
}
