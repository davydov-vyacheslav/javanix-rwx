package com.javanix.rwx.common;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * What one user may store (properties {@code rwx.limits.*}). Sign-up is open, so every list a user can grow
 * has a bound; beyond it the answer is 422 {@code limit_reached}. The bound of a request body is the library's
 * ({@code portal.limits.max-body-bytes}, 413). The bounds also keep the
 * responses that list a whole library, or the whole account, small enough for the JVM heap of the image. Only live items
 * count: a deleted item frees its place.
 */
@ConfigurationProperties("rwx.limits")
public record Limits(
        @DefaultValue("2000") int maxBooks,
        @DefaultValue("2000") int maxMovies,
        @DefaultValue("500") int maxSubscriptions,
        @DefaultValue("500") int maxLicenses) {
}
