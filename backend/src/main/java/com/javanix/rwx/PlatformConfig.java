package com.javanix.rwx;

import com.javanix.rwx.common.Limits;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** The app's own settings; the clock, the problem handling, the body limit and the SPA come from the shared libraries. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(Limits.class)
class PlatformConfig {
}
