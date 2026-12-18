package com.rojas.fastcash.contrato;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pruebas de contrato de caja negra contra una app YA ARRANCADA.
 *
 * Propiedades (-D):
 *   contrato.objetivos  lista "nombre=cliente@baseUrl" separada por ';'
 *                       ej: "unificada-c1=c1@http://127.0.0.1:8090/c1;unificada-c2=c2@http://127.0.0.1:8090/c2"
 *   contrato.modo       grabar   -> escribe tests/contratos/referencia-<cliente>.json
 *                       comparar -> compara con esa referencia (por defecto)
 *   contrato.bd.url / contrato.bd.usuario / contrato.bd.clave  BD LOCAL (se reinicia antes de cada objetivo)
 *
 * Solo se ejecuta si se pasa contrato.objetivos (no corre en el build normal).
 */
@EnabledIfSystemProperty(named = "contrato.objetivos", matches = ".+")
class ContratoHttpTest {

    private static final Path CARPETA_REFERENCIAS = Path.of("tests", "contratos");
    private static final Path CARPETA_SALIDA = Path.of("target", "contratos");

    @Test
    void contratoDeLos26Endpoints() throws Exception {
        String modo = System.getProperty("contrato.modo", "comparar");
        BdLocal bd = BdLocal.desdePropiedades();
        List<String> fallos = new ArrayList<>();
        Files.createDirectories(CARPETA_SALIDA);

        for (String objetivo : System.getProperty("contrato.objetivos").split(";")) {
            String nombre = objetivo.substring(0, objetivo.indexOf('='));
            String cliente = objetivo.substring(objetivo.indexOf('=') + 1, objetivo.indexOf('@'));
            String baseUrl = objetivo.substring(objetivo.indexOf('@') + 1);

            bd.reiniciarDatos();
            ObjectNode resultado = ejecutar(cliente, baseUrl);
            String texto = ClienteHttp.JSON.writer(SerializationFeature.INDENT_OUTPUT).writeValueAsString(resultado);
            Files.writeString(CARPETA_SALIDA.resolve(nombre + ".json"), texto + "\n");

            Path referencia = CARPETA_REFERENCIAS.resolve("referencia-" + cliente + ".json");
            if (modo.equals("grabar")) {
                Files.createDirectories(CARPETA_REFERENCIAS);
                Files.writeString(referencia, texto + "\n");
                System.out.printf("[CONTRATO] %-24s %s -> GRABADA %s (%d pasos)%n",
                        nombre, baseUrl, referencia, resultado.get("pasos").size());
            } else {
                List<String> difs = comparar((ObjectNode) ClienteHttp.JSON.readTree(Files.readString(referencia)), resultado);
                int total = resultado.get("pasos").size();
                System.out.printf("[CONTRATO] %-24s %s vs %s -> %d/%d pasos iguales %s%n",
                        nombre, baseUrl, referencia.getFileName(), total - difs.size(), total,
                        difs.isEmpty() ? "OK" : "FALLA");
                difs.forEach(d -> System.out.println("    DIFERENCIA " + d));
                difs.forEach(d -> fallos.add(nombre + ": " + d));
            }
        }
        assertTrue(fallos.isEmpty(), "Diferencias de contrato:\n" + String.join("\n", fallos));
    }

    private ObjectNode ejecutar(String cliente, String baseUrl) {
        ClienteHttp http = new ClienteHttp(baseUrl);
        String hoy = LocalDate.now(ZoneId.of("America/Lima")).toString();
        String token = null;

        ObjectNode salida = JsonNodeFactory.instance.objectNode();
        salida.put("cliente", cliente);
        ArrayNode pasos = salida.putArray("pasos");
        Set<String> cubiertos = new TreeSet<>();

        for (EscenarioContrato.Paso paso : EscenarioContrato.pasos(cliente)) {
            String tokenUsado = switch (paso.token()) {
                case NINGUNO -> null;
                case INVALIDO -> "token-invalido";
                case VALIDO -> token;
            };
            ObjectNode respuesta = http.enviar(paso.metodo(), paso.ruta().replace("{hoy}", hoy), paso.cuerpo(),
                    tokenUsado, paso.cabeceras());
            if (paso.id().equals("S01")) {
                token = respuesta.path("cuerpo").path("Token").asText(null);
                if (token == null) {
                    throw new IllegalStateException("El login S01 no devolvio Token en " + baseUrl + ": " + respuesta);
                }
            }
            cubiertos.add(paso.endpoint());

            ObjectNode n = pasos.addObject();
            n.put("id", paso.id());
            n.put("endpoint", paso.endpoint());
            n.put("descripcion", paso.descripcion());
            ObjectNode peticion = n.putObject("peticion");
            peticion.put("metodo", paso.metodo());
            peticion.put("ruta", paso.ruta());
            peticion.put("token", paso.token().name());
            if (paso.cuerpo() != null) {
                peticion.set("cuerpo", leer(paso.cuerpo()));
            }
            n.set("respuesta", respuesta);
        }

        Set<String> faltan = new TreeSet<>(EscenarioContrato.ENDPOINTS);
        faltan.removeAll(cubiertos);
        if (!faltan.isEmpty()) {
            throw new IllegalStateException("El recorrido no cubre estos endpoints: " + faltan);
        }
        return salida;
    }

    private static List<String> comparar(ObjectNode esperado, ObjectNode obtenido) {
        List<String> difs = new ArrayList<>();
        Iterator<JsonNode> e = esperado.get("pasos").elements();
        Iterator<JsonNode> o = obtenido.get("pasos").elements();
        while (e.hasNext() && o.hasNext()) {
            JsonNode pe = e.next();
            JsonNode po = o.next();
            if (!pe.get("respuesta").equals(po.get("respuesta"))) {
                difs.add(pe.get("id").asText() + " " + pe.get("endpoint").asText() + " (" + pe.get("descripcion").asText()
                        + ")\n        esperado: " + pe.get("respuesta") + "\n        obtenido: " + po.get("respuesta"));
            }
        }
        if (e.hasNext() || o.hasNext()) {
            difs.add("numero de pasos distinto");
        }
        return difs;
    }

    private static JsonNode leer(String json) {
        try {
            return ClienteHttp.JSON.readTree(json);
        } catch (Exception ex) {
            return JsonNodeFactory.instance.textNode(json);
        }
    }
}
