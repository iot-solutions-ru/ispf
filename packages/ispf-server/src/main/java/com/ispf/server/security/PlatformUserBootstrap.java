package com.ispf.server.security;

import com.ispf.server.config.IspfSecurityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
public class PlatformUserBootstrap {

    private static final Logger log = LoggerFactory.getLogger(PlatformUserBootstrap.class);

    private final PlatformRoleService roleService;
    private final PlatformUserService userService;
    private final IspfSecurityProperties securityProperties;

    public PlatformUserBootstrap(
            PlatformRoleService roleService,
            PlatformUserService userService,
            IspfSecurityProperties securityProperties
    ) {
        this.roleService = roleService;
        this.userService = userService;
        this.securityProperties = securityProperties;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE + 5)
    public void seedUsersAndSyncTree() {
        roleService.ensureDefaultRoles();
        if (securityProperties.isSeedDefaultUsers()) {
            userService.ensureDefaultUsers();
        } else {
            log.info(
                    "Default local users not seeded (ispf.security.seed-default-users=false). "
                            + "If platform_users is empty, complete first-run via POST /api/v1/auth/setup."
            );
            // Still sync the role/user tree folder structure when users already exist.
            if (userService.hasAnyUsers()) {
                userService.syncUserTree();
            }
        }
    }
}
