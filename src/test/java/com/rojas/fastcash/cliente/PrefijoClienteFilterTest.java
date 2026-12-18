package com.rojas.fastcash.cliente;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PrefijoClienteFilterTest {

    private final PrefijoClienteFilter filtro = new PrefijoClienteFilter(List.of("c1", "c2"), "c1");

    private record Visto(String cliente, String uri, String servletPath, String url) { }

    private Visto pasar(String uri) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", uri);
        req.setServletPath(uri);
        AtomicReference<Visto> visto = new AtomicReference<>();
        filtro.doFilter(req, new MockHttpServletResponse(), (r, s) -> {
            HttpServletRequest h = (HttpServletRequest) r;
            visto.set(new Visto(ClienteContexto.actual(), h.getRequestURI(), h.getServletPath(), h.getRequestURL().toString()));
        });
        assertNull(ClienteContexto.actual(), "el cliente debe limpiarse al terminar la peticion");
        return visto.get();
    }

    @Test
    void prefijoC2FijaClienteYQuitaPrefijo() throws Exception {
        Visto v = pasar("/c2/api/caja/abrir");
        assertEquals("c2", v.cliente());
        assertEquals("/api/caja/abrir", v.uri());
        assertEquals("/api/caja/abrir", v.servletPath());
        assertEquals("http://localhost/api/caja/abrir", v.url());
    }

    @Test
    void prefijoC1FijaClienteYQuitaPrefijo() throws Exception {
        Visto v = pasar("/c1/api/auth/login");
        assertEquals("c1", v.cliente());
        assertEquals("/api/auth/login", v.uri());
    }

    @Test
    void sinPrefijoUsaC1YNoTocaLaRuta() throws Exception {
        Visto v = pasar("/api/maestros/roles");
        assertEquals("c1", v.cliente());
        assertEquals("/api/maestros/roles", v.uri());
    }

    @Test
    void soloElPrefijoExacto() throws Exception {
        assertEquals("/", pasar("/c2").uri());
        assertEquals("c2", pasar("/c2").cliente());
        // "/c20/..." o "/c2x" no son el cliente c2: van al cliente por defecto sin cambiar la ruta
        Visto v = pasar("/c20/api/maestros/roles");
        assertEquals("c1", v.cliente());
        assertEquals("/c20/api/maestros/roles", v.uri());
        assertEquals("c1", pasar("/c2x").cliente());
        // el prefijo solo cuenta al inicio
        assertEquals("/api/c2/algo", pasar("/api/c2/algo").uri());
    }

    @Test
    void limpiaElClienteAunqueFalleLaPeticion() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/c2/api/x");
        assertThrows(IllegalStateException.class, () -> filtro.doFilter(req, new MockHttpServletResponse(),
                (r, s) -> { throw new IllegalStateException("fallo"); }));
        assertNull(ClienteContexto.actual());
    }
}
