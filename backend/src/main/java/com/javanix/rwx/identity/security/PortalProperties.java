package com.javanix.rwx.identity.security;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code rwx.portal.*}: {@code appsUrl} is the public URL of the portal's {@code apps.json}, null without a switcher. */
@ConfigurationProperties("rwx.portal")
public record PortalProperties(URI appsUrl) {

    public PortalProperties {
        if (appsUrl != null && !List.of("http", "https").contains(appsUrl.getScheme())) {
            throw new IllegalArgumentException("rwx.portal.apps-url must be an http or https URL");
        }
    }
}
