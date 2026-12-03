package com.javanix.rwx.identity.internal.oidc;

import com.javanix.rwx.api.model.UiLocale;
import com.javanix.rwx.identity.internal.AccountService;
import com.javanix.rwx.identity.internal.ExternalProfile;
import com.javanix.rwx.identity.internal.exception.AccountDisabledException;
import com.javanix.rwx.identity.security.UserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Arrays;
import java.util.Locale;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.i18n.AcceptHeaderLocaleResolver;

/**
 * Turns the validated ID token into the RWX account: logs the user in or creates it and hands back the session
 * principal (id only). The profile comes from the ID token alone; the registration has no userinfo endpoint.
 */
@Component
class IdpUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private static final AcceptHeaderLocaleResolver LOCALES = new AcceptHeaderLocaleResolver();

    static {
        LOCALES.setSupportedLocales(Arrays.stream(UiLocale.values()).map(l -> Locale.of(l.getValue())).toList());
        // without it a request without the header gets the server's default locale
        LOCALES.setDefaultLocale(Locale.of(UiLocale.EN.getValue()));
    }

    private final AccountService accounts;

    IdpUserService(AccountService accounts) {
        this.accounts = accounts;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) {
        var token = request.getIdToken();
        // sub is already required by Spring's ID token validation; the login is ours to require
        if (token.getSubject() == null || token.getPreferredUsername() == null || token.getPreferredUsername().isBlank()) {
            throw new OAuth2AuthenticationException(new OAuth2Error("invalid_id_token"));
        }
        var profile = new ExternalProfile(token.getSubject(), token.getPreferredUsername(), token.getFullName(),
                token.getPicture());
        try {
            return new UserPrincipal(accounts.loginOrCreate(profile, signUpLocale()), token);
        } catch (AccountDisabledException e) {
            // surfaces as the generic login failure; no session is created
            throw new OAuth2AuthenticationException(new OAuth2Error("account_disabled"), e);
        }
    }

    /** The OIDC callback is the browser's own redirect, so its Accept-Language is the user's device language. */
    private static String signUpLocale() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? signUpLocale(attributes.getRequest()) : UiLocale.EN.getValue();
    }

    /** The contract locale (en, ru, uk) best matching the header; {@code en} when nothing supported matches. */
    static String signUpLocale(HttpServletRequest request) {
        return LOCALES.resolveLocale(request).getLanguage();
    }
}
