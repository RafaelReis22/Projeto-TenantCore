-- Papel usado pelo product-service.
-- O usuário criado pela imagem do Postgres (POSTGRES_USER) é superusuário, e
-- superusuário ignora RLS. Por isso a aplicação nunca deve se conectar com ele.
\getenv app_password APP_DB_PASSWORD

CREATE ROLE app_user
    LOGIN PASSWORD :'app_password'
    NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
