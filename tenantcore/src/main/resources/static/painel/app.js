import { criarMotor } from './motor.js';

const USUARIOS = {
  ana: { nome: 'Ana', papel: 'ADMIN', tenant: 'TENANT_A' },
  alex: { nome: 'Alex', papel: 'USER', tenant: 'TENANT_A' },
  bruna: { nome: 'Bruna', papel: 'ADMIN', tenant: 'TENANT_B' },
  bento: { nome: 'Bento', papel: 'USER', tenant: 'TENANT_B' },
};
const PRODUTO = { nome: 'Teclado', preco: 350 };
const CENARIOS = [
  { titulo: 'Ver o que é meu', usuario: 'bruna', metodo: 'GET', alvo: 'TENANT_B', opa: true, rls: true },
  { titulo: 'Pedir dados de outro cliente', usuario: 'bruna', metodo: 'GET', alvo: 'TENANT_A', opa: true, rls: true },
  { titulo: 'Criar sem permissão', usuario: 'bento', metodo: 'POST', alvo: 'TENANT_B', opa: true, rls: true },
  { titulo: 'E se o OPA for contornado?', usuario: 'bruna', metodo: 'GET', alvo: 'TENANT_A', opa: false, rls: true },
  { titulo: 'E se esquecerem o RLS?', usuario: 'bruna', metodo: 'GET', alvo: 'TENANT_B', opa: true, rls: false },
];
const PORTAS = [
  { id: 'token', nome: 'Token', papel: 'Diz quem está pedindo' },
  { id: 'opa', nome: 'OPA', papel: 'Decide se pode pedir', chave: true },
  { id: 'servico', nome: 'Serviço', papel: 'Faz a consulta' },
  { id: 'rls', nome: 'Postgres RLS', papel: 'Decide que linhas saem', chave: true },
];
const ESTADOS = { passou: 'Passou', barrou: 'Barrou', desligada: 'Desligada', 'nao-chegou': 'Não chegou aqui', espera: 'Aguardando' };
const PASSO_MS = 280;

const $ = (id) => document.getElementById(id);
const letra = (tenant) => tenant.slice(-1);
const classeCliente = (tenant) => (tenant === 'TENANT_A' ? 'cliente-a' : 'cliente-b');
const moeda = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL' });
const menosMovimento = matchMedia('(prefers-reduced-motion: reduce)');

let motor;
let envioAtual = 0;
let fila = Promise.resolve();
let ultimo;
let animacao;

function criar(tag, props = {}, ...filhos) {
  const no = Object.assign(document.createElement(tag), props);
  no.append(...filhos);
  return no;
}

function montar() {
  for (const [id, u] of Object.entries(USUARIOS)) {
    $('usuario').append(new Option(`${u.nome}, ${u.papel} do cliente ${letra(u.tenant)}`, id));
  }
  CENARIOS.forEach((cenario) => {
    const botao = criar('button', { type: 'button', className: 'cenario', textContent: cenario.titulo, disabled: true });
    botao.addEventListener('click', () => { aplicar(cenario); enviar(); mostrarTrajeto(); });
    $('cenarios').append(botao);
  });
  PORTAS.forEach((porta) => {
    const corpo = criar('button', { type: 'button', className: 'porta-corpo', disabled: true },
      criar('span', { className: 'porta-nome', textContent: porta.nome }),
      criar('span', { className: 'porta-papel', textContent: porta.papel }),
      criar('span', { className: 'porta-estado', textContent: ESTADOS.espera }));
    corpo.setAttribute('aria-controls', 'prova');
    corpo.addEventListener('click', () => mostrarProva(porta.id));
    const item = criar('li', { className: 'porta', id: `porta-${porta.id}` }, corpo);
    if (porta.chave) {
      const chave = criar('input', { type: 'checkbox', id: `chave-${porta.id}`, checked: true });
      chave.setAttribute('role', 'switch');
      chave.setAttribute('aria-label', porta.id.toUpperCase());
      chave.addEventListener('change', marcarPendente);
      item.append(criar('label', { className: 'chave' }, chave, criar('span', { textContent: `${porta.id.toUpperCase()} ligado` })));
    }
    $('portas').append(item);
  });
  for (const id of ['usuario', 'metodo', 'alvo']) $(id).addEventListener('change', marcarPendente);
  $('pedido').addEventListener('submit', (evento) => { evento.preventDefault(); enviar(); mostrarTrajeto(); });
  $('recomecar').addEventListener('click', restaurar);
  aplicar(CENARIOS[0]);
}

function aplicar(cenario) {
  $('usuario').value = cenario.usuario;
  $('metodo').value = cenario.metodo;
  $('alvo').value = cenario.alvo;
  $('chave-opa').checked = cenario.opa;
  $('chave-rls').checked = cenario.rls;
  atualizarSelecao();
}

function lerPedido() {
  return {
    usuario: USUARIOS[$('usuario').value],
    metodo: $('metodo').value,
    alvo: $('alvo').value,
    produto: PRODUTO,
    camadas: { opa: $('chave-opa').checked, rls: $('chave-rls').checked },
  };
}

function atualizarSelecao() {
  const pedido = lerPedido();
  [...$('cenarios').children].forEach((botao, i) => {
    const c = CENARIOS[i];
    const igual = c.usuario === $('usuario').value && c.metodo === pedido.metodo && c.alvo === pedido.alvo
      && c.opa === pedido.camadas.opa && c.rls === pedido.camadas.rls;
    botao.setAttribute('aria-pressed', igual);
  });
  $('usuario').parentElement.className = `campo ${classeCliente(pedido.usuario.tenant)}`;
  $('alvo').parentElement.className = `campo ${classeCliente(pedido.alvo)}`;
  $('ponto').className = `ponto ${classeCliente(pedido.usuario.tenant)}`;
  for (const id of ['opa', 'rls']) {
    $(`chave-${id}`).nextElementSibling.textContent = `${id.toUpperCase()} ${$(`chave-${id}`).checked ? 'ligado' : 'desligado'}`;
  }
}

function marcarPendente() {
  envioAtual += 1;
  atualizarSelecao();
  if (!motor) return;
  limparPortas();
  posicionarPonto(-1);
  $('veredito').textContent = 'Requisição alterada';
  $('explicacao').textContent = 'Envie para ver o novo resultado.';
  desenharLinhas(null);
  $('prova').replaceChildren(criar('p', { className: 'vazio', textContent: 'A prova aparece depois do envio.' }));
}

function limparPortas() {
  PORTAS.forEach(({ id }) => pintarPorta(id, 'espera'));
}

function pintarPorta(id, estado) {
  const item = $(`porta-${id}`);
  item.dataset.estado = estado;
  item.querySelector('.porta-estado').textContent = ESTADOS[estado];
  const corpo = item.querySelector('.porta-corpo');
  corpo.disabled = estado === 'espera';
  if (estado === 'espera') corpo.removeAttribute('aria-pressed');
}

function enviar() {
  const envio = ++envioAtual;
  const pedido = lerPedido();
  // O banco é um só: as requisições entram em fila, e só a mais recente é desenhada.
  fila = fila.then(async () => {
    if (envio !== envioAtual) return;
    try {
      const resultado = await motor.requisitar(pedido);
      if (envio === envioAtual) await apresentar(pedido, resultado, envio);
    } catch (erro) {
      console.error(erro);
      if (envio === envioAtual) mostrarErro('A requisição não terminou', 'Tente enviar de novo. O detalhe do erro está no console.');
    }
  });
}

async function apresentar(pedido, resultado, envio) {
  ultimo = { pedido, resultado };
  limparPortas();
  posicionarPonto(-1);
  for (const [indice, { id }] of PORTAS.entries()) {
    const { estado } = resultado.etapas[id];
    if (estado === 'nao-chegou') { pintarPorta(id, estado); continue; }
    await moverPonto(indice, estado === 'barrou');
    if (envio !== envioAtual) return;
    pintarPorta(id, estado);
  }
  const { titulo, detalhe, prova } = interpretar(pedido, resultado);
  $('veredito').textContent = titulo;
  $('explicacao').textContent = detalhe;
  $('recomecar').hidden = resultado.banco.length <= 3;
  desenharLinhas(resultado, pedido);
  mostrarProva(prova);
}

function interpretar({ usuario, metodo, alvo, camadas }, { etapas, barradaPor, recebidas }) {
  const meu = letra(usuario.tenant);
  const outro = letra(alvo);
  if (barradaPor === 'opa') {
    return { titulo: 'Barrada no OPA', detalhe: `${etapas.opa.saida.reason} O banco nem foi consultado.`, prova: 'opa' };
  }
  if (metodo === 'POST') {
    const desvio = alvo !== usuario.tenant ? ` O pedido citava o cliente ${outro}, mas o serviço só usa o cliente do token.` : '';
    const papel = usuario.papel === 'USER' ? ' O RLS separa clientes, mas não conhece papéis: quem impede um USER de gravar é o OPA.' : '';
    return { titulo: `Produto criado no cliente ${meu}`, detalhe: `${PRODUTO.nome}, ${moeda.format(PRODUTO.preco)}.${desvio}${papel}`, prova: papel ? 'opa' : 'rls' };
  }
  const vazadas = recebidas.filter((linha) => linha.tenant_id !== usuario.tenant).length;
  if (vazadas) {
    return {
      titulo: `Vazou: o cliente ${meu} viu ${vazadas} ${vazadas === 1 ? 'produto' : 'produtos'} de outro cliente`,
      detalhe: 'A consulta do serviço não filtra por cliente. Sem o RLS, nada mais separa os dados.',
      prova: 'rls',
    };
  }
  if (alvo !== usuario.tenant) {
    return {
      titulo: `Pediu o cliente ${outro}, recebeu só o ${meu}`,
      detalhe: 'O pedido passou sem o OPA, mas o Postgres só entrega as linhas do cliente que está no token.',
      prova: 'rls',
    };
  }
  return {
    titulo: `O cliente ${meu} vê só o que é dele`,
    detalhe: camadas.opa ? 'As camadas concordaram e o Postgres escondeu as linhas do outro cliente.' : 'Mesmo sem o OPA, o Postgres escondeu as linhas do outro cliente.',
    prova: 'rls',
  };
}

function desenharLinhas(resultado, pedido) {
  const banco = resultado?.banco ?? ultimo?.resultado.banco ?? [];
  const recebidas = new Set((resultado?.recebidas ?? []).map((linha) => linha.id));
  $('linhas').replaceChildren(...banco.map((linha) => {
    const entregue = recebidas.has(linha.id);
    const situacao = !resultado ? '' : entregue ? (linha.tenant_id === pedido.usuario.tenant ? 'Entregue' : 'Vazou') : 'Não entregue';
    return criar('li', { className: `linha ${classeCliente(linha.tenant_id)}${entregue ? ' entregue' : ''}${situacao === 'Vazou' ? ' vazou' : ''}` },
      criar('span', { className: 'dono', }, criar('span', { className: 'so-leitor', textContent: 'Cliente ' }), letra(linha.tenant_id)),
      criar('span', { className: 'produto', textContent: linha.name.replace(/ \(Tenant .\)$/, '') }),
      criar('span', { className: 'preco', textContent: moeda.format(Number(linha.price)) }),
      criar('span', { className: 'situacao', textContent: situacao }));
  }));
}

function mostrarProva(id) {
  const { pedido, resultado } = ultimo;
  const etapa = resultado.etapas[id];
  PORTAS.forEach((porta) => $(`porta-${porta.id}`).querySelector('.porta-corpo').setAttribute('aria-pressed', porta.id === id));
  $('titulo-prova').textContent = `Prova: ${PORTAS.find((porta) => porta.id === id).nome}`;
  const bloco = (titulo, texto) => [criar('h4', { textContent: titulo }), criar('pre', {}, criar('code', { textContent: texto }))];
  const nota = (texto) => criar('p', { textContent: texto });
  const json = (valor) => JSON.stringify(valor, null, 2);

  let partes;
  if (etapa.estado === 'nao-chegou') {
    partes = [nota('A requisição foi barrada antes de chegar aqui.')];
  } else if (id === 'token') {
    partes = [nota('Dados que o Keycloak assina no JWT. O usuário não consegue trocar o cliente sem invalidar a assinatura.'), ...bloco('Conteúdo do token (simulado)', json(etapa.dados))];
  } else if (id === 'opa') {
    partes = etapa.estado === 'desligada'
      ? [nota('O OPA não foi consultado. É o que acontece quando alguém chama o serviço direto, sem passar pelo gateway.'), ...bloco('Pergunta que não foi feita', json(etapa.entrada))]
      : [...bloco('Pergunta', json(etapa.entrada)), ...bloco('Resposta de policy.rego', json(etapa.saida))];
  } else if (id === 'servico') {
    partes = [nota('O product-service lê o cliente do token e o grava na conexão do banco. O cliente citado no pedido é ignorado.'), ...bloco('Contexto (simulado)', `app.current_tenant = '${etapa.tenant}'`)];
  } else {
    partes = [
      ...bloco('Consulta executada por app_user', etapa.sql + ';'),
      ...bloco(etapa.estado === 'desligada' ? 'Política ignorada, RLS desligado' : 'Política aplicada pelo Postgres', "tenant_id = current_setting('app.current_tenant', true)"),
      nota(pedido.metodo === 'POST'
        ? `Gravado com tenant_id = '${etapa.tenant}'.`
        : `O banco tem ${resultado.banco.length} linhas e devolveu ${etapa.linhas}. Repare que a consulta não filtra por cliente.`),
    ];
  }
  $('prova').replaceChildren(...partes);
}

function centroDaPorta(indice, antes) {
  const trajeto = $('trajeto').getBoundingClientRect();
  if (indice < 0) return vertical() ? { x: 0, y: -14 } : { x: -14, y: 0 };
  const porta = $(`porta-${PORTAS[indice].id}`).getBoundingClientRect();
  return vertical()
    ? { x: 0, y: porta.top - trajeto.top + (antes ? -2 : porta.height / 2) }
    : { x: porta.left - trajeto.left + (antes ? -6 : porta.width / 2), y: 0 };
}

const vertical = () => matchMedia('(max-width: 760px)').matches;
const translacao = ({ x, y }) => `translate(${x}px, ${y}px)`;
let posicao = { indice: -1, antes: false };

function posicionarPonto(indice, antes = false) {
  animacao?.cancel();
  posicao = { indice, antes };
  $('ponto').style.transform = translacao(centroDaPorta(indice, antes));
}

async function moverPonto(indice, antes) {
  const de = getComputedStyle($('ponto')).transform;
  posicionarPonto(indice, antes);
  if (menosMovimento.matches) return;
  animacao = $('ponto').animate([{ transform: de }, { transform: $('ponto').style.transform }],
    { duration: PASSO_MS, easing: 'cubic-bezier(0.77, 0, 0.175, 1)' });
  await animacao.finished.catch(() => {});
}

// No celular as camadas ficam abaixo da tela: leva a pessoa até elas.
function mostrarTrajeto() {
  if (!vertical()) return;
  const topo = $('trajeto').getBoundingClientRect().top + scrollY - 24;
  scrollTo({ top: topo, behavior: menosMovimento.matches ? 'auto' : 'smooth' });
}

async function restaurar() {
  $('recomecar').disabled = true;
  envioAtual += 1;
  fila = fila.then(() => motor.restaurar()).finally(() => { $('recomecar').disabled = false; });
  await fila;
  aplicar(CENARIOS[0]);
  enviar();
  $('enviar').focus();
}

function mostrarErro(titulo, detalhe) {
  $('veredito').textContent = titulo;
  $('explicacao').textContent = detalhe;
}

async function iniciar() {
  $('enviar').disabled = true;
  $('enviar').textContent = 'Carregando';
  try {
    motor = await criarMotor();
  } catch (erro) {
    console.error(erro);
    mostrarErro('Não deu para carregar o laboratório', 'O Postgres e o OPA vêm da internet na primeira visita. Confira a conexão e tente de novo.');
    $('enviar').textContent = 'Tentar de novo';
    $('enviar').disabled = false;
    $('enviar').onclick = (evento) => { evento.preventDefault(); $('enviar').onclick = null; location.reload(); };
    return;
  }
  document.querySelectorAll('.cenario').forEach((botao) => { botao.disabled = false; });
  $('enviar').textContent = 'Enviar requisição';
  $('enviar').disabled = false;
  enviar();
}

new ResizeObserver(() => { if (animacao?.playState !== 'running') posicionarPonto(posicao.indice, posicao.antes); }).observe($('trajeto'));
montar();
iniciar();
