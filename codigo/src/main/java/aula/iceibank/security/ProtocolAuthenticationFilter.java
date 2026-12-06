package aula.iceibank.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import aula.iceibank.exception.BusinessException;
import java.io.IOException;

/** Authenticate internal money-moving routes before parsing any request body. */
@Component
public class ProtocolAuthenticationFilter extends OncePerRequestFilter {
    private final InternalAgencySecurityService authentication;
    public ProtocolAuthenticationFilter(InternalAgencySecurityService authentication) {
        this.authentication = authentication;
    }
    @Override protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/2pc/") && !("POST".equals(request.getMethod()) && path.startsWith("/bully/"));
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                            FilterChain chain) throws ServletException, IOException {
        try {
            String key = request.getHeader("x-token-interno");
            authentication.validate(key == null ? request.getHeader("X-Agency-Key") : key);
        } catch (BusinessException exception) {
            response.setStatus(401);
            response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"Token interno ausente ou inválido\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
