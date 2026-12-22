# 🛡️ Projeto TenantCore
## Enterprise Multi-tenant Cloud Infrastructure

![Raio X de uma requisição: o OPA barra o cliente B ao pedir dados do cliente A](docs/raio-x.png)

*The unblinking sentinel of your microservices ecosystem.*

[![Java 21](https://img.shields.io/badge/Java-21-orange?style=flat-square&logo=openjdk)](https://openjdk.org/)
[![Spring Boot 3.2](https://img.shields.io/badge/Spring_Boot-3.2-green?style=flat-square&logo=springboot)](https://spring.io/projects/spring-boot)
[![Docker](https://img.shields.io/badge/Docker-Ready-blue?style=flat-square&logo=docker)](https://www.docker.com/)

---

## 🔍 Visão Geral

O **TenantCore** é uma infraestrutura de segurança distribuída projetada para aplicações SaaS modernas que exigem isolamento crítico de dados. Ele não apenas controla quem entra, mas garante que **nenhum dado vaze entre clientes (Tenants)** nas camadas mais profundas do sistema.

### 🏆 Diferenciais de Especialista

- **Zero-Trusted Data**: Isolamento nativo via **PostgreSQL Row-level Security (RLS)**.
- **Dynamic Governance**: Políticas de acesso via **Open Policy Agent (OPA)** (Rego).
- **Identity First**: Centralizado em **Keycloak** (OIDC/OAuth2).
- **High Performance**: Rate-limiting distribuído com **Redis**.

---

## 🏗️ Arquitetura do Sistema

```mermaid
graph TD
    classDef secure stroke:#00ffff,stroke-width:2px;
    classDef actor fill:#222,stroke:#fff,color:#fff;

    User((User)):::actor -->|JWT Request| TenantCore[TenantCore]:::secure
    TenantCore -->|1. Auth Check| Keycloak[Keycloak IAM]
    TenantCore -->|2. Authorize?| OPA[Open Policy Agent]:::secure
    OPA -->|Allow/Deny| TenantCore
    TenantCore -->|3. Forward| ProductService[Product Service]
    ProductService -->|4. Set Session| Postgres[(PostgreSQL Vault)]:::secure
    Postgres -->|RLS Enforcement| RowLevel[Row Level Security]
```

---

## 🔐 Camadas de Blindagem (O "Cofre")

| Camada | Tecnologia | Função Principal |
| :--- | :--- | :--- |
| **Borda** | Spring Cloud Gateway | Filtro de entrada, auditoria e roteamento. |
| **Identidade** | Keycloak | Autenticação RSA256 e gestão de Claims de Tenant. |
| **Decisão** | OPA (Rego) | Polícia de acesso baseada em atributos (ABAC). |
| **Persistência** | Postgres RLS | Garantia matemática de que um Tenant nunca vê dados de outro. |

---

## 📄 Architectural Decision Records (ADR)

### 🛡️ Isolamento Nativo (RLS vs Filtros)

A maioria dos sistemas tenta isolar dados no código Java (`WHERE tenant_id = ?`). Isso é fatal se um desenvolvedor esquecer o filtro em uma nova query.

No **TenantCore**, usamos **Row-Level Security (RLS)**:

- **Segurança Garantida:** O banco de dados bloqueia o acesso mesmo se o código falhar.
- **Eficiência:** O isolamento acontece na camada mais profunda da persistência.
- **Expertise:** Demonstra domínio de recursos avançados do PostgreSQL.

#### Exemplo de Política no Postgres

```sql
-- O banco impõe o filtro automaticamente por Tenant
CREATE POLICY tenant_isolation_policy ON products
    USING (tenant_id = current_setting('app.current_tenant', true));
```

#### Duas armadilhas do RLS que este projeto trata

- **Superusuário ignora RLS.** O usuário criado pela imagem do Postgres é superusuário, então o serviço se conecta com `app_user`, um papel sem privilégios (`postgres-init/00-roles.sql`).
- **O pool reaproveita conexões.** O Tenant é gravado na conexão a cada empréstimo (`TenantAwareDataSource`), para uma requisição nunca herdar o Tenant da anterior.

---

## 🚀 Como Executar (Modo Showcase)

Basta um comando para subir todo o ecossistema pronto para ser testado:

```bash
# Clone e entre na pasta do projeto
# Suba todo o ecossistema (TenantCore, Auth, DB, OPA)
docker compose up -d --build
```

Quando os containers subirem, abra o **Raio X** em http://localhost:9000.

### 🩻 Raio X de uma requisição

O painel mostra em qual camada cada requisição passa ou é barrada, e deixa desligar o OPA ou o RLS para ver o que acontece. O OPA e o Postgres rodam no navegador com o mesmo `policy.rego` e o mesmo `01-init-rls.sql` do repositório. O login e o serviço Java são simulados. Na primeira visita ele baixa os dois motores da internet.

![Com o RLS desligado, o cliente B vê os produtos do cliente A](docs/raio-x-vazamento.png)

Se mudar a política ou o SQL, rode `scripts/sincronizar-painel.sh` (precisa do `opa` instalado).

---

## 🛠️ Stack Tecnológica

| Camada | Tecnologia | Ícone |
| :--- | :--- | :--- |
| **Backend** | Java 21, Spring Boot 3.2 | ![Java](https://img.shields.io/badge/Java-ED8B00?style=for-the-badge&logo=openjdk&logoColor=white) |
| **Borda** | Spring Cloud Gateway | ![Spring](https://img.shields.io/badge/Spring-6DB33F?style=for-the-badge&logo=spring&logoColor=white) |
| **Segurança** | Keycloak 24 & OPA | ![Keycloak](https://img.shields.io/badge/Keycloak-A10000?style=for-the-badge&logo=keycloak&logoColor=white) |
| **Database** | PostgreSQL 16 (RLS) | ![Postgres](https://img.shields.io/badge/PostgreSQL-316192?style=for-the-badge&logo=postgresql&logoColor=white) |
| **Cache** | Redis 7 | ![Redis](https://img.shields.io/badge/redis-%23DD0031.svg?style=for-the-badge&logo=redis&logoColor=white) |

---

## 🔒 Security Showcase
O diferencial deste projeto é a **Defesa em Profundidade**. Você pode testar o isolamento tentando acessar dados de um Tenant A com um Token do Tenant B. O isolamento acontece em **três níveis**:
1. **TenantCore:** O filtro OPA compara o `tenant_id` do JWT com o Tenant pedido no header `X-Tenant-ID`.
2. **Service:** O `TenantFilter` usa só o Tenant do token e ignora o que o cliente pedir.
3. **Banco de Dados:** O **RLS** garante que a query só retorne o que pertence ao Tenant logado.

O Keycloak já sobe com quatro usuários de demonstração, todos com a senha `demo`:

| Usuário | Tenant | Papel |
| :--- | :--- | :--- |
| `ana` | `TENANT_A` | ADMIN |
| `alex` | `TENANT_A` | USER |
| `bruna` | `TENANT_B` | ADMIN |
| `bento` | `TENANT_B` | USER |

```bash
# Token da Bruna, do Tenant B
TOKEN=$(curl -s http://localhost:8888/realms/MultiTenantSaaS/protocol/openid-connect/token \
  -d grant_type=password -d client_id=tenantcore-demo \
  -d username=bruna -d password=demo | sed 's/.*"access_token":"\([^"]*\)".*/\1/')

# Vê só os produtos do Tenant B
curl http://localhost:9000/api/products -H "Authorization: Bearer $TOKEN"

# Pede os do Tenant A: 403, barrada pelo OPA
curl -i http://localhost:9000/api/products -H "Authorization: Bearer $TOKEN" -H "X-Tenant-ID: TENANT_A"
```

> Senhas e login por senha servem só para rodar na sua máquina.

---

Mantido com 🛡️ pela equipe **TenantCore Architects**.
