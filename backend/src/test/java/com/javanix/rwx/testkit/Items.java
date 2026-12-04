package com.javanix.rwx.testkit;

import com.javanix.portal.testkit.Api;
import java.util.UUID;
import org.springframework.http.HttpMethod;

/** RWX's one request shape that the shared {@link Api} does not know: the creation of a media item. */
public final class Items {

    private Items() {
    }

    /** POST of a media item: {@code {id, sourceUrl}}. */
    public static Api.Res post(Api api, String path, UUID id, String sourceUrl) {
        return api.send(HttpMethod.POST, path, "{\"id\":\"" + id + "\",\"sourceUrl\":\"" + sourceUrl + "\"}");
    }
}
