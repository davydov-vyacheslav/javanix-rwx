/**
 * Shared kernel of the app: its per-user limits, the contract enum converters, the URL validators and the problems only
 * RWX has (gone, duplicate). The generic exceptions and the problem advice come from the shared library
 * {@code javanix-common-web}. An open module, so any module may use everything here; it depends on no other module.
 * Module-specific exceptions (an invalid setting) stay in their module and are mapped there, with
 * {@link com.javanix.portal.web.Problems}.
 */
@ApplicationModule(displayName = "Common", type = ApplicationModule.Type.OPEN)
package com.javanix.rwx.common;

import org.springframework.modulith.ApplicationModule;
