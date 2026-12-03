package com.javanix.rwx.identity.internal.web;

import com.javanix.rwx.api.PortalApi;
import com.javanix.rwx.api.model.Portal;
import com.javanix.rwx.identity.security.PortalProperties;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PortalController implements PortalApi {

    private final PortalProperties portal;

    PortalController(PortalProperties portal) {
        this.portal = portal;
    }

    @Override
    public ResponseEntity<Portal> getPortal() {
        return ResponseEntity.ok(new Portal(portal.appsUrl()));
    }
}
