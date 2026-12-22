// OPA e Postgres reais, compilados para WebAssembly.
// Usam os arquivos de /regras, copiados do repositório por scripts/sincronizar-painel.sh.
const PGLITE = 'https://cdn.jsdelivr.net/npm/@electric-sql/pglite@0.6.4/dist/index.js';
const OPA = 'https://cdn.jsdelivr.net/npm/@open-policy-agent/opa-wasm@1.10.0/dist/opa-wasm-browser.esm.js';
const regra = (nome) => new URL(`./regras/${nome}`, import.meta.url);

const CONSULTA = 'SELECT id, name, price, tenant_id\nFROM products\nWHERE deleted = false\nORDER BY id';
const INSERCAO = 'INSERT INTO products (name, price, tenant_id)\nVALUES ($1, $2, $3)\nRETURNING id, name, price, tenant_id';

async function baixar(nome) {
  const resposta = await fetch(regra(nome));
  if (!resposta.ok) throw new Error(`${nome}: HTTP ${resposta.status}`);
  return resposta;
}

export async function criarMotor() {
  const [{ PGlite }, opa, sql, wasm] = await Promise.all([
    import(PGLITE),
    import(OPA),
    baixar('01-init-rls.sql').then((r) => r.text()),
    baixar('policy.wasm').then((r) => r.arrayBuffer()),
  ]);
  const carregarPolitica = opa.loadPolicy ?? opa.default.loadPolicy;
  const [politica, primeiroBanco] = await Promise.all([carregarPolitica(wasm), criarBanco(PGlite, sql)]);
  let banco = primeiroBanco;

  async function requisitar({ usuario, metodo, alvo, produto, camadas }) {
    const etapas = {};

    etapas.token = { estado: 'passou', dados: { tenant_id: usuario.tenant, role: usuario.papel } };

    const entrada = {
      user: { tenant_id: usuario.tenant, role: usuario.papel },
      request: { method: metodo, path: '/api/products' },
      resource: { tenant_id: alvo },
    };
    if (camadas.opa) {
      const decisao = politica.evaluate(entrada)[0].result;
      etapas.opa = {
        estado: decisao.allow === true ? 'passou' : 'barrou',
        entrada,
        saida: { allow: decisao.allow, ...(decisao.reason && { reason: decisao.reason }) },
      };
    } else {
      etapas.opa = { estado: 'desligada', entrada };
    }

    if (etapas.opa.estado === 'barrou') {
      etapas.servico = { estado: 'nao-chegou' };
      etapas.rls = { estado: 'nao-chegou' };
      return { etapas, barradaPor: 'opa', recebidas: [], banco: await todasAsLinhas() };
    }

    etapas.servico = { estado: 'passou', tenant: usuario.tenant };

    await banco.exec(`ALTER TABLE products ${camadas.rls ? 'ENABLE' : 'DISABLE'} ROW LEVEL SECURITY`);
    const recebidas = await banco.transaction(async (tx) => {
      await tx.exec('SET LOCAL ROLE app_user');
      await tx.query("SELECT set_config('app.current_tenant', $1, true)", [usuario.tenant]);
      const { rows } = metodo === 'POST'
        ? await tx.query(INSERCAO, [produto.nome, produto.preco, usuario.tenant])
        : await tx.query(CONSULTA);
      return rows;
    });
    etapas.rls = {
      estado: camadas.rls ? 'passou' : 'desligada',
      tenant: usuario.tenant,
      sql: metodo === 'POST' ? INSERCAO : CONSULTA,
      linhas: recebidas.length,
    };
    return { etapas, recebidas, banco: await todasAsLinhas() };
  }

  // Visão do superusuário, que ignora o RLS: serve para mostrar o que ficou escondido.
  async function todasAsLinhas() {
    return (await banco.query(CONSULTA)).rows;
  }

  async function restaurar() {
    const anterior = banco;
    banco = await criarBanco(PGlite, sql);
    await anterior.close();
    return todasAsLinhas();
  }

  return { requisitar, restaurar, todasAsLinhas };
}

async function criarBanco(PGlite, sql) {
  const banco = await PGlite.create();
  await banco.exec('CREATE ROLE app_user NOSUPERUSER NOBYPASSRLS');
  await banco.exec(sql);
  return banco;
}
