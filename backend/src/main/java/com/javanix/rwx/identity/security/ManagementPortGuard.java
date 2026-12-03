package com.javanix.rwx.identity.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Fails startup when the actuator would share the app port, which is the one behind the Ingress. */
@Component
class ManagementPortGuard {

    ManagementPortGuard(@Value("${management.server.port:#{null}}") Integer managementPort,
            @Value("${server.port:8080}") int serverPort) {
        if (managementPort != null && managementPort != 0 && managementPort == serverPort) {
            throw new IllegalStateException("management.server.port must differ from server.port (" + serverPort
                    + "): the prometheus endpoint would be reachable through the Ingress");
        }
    }
}
