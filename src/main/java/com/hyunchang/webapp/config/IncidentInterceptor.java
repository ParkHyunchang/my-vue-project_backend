package com.hyunchang.webapp.config;

import com.hyunchang.webapp.service.IncidentService;
import com.hyunchang.webapp.util.SecurityUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

@Component
public class IncidentInterceptor implements HandlerInterceptor {
    private static final String OBSERVATION = IncidentInterceptor.class.getName() + ".observation";
    private static final String RECORDED = IncidentInterceptor.class.getName() + ".recorded";
    private final IncidentService service;

    public IncidentInterceptor(IncidentService service) {
        this.service = service;
    }

    @Override
    public boolean preHandle(
            HttpServletRequest request, HttpServletResponse response, Object handler) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        if (request.getAttribute(OBSERVATION) == null
                && handler instanceof HandlerMethod
                && auth != null
                && auth.isAuthenticated()
                && auth.getAuthorities().stream()
                        .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))
                && pattern instanceof String route
                && route.startsWith("/api/")) {
            request.setAttribute(
                    OBSERVATION,
                    new Observation(SecurityUtils.getCurrentUserId(), request.getMethod(), route));
        }
        return true;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request,
            HttpServletResponse response,
            Object handler,
            Exception ex) {
        if (Boolean.TRUE.equals(request.getAttribute(RECORDED))) return;
        if (!(request.getAttribute(OBSERVATION) instanceof Observation observation)) return;
        int status = response.getStatus();
        if (status < 500 && ex != null) status = 500;
        if (status < 500 || status > 599) return;
        request.setAttribute(RECORDED, true);
        service.observe(observation.owner, observation.method, observation.route, status);
    }

    private record Observation(String owner, String method, String route) {}
}
