package com.nexus.product.filter;

import com.nexus.product.context.TenantContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Lê o Tenant do JWT e guarda no contexto da requisição.
 * Quem leva esse valor ao Postgres é o TenantAwareDataSource.
 */
@Component
public class TenantFilter extends OncePerRequestFilter {

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();

        try {
            if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
                String tenantId = jwt.getClaimAsString("tenant_id");
                if (!StringUtils.hasText(tenantId)) {
                    response.sendError(HttpServletResponse.SC_FORBIDDEN, "Token sem tenant_id");
                    return;
                }
                TenantContext.setTenantId(tenantId);
            }

            chain.doFilter(request, response);
        } finally {
            // ESPECIALISTA: Sempre limpar o ThreadLocal para o Tenant não passar para a próxima requisição.
            TenantContext.clear();
        }
    }
}
