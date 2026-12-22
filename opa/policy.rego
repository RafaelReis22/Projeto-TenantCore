package nexus.authz

import rego.v1

# Decisão padrão é negar tudo
default allow := false

# Permitir se:
allow if {
    # O usuário pertence ao Tenant correto (Isolamento)
    same_tenant

    # O método HTTP é permitido para a Role do usuário
    user_has_permission
}

# O Tenant do token precisa ser o mesmo Tenant pedido na requisição
same_tenant if {
    input.user.tenant_id != ""
    input.user.tenant_id == input.resource.tenant_id
}

# Verificação de Permissões (RBAC)
user_has_permission if {
    input.user.role == "ADMIN"
}

user_has_permission if {
    input.user.role == "USER"
    input.request.method == "GET" # User só lê
}

# Detalhes da negação (útil para auditoria). Fica indefinido quando o acesso é permitido.
reason := "O token é de um cliente e o pedido é de outro." if {
    not same_tenant
} else := "O papel USER só pode ler." if {
    not user_has_permission
    input.user.role == "USER"
} else := "O papel do usuário não tem permissão." if {
    not user_has_permission
}
