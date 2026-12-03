package com.javanix.rwx.identity.security;

import com.javanix.rwx.api.AuthApi;
import java.util.Map;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

/**
 * {@code rwx.auth.idp.*}: the portal identity provider. The registration is built from these values instead of
 * issuer discovery, so startup does not depend on the IdP and the server-side calls can use an in-cluster address
 * ({@code internalUrl}, default the issuer) while the browser and the ID token {@code iss} use the public one.
 * A blank required value or an issuer or internal URL with a trailing slash fails startup.
 *
 * @param issuer       public issuer, without a trailing slash; must equal the ID token {@code iss}
 * @param internalUrl  base of the token and JWKS calls; optional
 */
@ConfigurationProperties("rwx.auth.idp")
@Validated
record IdpProperties(@NotBlank @Pattern(regexp = ".*[^/]") String issuer, @Pattern(regexp = "|.*[^/]") String internalUrl, @NotBlank String clientId,
        @NotBlank String clientSecret) {

    ClientRegistration registration() {
        var internal = StringUtils.hasText(internalUrl) ? internalUrl : issuer;
        return ClientRegistration.withRegistrationId("idp")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}" + AuthApi.PATH_OIDC_LOGIN_CALLBACK)
                .scope("openid", "profile")
                .issuerUri(issuer)
                .authorizationUri(issuer + "/oauth2/authorize")
                .tokenUri(internal + "/oauth2/token")
                .jwkSetUri(internal + "/oauth2/jwks")
                // browser-facing, read by OidcClientInitiatedLogoutSuccessHandler
                .providerConfigurationMetadata(Map.of("end_session_endpoint", issuer + "/connect/logout"))
                .userNameAttributeName(IdTokenClaimNames.SUB)
                .build();
    }
}
