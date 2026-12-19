// =====================================================================
//  Worker de Cloudflare en https://api.<tu-dominio>: elige servidor.
//  Guia: docs/NEON_CLOUDFLARE.md
//
//  1. Cada peticion va primero al servidor propio (PRIMARIO, por el tunel).
//  2. Si el servidor propio no responde, la reenvia al respaldo en Render
//     (RESPALDO). Los dos usan la MISMA base (Neon), asi que da igual cual
//     atienda: no hay datos que sincronizar ni que juntar despues.
//  3. Cada 5 minutos (cron) revisa el servidor propio; si esta caido,
//     despierta el respaldo, que en el plan gratuito tarda ~1 min en arrancar.
//
//  Escrituras (POST/PUT/DELETE): solo se repiten en el respaldo si es seguro
//  que el servidor propio no las proceso (o casi seguro: ver ESCRITURA_*).
//  Ademas, la BD protege los casos que importan: una venta con el mismo
//  N° de operacion se rechaza (FRAUDE DETECTADO), abrir una caja ya abierta,
//  cerrar una cerrada o anular dos veces devuelven error.
// =====================================================================

/** La peticion NO llego al servidor propio (tunel caido, origen inalcanzable). */
const NO_LLEGO = new Set([521, 522, 523, 530]);
/** Caddy o cloudflared sin backend detras: casi seguro que tampoco llego. */
const SIN_BACKEND = new Set([502, 503]);
/** El servidor tardo demasiado: puede que SI la este procesando. Solo se repiten lecturas. */
const TARDO = new Set([504, 520, 524]);

const LECTURAS = new Set(['GET', 'HEAD', 'OPTIONS']);
/** Espera maxima del servidor propio en lecturas antes de probar el respaldo. */
const ESPERA_LECTURA_MS = 10_000;

/** ¿Hay que reenviar al respaldo esta respuesta del servidor propio? */
export function irAlRespaldo(status, esLectura) {
  if (NO_LLEGO.has(status) || SIN_BACKEND.has(status)) return true;
  return esLectura && TARDO.has(status);
}

/** Misma ruta y query, en otro servidor: /c1/api/... sigue siendo /c1/api/... */
export function destino(base, url) {
  return new URL(url.pathname + url.search, new URL(base).origin);
}

async function enviar(base, url, request, cuerpo, esperaMs) {
  const opciones = {
    method: request.method,
    headers: request.headers,
    body: cuerpo,
    redirect: 'manual',
  };
  if (esperaMs > 0) opciones.signal = AbortSignal.timeout(esperaMs);
  return fetch(destino(base, url), opciones);
}

function marcar(respuesta, servidor) {
  const r = new Response(respuesta.body, respuesta);
  r.headers.set('X-FastCash-Servidor', servidor);
  return r;
}

function error(status, mensaje, request) {
  const headers = { 'Content-Type': 'application/json; charset=utf-8', 'X-FastCash-Servidor': 'ninguno' };
  // Sin CORS el navegador esconde el mensaje; se devuelve al mismo origen que pregunto.
  const origen = request.headers.get('Origin');
  if (origen) {
    headers['Access-Control-Allow-Origin'] = origen;
    headers['Access-Control-Allow-Credentials'] = 'true';
    headers['Vary'] = 'Origin';
  }
  return new Response(JSON.stringify({ error: mensaje }), { status, headers });
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    const esLectura = LECTURAS.has(request.method);
    // El cuerpo se lee una vez para poder enviarlo a los dos servidores.
    const cuerpo = esLectura ? undefined : await request.arrayBuffer();

    try {
      const r = await enviar(env.PRIMARIO, url, request, cuerpo, esLectura ? ESPERA_LECTURA_MS : 0);
      if (!env.RESPALDO || !irAlRespaldo(r.status, esLectura)) return marcar(r, 'primario');
    } catch (e) {
      // Fallo de red sin respuesta: en una escritura no se sabe si llego, no se repite.
      if (!esLectura || !env.RESPALDO) {
        return error(502, 'El servidor no respondio. Revise si la operacion se registro y vuelva a intentar.', request);
      }
    }

    try {
      return marcar(await enviar(env.RESPALDO, url, request, cuerpo, 0), 'respaldo');
    } catch (e) {
      return error(503, 'Servidor principal y de respaldo no disponibles. Intente en un minuto.', request);
    }
  },

  async scheduled(evento, env, ctx) {
    if (!env.RESPALDO) return;
    const headers = { Authorization: `Bearer ${env.FASTCASH_API_TOKEN}` };
    let primarioVivo = false;
    try {
      const r = await fetch(destino(env.PRIMARIO, new URL('https://x/c1/actuator/health')),
        { headers, signal: AbortSignal.timeout(10_000) });
      primarioVivo = r.ok;
    } catch (e) {
      primarioVivo = false;
    }
    if (!primarioVivo) {
      // Despierta el respaldo (o lo mantiene despierto mientras dure la caida).
      ctx.waitUntil(fetch(destino(env.RESPALDO, new URL('https://x/c1/actuator/health')), { headers })
        .catch(() => {}));
    }
  },
};
