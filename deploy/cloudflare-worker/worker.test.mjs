// Pruebas del Worker sin Cloudflare: fetch simulado. Ejecutar:  node --test deploy/cloudflare-worker/
import { test } from 'node:test';
import assert from 'node:assert/strict';
import worker, { irAlRespaldo, destino } from './worker.js';

const env = {
  PRIMARIO: 'https://origen.ejemplo.com',
  RESPALDO: 'https://respaldo.onrender.com',
  FASTCASH_API_TOKEN: 't',
};

/** Simula los dos servidores. primario/respaldo: status o funcion (req) => Response | throw. */
function simular({ primario, respaldo = 200 }) {
  const llamadas = [];
  globalThis.fetch = async (url, opciones = {}) => {
    const u = new URL(url);
    const cuerpo = opciones.body ? new TextDecoder().decode(opciones.body) : null;
    llamadas.push({ host: u.host, ruta: u.pathname + u.search, metodo: opciones.method, cuerpo });
    const regla = u.host === 'origen.ejemplo.com' ? primario : respaldo;
    if (typeof regla === 'function') return regla();
    return new Response(JSON.stringify({ de: u.host }), { status: regla });
  };
  return llamadas;
}

const peticion = (metodo, ruta, cuerpo) => new Request('https://api.ejemplo.com' + ruta, {
  method: metodo,
  headers: { Origin: 'https://jesus9rojas.github.io', Authorization: 'Bearer t' },
  body: cuerpo,
});

test('servidor propio vivo: responde el y el respaldo ni se toca', async () => {
  const ll = simular({ primario: 200 });
  const r = await worker.fetch(peticion('GET', '/c1/api/maestros/categorias?x=1'), env);
  assert.equal(r.status, 200);
  assert.equal(r.headers.get('X-FastCash-Servidor'), 'primario');
  assert.deepEqual(ll.map(l => l.host + l.ruta), ['origen.ejemplo.com/c1/api/maestros/categorias?x=1']);
});

test('tunel caido (530): una VENTA pasa al respaldo con el mismo cuerpo y ruta', async () => {
  const ll = simular({ primario: 530 });
  const venta = JSON.stringify({ usuarioID: 5, pagos: [{ FormaPago: 'YAPE', NumOperacion: '123' }] });
  const r = await worker.fetch(peticion('POST', '/c2/api/ventas/registrar', venta), env);
  assert.equal(r.status, 200);
  assert.equal(r.headers.get('X-FastCash-Servidor'), 'respaldo');
  assert.equal(ll[1].host, 'respaldo.onrender.com');
  assert.equal(ll[1].ruta, '/c2/api/ventas/registrar');
  assert.equal(ll[1].cuerpo, venta);
});

test('backend caido detras de Caddy (502): las escrituras tambien pasan al respaldo', async () => {
  simular({ primario: 502 });
  const r = await worker.fetch(peticion('POST', '/c1/api/caja/abrir', '{}'), env);
  assert.equal(r.headers.get('X-FastCash-Servidor'), 'respaldo');
});

test('servidor lento (504): la lectura va al respaldo, la escritura NO se repite', async () => {
  simular({ primario: 504 });
  const lectura = await worker.fetch(peticion('GET', '/c1/api/ventas/historial/1'), env);
  assert.equal(lectura.headers.get('X-FastCash-Servidor'), 'respaldo');

  const ll = simular({ primario: 504 });
  const escritura = await worker.fetch(peticion('POST', '/c1/api/ventas/registrar', '{}'), env);
  assert.equal(escritura.status, 504);
  assert.equal(escritura.headers.get('X-FastCash-Servidor'), 'primario');
  assert.equal(ll.length, 1);
});

test('errores del propio backend (400, 401, 403, 500) se devuelven tal cual', async () => {
  for (const status of [400, 401, 403, 404, 500]) {
    const ll = simular({ primario: status });
    const r = await worker.fetch(peticion('POST', '/c1/api/auth/login', '{}'), env);
    assert.equal(r.status, status);
    assert.equal(ll.length, 1, `status ${status} no debe ir al respaldo`);
  }
});

test('fallo de red: lectura al respaldo; escritura con error claro y sin repetir', async () => {
  const caido = () => { throw new TypeError('fetch failed'); };
  simular({ primario: caido });
  const lectura = await worker.fetch(peticion('GET', '/c1/api/maestros/turnos'), env);
  assert.equal(lectura.headers.get('X-FastCash-Servidor'), 'respaldo');

  const ll = simular({ primario: caido });
  const escritura = await worker.fetch(peticion('POST', '/c1/api/ventas/registrar', '{}'), env);
  assert.equal(escritura.status, 502);
  assert.equal(escritura.headers.get('Access-Control-Allow-Origin'), 'https://jesus9rojas.github.io');
  assert.equal(ll.length, 1);
});

test('los dos caidos: 503 con CORS para que el frontend vea el mensaje', async () => {
  simular({ primario: 530, respaldo: () => { throw new TypeError('fetch failed'); } });
  const r = await worker.fetch(peticion('GET', '/c1/api/maestros/turnos'), env);
  assert.equal(r.status, 503);
  assert.match((await r.json()).error, /no disponibles/);
  assert.equal(r.headers.get('Access-Control-Allow-Origin'), 'https://jesus9rojas.github.io');
});

test('sin RESPALDO configurado: se comporta como un proxy simple', async () => {
  const ll = simular({ primario: 530 });
  const r = await worker.fetch(peticion('GET', '/c1/api/maestros/turnos'), { ...env, RESPALDO: '' });
  assert.equal(r.status, 530);
  assert.equal(ll.length, 1);
});

test('cron: despierta el respaldo solo si el servidor propio esta caido', async () => {
  for (const [primario, esperadas] of [[200, 1], [530, 2]]) {
    const ll = simular({ primario });
    const pendientes = [];
    await worker.scheduled({}, env, { waitUntil: p => pendientes.push(p) });
    await Promise.all(pendientes);
    assert.equal(ll.length, esperadas);
    if (esperadas === 2) assert.equal(ll[1].host + ll[1].ruta, 'respaldo.onrender.com/c1/actuator/health');
  }
});

test('irAlRespaldo y destino', () => {
  assert.equal(irAlRespaldo(530, false), true);
  assert.equal(irAlRespaldo(524, false), false);
  assert.equal(irAlRespaldo(524, true), true);
  assert.equal(irAlRespaldo(200, true), false);
  assert.equal(destino('https://r.onrender.com/', new URL('https://api.x/c2/api/a?b=1')).href,
    'https://r.onrender.com/c2/api/a?b=1');
});
