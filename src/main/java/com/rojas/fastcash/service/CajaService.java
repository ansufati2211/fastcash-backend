package com.rojas.fastcash.service;

import com.rojas.fastcash.cliente.ClienteActual;
import com.rojas.fastcash.cliente.ClienteContexto;
import com.rojas.fastcash.dto.AperturaCajaRequest;
import com.rojas.fastcash.dto.CierreCajaRequest;
import com.rojas.fastcash.entity.SesionCaja;
import com.rojas.fastcash.repository.SesionCajaRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

@Slf4j // Anotación para manejo profesional de Logs
@Service
public class CajaService {

    @Autowired private SesionCajaRepository sesionRepo;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ClienteActual clienteActual;

    public SesionCaja obtenerSesionActual(Integer usuarioID) {
        return sesionRepo.buscarSesionAbierta(usuarioID).orElse(null);
    }

    @Transactional
    public void abrirCaja(AperturaCajaRequest request) {
        Optional<SesionCaja> sesionActual = sesionRepo.buscarSesionAbierta(request.getUsuarioID());
        if (sesionActual.isPresent()) {
            throw new RuntimeException("⚠️ Ya tienes una caja ABIERTA. Debes cerrar la actual antes de abrir una nueva.");
        }

        // C1: sp_caja_abrir(usuario, saldo). C2: sp_caja_abrir(usuario), sin saldo (regla caja-con-saldo).
        boolean conSaldo = clienteActual.reglas().isCajaConSaldo();
        String sql = conSaldo ? "SELECT sp_caja_abrir(?, ?)" : "SELECT sp_caja_abrir(?)";
        BigDecimal saldo = request.getSaldoInicial() != null ? request.getSaldoInicial() : BigDecimal.ZERO;

        try {
            jdbcTemplate.execute(sql, (PreparedStatement ps) -> {
                ps.setInt(1, request.getUsuarioID());
                if (conSaldo) {
                    ps.setBigDecimal(2, saldo);
                }
                return ps.execute();
            });
        } catch (Exception e) {
            log.error("❌ Error al abrir caja: {}", e.getMessage(), e);
            String msg = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
            throw new RuntimeException("Error al abrir caja: " + msg);
        }
    }

    @Transactional
    public Map<String, Object> cerrarCaja(CierreCajaRequest request) {
        if (sesionRepo.buscarSesionAbierta(request.getUsuarioID()).isEmpty()) {
            throw new RuntimeException("⚠️ No tienes una caja abierta para cerrar.");
        }

        BigDecimal saldoFinal = request.getSaldoFinalReal() != null ? request.getSaldoFinalReal() : BigDecimal.ZERO;

        try {
            if (clienteActual.reglas().isCajaConSaldo()) {
                return jdbcTemplate.queryForMap("SELECT * FROM sp_caja_cerrar(?::integer, ?::numeric)",
                        request.getUsuarioID(), saldoFinal);
            }
            return jdbcTemplate.queryForMap("SELECT * FROM sp_caja_cerrar(?::integer)", request.getUsuarioID());
        } catch (Exception e) {
            log.error("❌ Error Cierre Caja para usuario {}: {}", request.getUsuarioID(), e.getMessage(), e);
            throw new RuntimeException("Error al cerrar caja: " + e.getMessage());
        }
    }

    // =========================================================================
    // LÓGICA DE CIERRE AUTOMÁTICO
    // =========================================================================

    @Scheduled(cron = "0 0 0 * * ?", zone = "America/Lima")
    public void cierreProgramadoMedianoche() {
        ejecutarLimpiezaCajas("Medianoche");
    }

    @EventListener(ApplicationReadyEvent.class)
    public void cierreAlIniciarSistema() {
        ejecutarLimpiezaCajas("InicioSistema");
    }

    // Se ejecuta una vez por cliente, cada uno en su propio esquema; un fallo en uno no frena a los demas.
    private void ejecutarLimpiezaCajas(String origen) {
        for (String cliente : clienteActual.todos()) {
            ClienteContexto.ejecutarComo(cliente, () -> {
                try {
                    jdbcTemplate.execute("SELECT * FROM sp_caja_cierreautomatico()");
                    log.info("✅ [AUTO-CIERRE] Limpieza completada (Cliente: {}, Origen: {}).", cliente, origen);
                } catch (Exception e) {
                    log.error("❌ [AUTO-CIERRE] Error ejecutando limpieza (Cliente: {}, Origen: {}): {}",
                            cliente, origen, e.getMessage(), e);
                }
            });
        }
    }
}
