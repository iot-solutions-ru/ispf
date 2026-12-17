package com.ispf.server.object;

import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.security.acl.VariableMemberAccessService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Documents MEMBER vs SYSTEM for {@link SimObjectAccessService}: HTTP must enter MEMBER
 * (via {@code SimMemberAclFilter} / {@code callAsMember}); jobs enter SYSTEM explicitly.
 * Outside MEMBER, an authenticated {@code SecurityContextHolder} alone must not silently
 * satisfy variable ACL checks — requireAuthorized* no-ops in SYSTEM (Workflow precedent).
 */
@ExtendWith(MockitoExtension.class)
class SimObjectAccessServiceMemberModeTest {

    @Mock
    ObjectManager objectManager;
    @Mock
    ObjectProvider<ObjectAccessService> objectAccessProvider;
    @Mock
    ObjectProvider<VariableMemberAccessService> variableAccessProvider;
    @Mock
    ObjectProvider<com.ispf.server.history.VariableHistoryService> historyProvider;
    @Mock
    ObjectProvider<com.ispf.server.event.EventService> eventProvider;
    @Mock
    VariableMemberAccessService variableAccess;

    private SimObjectAccessService service;
    private Authentication auth;

    @BeforeEach
    void setUp() {
        lenient().when(variableAccessProvider.getIfAvailable()).thenReturn(variableAccess);
        service = new SimObjectAccessService(
                objectManager, objectAccessProvider, variableAccessProvider, historyProvider, eventProvider);
        auth = UsernamePasswordAuthenticationToken.authenticated("operator", "n/a", List.of());
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void memberModeEnforcesVariableWriteAcl() {
        VariableAclRequestContext.callAsMember(auth, () -> {
            service.requireAuthorizedVariableWrite("root.apps.twin", "speed");
            return null;
        });
        verify(variableAccess).requireWrite(eq("root.apps.twin"), eq("speed"), eq(auth));
    }

    @Test
    void systemModeSkipsMemberAclEvenWhenSecurityContextPopulated() {
        SecurityContextHolder.getContext().setAuthentication(auth);
        VariableAclRequestContext.callAsSystem(() -> {
            service.requireAuthorizedVariableWrite("root.apps.twin", "speed");
            return null;
        });
        verify(variableAccess, never()).requireWrite(any(String.class), any(String.class), any());
    }

    @Test
    void defaultWithoutMemberOrSystemSkipsAcl_httpMustUseFilter() {
        // Footgun documented by owner review п.16: default is SYSTEM.
        // SimMemberAclFilter + callAsSystem on jobs close the interactive gap.
        SecurityContextHolder.getContext().setAuthentication(auth);
        service.requireAuthorizedVariableWrite("root.apps.twin", "speed");
        verify(variableAccess, never()).requireWrite(any(String.class), any(String.class), any());
    }
}
