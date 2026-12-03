package com.javanix.rwx.identity.internal;

/** What we keep from the identity provider: the IdP {@code sub} plus display metadata. Never a token. */
public record ExternalProfile(String externalId, String login, String name, String avatarUrl) {
}
