package com.javanix.rwx.common;

import com.javanix.portal.web.InvalidRequestException;
import com.javanix.portal.web.Violation;
import java.util.List;

/** The one validation problem that only RWX has: no source recognizes the URL. */
public final class SourceUrlViolation {

    private SourceUrlViolation() {
    }

    /** No source recognizes the sourceUrl; the URL is user input and is never echoed. */
    public static InvalidRequestException unrecognized() {
        return new InvalidRequestException(List.of(new Violation("sourceUrl", "not a supported source URL")));
    }
}
