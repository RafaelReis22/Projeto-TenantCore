-- Criação da Tabela de Produtos (Exemplo de Dados de Cliente)
CREATE TABLE products (
    id SERIAL PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    price DECIMAL(10, 2) NOT NULL,
    tenant_id VARCHAR(50) NOT NULL, -- Identificador do Cliente (Tenant)
    deleted BOOLEAN NOT NULL DEFAULT FALSE -- Exclusão lógica usada pela entidade Product
);

-- Habilitar Row Level Security (RLS)
-- FORCE aplica a política também ao dono da tabela.
ALTER TABLE products ENABLE ROW LEVEL SECURITY;
ALTER TABLE products FORCE ROW LEVEL SECURITY;

-- Política de Isolamento: Um usuário só vê e só CRIA dados do seu próprio Tenant
-- A cláusula USING protege o SELECT. A cláusula WITH CHECK protege o INSERT/UPDATE.
-- Sem tenant na sessão, current_setting(..., true) devolve NULL e nenhuma linha aparece.
CREATE POLICY tenant_isolation_policy ON products
    USING (tenant_id = current_setting('app.current_tenant', true))
    WITH CHECK (tenant_id = current_setting('app.current_tenant', true));

-- Histórico gravado pelo Hibernate Envers (@Audited), com o mesmo isolamento
CREATE SEQUENCE revinfo_seq START WITH 1 INCREMENT BY 50;

CREATE TABLE revinfo (
    rev INTEGER PRIMARY KEY,
    revtstmp BIGINT
);

CREATE TABLE products_aud (
    id BIGINT NOT NULL,
    rev INTEGER NOT NULL REFERENCES revinfo (rev),
    revtype SMALLINT,
    name VARCHAR(255),
    price DECIMAL(10, 2),
    tenant_id VARCHAR(50),
    deleted BOOLEAN,
    PRIMARY KEY (rev, id)
);

ALTER TABLE products_aud ENABLE ROW LEVEL SECURITY;
ALTER TABLE products_aud FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation_policy ON products_aud
    USING (tenant_id = current_setting('app.current_tenant', true))
    WITH CHECK (tenant_id = current_setting('app.current_tenant', true));

-- Permissões mínimas da aplicação. Sem DELETE: a exclusão é lógica.
GRANT SELECT, INSERT, UPDATE ON products TO app_user;
GRANT SELECT, INSERT ON products_aud, revinfo TO app_user;
GRANT USAGE ON SEQUENCE products_id_seq, revinfo_seq TO app_user;

-- Inserir dados de teste para diferentes Tenants
INSERT INTO products (name, price, tenant_id) VALUES ('Iphone 15 (Tenant A)', 5000, 'TENANT_A');
INSERT INTO products (name, price, tenant_id) VALUES ('Macbook M3 (Tenant A)', 12000, 'TENANT_A');
INSERT INTO products (name, price, tenant_id) VALUES ('Galaxy S24 (Tenant B)', 4500, 'TENANT_B');
