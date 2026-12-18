package com.rojas.fastcash.contrato;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.regex.Pattern;

/** Cliente HTTP minimo que registra status, Content-Type, cabecera CORS y cuerpo normalizado. */
final class ClienteHttp {

    static final ObjectMapper JSON = new ObjectMapper();

    // Fechas y horas que cambian en cada ejecucion: se sustituyen por marcadores.
    // ISO (Java/JSON) o el formato de las funciones reales de reportes: TO_CHAR(..., 'DD/MM/YYYY HH24:MI').
    private static final Pattern FECHA_HORA = Pattern.compile(
            "^\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?([+-]\\d{2}:?\\d{2}|Z)?$"
            + "|^\\d{2}/\\d{2}/\\d{4} \\d{2}:\\d{2}$");
    private static final Pattern FECHA = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final String baseUrl;

    ClienteHttp(String baseUrl) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    }

    /** Ejecuta la peticion y devuelve {status, contentType, cors, cuerpo} con el cuerpo normalizado. */
    ObjectNode enviar(String metodo, String ruta, String cuerpo, String token, Map<String, String> cabeceras) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + ruta)).timeout(Duration.ofSeconds(60));
            if (token != null) {
                b.header("Authorization", "Bearer " + token);
            }
            cabeceras.forEach(b::header);
            if (cuerpo != null) {
                b.header("Content-Type", "application/json");
                b.method(metodo, HttpRequest.BodyPublishers.ofString(cuerpo));
            } else {
                b.method(metodo, HttpRequest.BodyPublishers.noBody());
            }
            HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());

            ObjectNode salida = JsonNodeFactory.instance.objectNode();
            salida.put("status", r.statusCode());
            salida.put("contentType", r.headers().firstValue("Content-Type").map(v -> v.split(";")[0].trim()).orElse(null));
            salida.put("cors", r.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
            salida.set("cuerpo", normalizar(leerCuerpo(r.body())));
            return salida;
        } catch (Exception e) {
            throw new IllegalStateException("Fallo HTTP " + metodo + " " + baseUrl + ruta + ": " + e.getMessage(), e);
        }
    }

    private static JsonNode leerCuerpo(String texto) {
        if (texto == null || texto.isEmpty()) {
            return JsonNodeFactory.instance.nullNode();
        }
        try {
            return JSON.readTree(texto);
        } catch (Exception noEsJson) {
            return JsonNodeFactory.instance.textNode(texto);
        }
    }

    static JsonNode normalizar(JsonNode nodo) {
        if (nodo.isObject()) {
            // Claves en orden alfabetico: los originales usan Map.of, cuyo orden cambia en cada arranque
            // de la JVM. El orden no es parte del contrato JSON; asi las referencias son reproducibles.
            ObjectNode copia = JsonNodeFactory.instance.objectNode();
            java.util.List<String> claves = new java.util.ArrayList<>();
            nodo.fieldNames().forEachRemaining(claves::add);
            java.util.Collections.sort(claves);
            claves.forEach(k -> copia.set(k, normalizar(nodo.get(k))));
            return copia;
        }
        if (nodo.isArray()) {
            var copia = JsonNodeFactory.instance.arrayNode();
            nodo.forEach(n -> copia.add(normalizar(n)));
            return copia;
        }
        if (nodo.isTextual()) {
            String t = nodo.asText();
            if (FECHA_HORA.matcher(t).matches()) {
                return JsonNodeFactory.instance.textNode("<FECHA_HORA>");
            }
            if (FECHA.matcher(t).matches()) {
                return JsonNodeFactory.instance.textNode("<FECHA>");
            }
        }
        return nodo;
    }
}
