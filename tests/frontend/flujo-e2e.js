// =====================================================================
//  Prueba E2E del frontend (fastcashC2-react, rama preparar-servidor) en un
//  navegador real (Edge instalado, sin descargar navegadores) contra el backend
//  LOCAL: stack de docker-compose.servidor.yml con DOMINIO=localhost y
//  HTTPS_PUERTO=8443, y la BD con los datos de prueba (cajero1/cajero2).
//  Nunca contra produccion: todas las URL son localhost.
//
//  Preparar (fuera de los repos):  npm i playwright-core@1
//  En fastcashC2-react:  .env.c1 / .env.c2 con VITE_API_URL=https://localhost:8443/cX/api
//                        vite build --mode c1 && vite preview --mode c1 --port 4173
//  Ejecutar:  node flujo-e2e.js c1 http://localhost:4173/<VITE_BASE de c1>
//  Recorre: login, abrir caja, venta, venta repetida (error con "Mensaje"),
//  historial en dos pestanas, anular dos veces, cierre (C1 pide el saldo
//  contado; C2 no) e historial tras el cierre.
// =====================================================================
// Prueba E2E del frontend (rama preparar-servidor) contra el backend del Bloque 1
// (stack de servidor local: Caddy HTTPS :8443 -> backend -> PostgreSQL migrada).
// Uso: node flujo.js <c1|c2> <url base del frontend servido con vite preview>
const { chromium } = require('playwright-core');

const cliente = process.argv[2];
const BASE = process.argv[3];
const USUARIO = 'cajero' + cliente.slice(1);
const CLAVE = 'Clave-Prueba-123';
const BANCO = cliente === 'c1' ? 'BCP C1' : 'INTERBANK C2';
const OPERACION = 'E2E' + cliente.toUpperCase() + Date.now().toString().slice(-7);

const resultados = [];
const llamadas = [];
const erroresPagina = [];
const ok = (paso, cond, detalle = '') => {
  resultados.push({ paso, ok: !!cond });
  console.log(`${cond ? 'OK   ' : 'FALLA'} [${cliente}] ${paso}${detalle ? '  ->  ' + detalle : ''}`);
};

function espiar(page, pestana) {
  page.on('pageerror', (e) => erroresPagina.push(`${pestana}: ${e.message}`));
  page.on('response', async (r) => {
    const url = r.url();
    if (!url.includes('localhost:8443/')) return;
    let cuerpo = '';
    try { cuerpo = await r.text(); } catch { /* sin cuerpo */ }
    const req = r.request();
    if (req.method() === 'OPTIONS') return;
    llamadas.push({ pestana, metodo: req.method(), ruta: url.replace('https://localhost:8443', ''), status: r.status(), cuerpo, envio: req.postData() || '' });
  });
}
const ultima = (metodo, fragmento) => [...llamadas].reverse().find((l) => l.metodo === metodo && l.ruta.includes(fragmento));
const toast = (page, texto) => page.getByText(texto, { exact: false }).first().waitFor({ state: 'visible', timeout: 15000 }).then(() => true, () => false);

async function login(page) {
  await page.goto(BASE + '#/login');
  await page.getByPlaceholder('Ej: jesus').fill(USUARIO);
  await page.getByPlaceholder('••••••••').fill(CLAVE);
  await page.locator('button[type="submit"]').click();
  await page.getByTitle('Cerrar Sesión').waitFor({ timeout: 20000 });
}

(async () => {
  const navegador = await chromium.launch({ channel: 'msedge', headless: true });
  const contexto = await navegador.newContext({ ignoreHTTPSErrors: true, acceptDownloads: true, viewport: { width: 1400, height: 900 } });
  // La ventana de impresion del ticket (window.open) se cierra sola en la app; se ignora.
  contexto.on('page', (p) => { if (p.url() === 'about:blank') p.on('dialog', (d) => d.dismiss().catch(() => {})); });
  const a = await contexto.newPage();
  espiar(a, 'A');

  try {
    // 1. Login
    await login(a);
    const l = ultima('POST', '/auth/login');
    ok('login', l && l.status === 200 && l.ruta === `/${cliente}/api/auth/login`, `${l?.metodo} ${l?.ruta} ${l?.status} ${(l?.cuerpo || '').replace(/"Token":"[^"]*"/, '"Token":"<token>"').slice(0, 110)}`);

    // 2. Abrir caja
    await a.getByRole('button', { name: /Abrir Caja/ }).click();
    const abierta = await toast(a, '¡Turno Iniciado!');
    const ab = ultima('POST', '/caja/abrir');
    ok('abrir caja', abierta && ab?.status === 200, `${ab?.ruta} ${ab?.status} ${ab?.cuerpo.slice(0, 120)}`);

    // 3. Venta (transferencia)
    const vender = async () => {
      await a.goto(BASE + '#/transferencia');
      await a.getByRole('button', { name: BANCO }).first().click();
      await a.getByPlaceholder('0.00').fill('25.50');
      await a.getByPlaceholder('Ej: Juan Perez').fill('Cliente E2E');
      await a.getByPlaceholder('Ej: 123456789').fill(OPERACION);
      await a.locator('button[type="submit"]').click();
    };
    await vender();
    const exito = await toast(a, 'Exitosa');
    const v = ultima('POST', '/ventas/registrar');
    ok('venta', exito && v?.status === 200 && /"status":"OK"/.test(v.cuerpo), `${v?.ruta} ${v?.status} ${v?.cuerpo}`);

    // 3b. Error del backend con "Mensaje" en mayuscula: mismo N de operacion
    await a.waitForTimeout(1500);
    await vender();
    const fraude = await toast(a, 'FRAUDE DETECTADO');
    const v2 = ultima('POST', '/ventas/registrar');
    const generico = await a.getByText('Error al registrar').count();
    ok('venta repetida: muestra el Mensaje del backend', fraude && v2?.status === 400 && generico === 0, `${v2?.status} ${v2?.cuerpo}`);

    // 4. Historial en dos pestanas y anular dos veces la misma venta
    const b = await contexto.newPage();
    espiar(b, 'B');
    await a.goto(BASE + '#/historial');
    await b.goto(BASE + '#/historial');
    const filaA = a.locator('tr', { hasText: OPERACION });
    const filaB = b.locator('tr', { hasText: OPERACION });
    await filaA.waitFor({ timeout: 15000 });
    await filaB.waitFor({ timeout: 15000 });
    const h = ultima('GET', '/ventas/historial');
    ok('historial muestra la venta', (await filaA.count()) === 1, `${h?.ruta} ${h?.status}, fila: ${(await filaA.innerText()).replace(/\s+/g, ' ').slice(0, 90)}`);

    await filaA.getByRole('button', { name: /Anular/ }).click();
    await a.getByRole('button', { name: /Anular Venta/ }).click();
    const anulada = await toast(a, 'Venta Anulada');
    const an1 = ultima('POST', '/ventas/anular');
    ok('anular (1a vez): exito', anulada && /"status":"OK"/.test(an1?.cuerpo || ''), `${an1?.status} ${an1?.cuerpo}`);

    await filaB.getByRole('button', { name: /Anular/ }).click();   // pestana B no se refresco: sigue el boton
    await b.getByRole('button', { name: /Anular Venta/ }).click();
    const errorB = await toast(b, 'Esta venta ya se encuentra anulada.');
    const tituloB = await toast(b, 'No se pudo anular');
    const exitoFalsoB = await b.getByText('La venta se anuló correctamente').count();
    const an2 = ultima('POST', '/ventas/anular');
    ok('anular (2a vez): se muestra como ERROR, no como exito', errorB && tituloB && exitoFalsoB === 0 && an2?.status === 200 && /"status":"ERROR"/.test(an2.cuerpo),
      `HTTP ${an2?.status} ${an2?.cuerpo}`);
    await b.close();

    // 5. Cierre de caja
    await a.goto(BASE + '#/cierre');
    const ca = await a.waitForResponse((r) => r.url().includes('/reportes/cierre-actual/'), { timeout: 15000 }).then((r) => r.text()).catch(() => '');
    await a.getByRole('button', { name: /Cierre Resumido/ }).click();
    await a.getByRole('button', { name: /Sí, Cerrar Caja/ }).click();
    const pideSaldo = await a.getByText('Saldo real en caja').waitFor({ timeout: 4000 }).then(() => true, () => false);
    if (cliente === 'c1') {
      ok('cierre C1: cierre-actual no trae saldoesperadoencaja -> pide el saldo contado', pideSaldo && !/saldoesperadoencaja/i.test(ca), `cierre-actual: ${ca.slice(0, 120)}`);
      await a.getByRole('button', { name: /Cerrar caja con este saldo/ }).click();
      const valida = await toast(a, 'Escribe el saldo contado');
      ok('cierre C1: no acepta el saldo vacio', valida);
      await a.locator('input.swal2-input').fill('150');
      await a.getByRole('button', { name: /Cerrar caja con este saldo/ }).click();
    } else {
      ok('cierre C2: no pide saldo (sin cambios)', !pideSaldo);
    }
    const cerrada = await toast(a, 'Caja Cerrada');
    const cc = ultima('POST', '/caja/cerrar');
    const enviado = JSON.parse(cc?.envio || '{}');
    const esperado = cliente === 'c1' ? 150 : 0;
    ok(`cierre: envia saldoFinalReal=${esperado}`, cerrada && cc?.status === 200 && enviado.saldoFinalReal === esperado && /"status":"OK"/.test(cc.cuerpo),
      `envio ${cc?.envio} -> ${cc?.status} ${cc?.cuerpo}`);
    await a.waitForURL(/#\/login/, { timeout: 15000 });
    ok('tras el cierre vuelve al login', /#\/login/.test(a.url()));

    // 6. Historial despues del cierre
    await login(a);
    const est = ultima('GET', '/caja/estado/');
    await a.goto(BASE + '#/historial');
    const fila = a.locator('tr', { hasText: OPERACION });
    await fila.waitFor({ timeout: 15000 });
    const texto = (await fila.innerText()).replace(/\s+/g, ' ');
    ok('historial tras el cierre: venta ANULADA y caja CERRADA', /ANULADO/.test(texto) && /CERRADO/.test(est?.cuerpo || ''), `caja: ${est?.cuerpo}; fila: ${texto.slice(0, 90)}`);
  } catch (e) {
    ok('flujo sin excepciones', false, e.message.split('\n')[0]);
    await a.screenshot({ path: `fallo-${cliente}.png`, fullPage: true }).catch(() => {});
  }

  ok('sin errores de JavaScript en la pagina', erroresPagina.length === 0, erroresPagina.join(' | '));
  const rutasMal = llamadas.filter((x) => !x.ruta.startsWith(`/${cliente}/api/`));
  ok(`todas las llamadas van a /${cliente}/api (${llamadas.length} llamadas)`, rutasMal.length === 0, rutasMal.map((x) => x.ruta).join(', '));
  await navegador.close();
  const fallos = resultados.filter((r) => !r.ok).length;
  console.log(`== [${cliente}] ${resultados.length - fallos}/${resultados.length} comprobaciones OK`);
  process.exit(fallos ? 1 : 0);
})();
