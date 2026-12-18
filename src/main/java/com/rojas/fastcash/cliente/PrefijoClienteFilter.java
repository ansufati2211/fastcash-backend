package com.rojas.fastcash.cliente;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Elige el cliente por el prefijo de la ruta y lo quita antes de llegar a
 * seguridad y controladores:  /c2/api/caja/abrir  ->  cliente c2, ruta /api/caja/abrir.
 * Sin prefijo reconocido se usa el cliente por defecto (c1) y la ruta no cambia.
 * Va primero en la cadena de filtros, antes de Spring Security.
 */
public class PrefijoClienteFilter extends OncePerRequestFilter {

    private final List<String> clientes;
    private final String clientePorDefecto;

    public PrefijoClienteFilter(List<String> clientes, String clientePorDefecto) {
        this.clientes = List.copyOf(clientes);
        this.clientePorDefecto = clientePorDefecto;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request, @NonNull HttpServletResponse response,
                                    @NonNull FilterChain chain) throws ServletException, IOException {
        String ruta = request.getRequestURI().substring(request.getContextPath().length());
        String cliente = clientePorDefecto;
        HttpServletRequest destino = request;

        for (String id : clientes) {
            String prefijo = "/" + id;
            if (ruta.equals(prefijo) || ruta.startsWith(prefijo + "/")) {
                cliente = id;
                destino = new SinPrefijo(request, prefijo);
                break;
            }
        }

        ClienteContexto.fijar(cliente);
        try {
            chain.doFilter(destino, response);
        } finally {
            ClienteContexto.limpiar();
        }
    }

    /** La misma peticion, vista como si hubiera llegado sin el prefijo del cliente. */
    static final class SinPrefijo extends HttpServletRequestWrapper {
        private final String uri;
        private final String servletPath;

        SinPrefijo(HttpServletRequest original, String prefijo) {
            super(original);
            String contexto = original.getContextPath();
            String resto = original.getRequestURI().substring(contexto.length() + prefijo.length());
            this.uri = contexto + (resto.isEmpty() ? "/" : resto);
            String sp = original.getServletPath();
            String spResto = sp.startsWith(prefijo) ? sp.substring(prefijo.length()) : sp;
            this.servletPath = spResto.isEmpty() ? "/" : spResto;
        }

        @Override
        public String getRequestURI() {
            return uri;
        }

        @Override
        public String getServletPath() {
            return servletPath;
        }

        @Override
        public StringBuffer getRequestURL() {
            StringBuffer url = new StringBuffer();
            url.append(getScheme()).append("://").append(getServerName());
            int puerto = getServerPort();
            if (puerto > 0 && !(("http".equals(getScheme()) && puerto == 80) || ("https".equals(getScheme()) && puerto == 443))) {
                url.append(':').append(puerto);
            }
            return url.append(uri);
        }
    }
}
