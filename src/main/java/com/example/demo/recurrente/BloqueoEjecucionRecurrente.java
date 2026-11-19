package com.example.demo.recurrente;

import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionRepository;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionRepository;
import com.example.demo.usuario.BloqueoFinancieroUsuario;

import jakarta.persistence.EntityManager;

@Service
@Transactional(propagation = Propagation.MANDATORY)
public class BloqueoEjecucionRecurrente {
    private final GastoRecurrenteEjecucionRepository gastos;
    private final IngresoRecurrenteEjecucionRepository ingresos;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final EntityManager entityManager;

    public BloqueoEjecucionRecurrente(GastoRecurrenteEjecucionRepository gastos,
            IngresoRecurrenteEjecucionRepository ingresos, BloqueoFinancieroUsuario bloqueoFinanciero,
            EntityManager entityManager) {
        this.gastos = gastos;
        this.ingresos = ingresos;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.entityManager = entityManager;
    }

    public Optional<GastoRecurrenteEjecucion> bloquearGasto(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return gastos.buscarUsuarioId(id).flatMap(usuario -> {
            bloqueoFinanciero.bloquear(usuario);
            var ejecucion = gastos.buscarPorIdConBloqueo(id);
            ejecucion.ifPresent(gasto -> {
                entityManager.refresh(gasto);
                if (gasto.getSobre() != null) {
                    entityManager.refresh(gasto.getSobre());
                }
            });
            return ejecucion;
        });
    }

    public Optional<IngresoRecurrenteEjecucion> bloquearIngreso(Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return ingresos.buscarUsuarioId(id).flatMap(usuario -> {
            bloqueoFinanciero.bloquear(usuario);
            var ejecucion = ingresos.buscarPorIdConBloqueo(id);
            ejecucion.ifPresent(entityManager::refresh);
            return ejecucion;
        });
    }

    public boolean movimientoYaVinculado(Long id) {
        return gastos.existsByMovimiento_Id(id) || ingresos.existsByMovimiento_Id(id);
    }
}
