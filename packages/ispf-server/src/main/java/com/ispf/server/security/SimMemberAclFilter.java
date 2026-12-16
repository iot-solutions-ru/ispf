package com.ispf.server.security;

import com.ispf.server.security.acl.VariableAclRequestContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Forces MEMBER variable-ACL mode for every interactive {@code /api/v1/sim/**} request.
 * Platform jobs must use {@link VariableAclRequestContext#callAsSystem} explicitly instead.
 */
public class SimMemberAclFilter extends OncePerRequestFilter {

    private static final String SIM_API_PREFIX = "/api/v1/sim";

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null) {
            return true;
        }
        String context = request.getContextPath();
        if (context != null && !context.isEmpty() && path.startsWith(context)) {
            path = path.substring(context.length());
        }
        // Exact /api/v1/sim or /api/v1/sim/... — not /api/v1/simulator.
        return !(path.equals(SIM_API_PREFIX) || path.startsWith(SIM_API_PREFIX + "/"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        IOException[] io = {null};
        ServletException[] servlet = {null};
        RuntimeException[] runtime = {null};
        VariableAclRequestContext.callAsMember(authentication, () -> {
            try {
                filterChain.doFilter(request, response);
            } catch (IOException ex) {
                io[0] = ex;
            } catch (ServletException ex) {
                servlet[0] = ex;
            } catch (RuntimeException ex) {
                runtime[0] = ex;
            }
            return null;
        });
        if (io[0] != null) {
            throw io[0];
        }
        if (servlet[0] != null) {
            throw servlet[0];
        }
        if (runtime[0] != null) {
            throw runtime[0];
        }
    }
}
