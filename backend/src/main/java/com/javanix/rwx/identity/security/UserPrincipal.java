package com.javanix.rwx.identity.security;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * Principal stored in the session's security context; carries only the id, so no stale profile data. It is an
 * {@code OidcUser} only so the oauth2Login filter accepts it for an OpenID registration; there are no claims. The one
 * IdP artifact kept is the ID token, because the IdP's end-session endpoint needs it as {@code id_token_hint}; it is
 * null for sessions that did not come from the IdP login.
 */
public record UserPrincipal(UUID id, OidcIdToken idToken) implements OidcUser, Serializable {

    @Override
    public Map<String, Object> getClaims() {
        return Map.of();
    }

    @Override
    public Map<String, Object> getAttributes() {
        return Map.of();
    }

    @Override
    public OidcUserInfo getUserInfo() {
        return null;
    }

    @Override
    public OidcIdToken getIdToken() {
        return idToken;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }

    @Override
    public String getName() {
        return id.toString();
    }

    @Override
    public String toString() {
        return id.toString();
    }
}
