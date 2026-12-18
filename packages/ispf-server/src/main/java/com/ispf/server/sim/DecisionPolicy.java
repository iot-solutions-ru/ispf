package com.ispf.server.sim;

import com.ispf.server.config.IspfRoles;
import com.ispf.server.security.PlatformUserStore;
import com.ispf.server.tenant.TenantStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

import static com.ispf.server.sim.SimDecisionController.*;

@Component
@PropertySource(value="classpath:ispf-decision-policy.properties", ignoreResourceNotFound=true)
public class DecisionPolicy {
    private final PlatformUserStore users;
    private final TenantStore tenants;
    private final Map<String,String> sources = new HashMap<>();
    private final Set<String> planners, reviewers, executors, dispatchers;
    private final ZoneId zone;

    public DecisionPolicy(PlatformUserStore users, TenantStore tenants,
            @Value("${ispf.decisions.sources:}") String bindings,
            @Value("${ispf.decisions.planners:admin,developer,planner}") String planners,
            @Value("${ispf.decisions.reviewers:admin,approver}") String reviewers,
            @Value("${ispf.decisions.executors:admin,operator,executor}") String executors,
            @Value("${ispf.decisions.dispatchers:admin,dispatcher}") String dispatchers,
            @Value("${ispf.decisions.timezone:UTC}") String timezone) {
        this.users=users;
        this.tenants=tenants;
        this.planners=roles(planners);
        this.reviewers=roles(reviewers);
        this.executors=roles(executors);
        this.dispatchers=roles(dispatchers);
        this.zone=ZoneId.of(timezone);
        for (String item:bindings.split(",")) {
            if (item.isBlank()) continue;
            String[] parts=item.trim().split("=",2);
            if (parts.length!=2 || parts[1].isBlank()) throw new IllegalArgumentException("Invalid decision source");
            sources.put(parts[0].trim(),parts[1].trim());
        }
    }

    private Set<String> roles(String csv) {
        return new HashSet<>(Arrays.asList(csv.split("\\s*,\\s*")));
    }

    @Value("${ispf.decisions.trace-models:}")
    private String traceModels="";
    boolean trace(String path) { return roles(traceModels).contains(path); }

    String source(String path,Spec spec) {
        return sources.getOrDefault(path,spec.settings()==null ? "" : Objects.toString(spec.settings().get("replaySource"),""));
    }

    LocalDate today() { return LocalDate.now(zone); }

    boolean can(Authentication auth, String action) {
        var allowed=switch(action) {
            case "prepare" -> planners;
            case "approve" -> reviewers;
            case "dispatch" -> dispatchers;
            case "execute" -> executors;
            default -> Set.<String>of();
        };
        return !Collections.disjoint(IspfRoles.extractRoles(auth),allowed);
    }

    static boolean independent(Plan plan,String user) {
        return plan.events().stream().noneMatch(e->Set.of("REVIEW","SUBMITTED").contains(e.change().state())
                && e.user().equalsIgnoreCase(user));
    }

    boolean validOwner(Authentication auth,String name) {
        return name!=null && users.findByUsername(name).filter(u->u.enabled()&&u.username().equals(name)).isPresent()
                && (IspfRoles.isGlobalAdmin(auth) || tenants.findTenantIdForUser(auth.getName()).equals(tenants.findTenantIdForUser(name)));
    }

    static void allow(boolean ok) {
        if (!ok) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Action requires a different authorized participant");
    }

    static boolean deviation(Plan plan) {
        var actual=plan.events().getLast().change().actual();
        return actual!=null && !actual.isEmpty() && plan.spec().goals().stream().anyMatch(g->!g.met(actual.get(g.key())));
    }

    Map<String,Object> access(String path,Plan plan,Authentication auth) {
        var out=new LinkedHashMap<String,Object>();
        var last=plan.events().getLast().change();
        boolean own=auth.getName().equalsIgnoreCase(last.owner());
        out.put("username",auth.getName());
        out.put("today",today().toString());
        out.put("source",source(path,plan.spec()));
        out.put("prepare",can(auth,"prepare"));
        out.put("approve",can(auth,"approve") && independent(plan,auth.getName()));
        out.put("independent",independent(plan,auth.getName()));
        out.put("returnPlan",can(auth,"approve") || can(auth,"prepare"));
        out.put("dispatch",can(auth,"dispatch"));
        out.put("execute",can(auth,"dispatch") || (own && can(auth,"execute")));
        return out;
    }
}
