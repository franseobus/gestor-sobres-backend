package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.util.function.Supplier;

import org.springframework.stereotype.Component;

import com.example.demo.gasto.GastoRecurrente;
import com.example.demo.gasto.GastoRepository;
import com.example.demo.sobre.Sobre;

@Component
public class ValidadorPresupuestoSobre {

    private final GastoRepository gastoRepository;

    public ValidadorPresupuestoSobre(GastoRepository gastoRepository) {
        this.gastoRepository = gastoRepository;
    }

    public void validarPresupuestoMensual(
            Long usuarioId, Long sobreId, BigDecimal presupuestoMensual) {

        BigDecimal totalGastos = sumarGastosActivos(usuarioId, sobreId, null);
        validarCobertura(presupuestoMensual, totalGastos,
                () -> "Los gastos periódicos activos del sobre suman "
                        + totalGastos
                        + " €, por lo que no puedes establecer un presupuesto mensual inferior a esa cantidad.");
    }

    public void validarGastoRecurrente(
            Long usuarioId, Sobre sobre, Long gastoIdExcluir, BigDecimal importeNuevo) {

        if (!sobre.isActivo()) {
            throw new IllegalArgumentException(
                    "No se pueden asociar gastos periódicos a un sobre desactivado");
        }

        BigDecimal presupuestoMensual = sobre.getPresupuestoMensual();
        BigDecimal totalGastos = sumarGastosActivos(usuarioId, sobre.getId(), gastoIdExcluir)
                .add(importeNuevo);

        validarCobertura(presupuestoMensual, totalGastos,
                () -> "Los gastos periódicos activos del sobre sumarían "
                        + totalGastos
                        + " €, superando su presupuesto mensual de "
                        + presupuestoMensual
                        + " €");
    }

    private BigDecimal sumarGastosActivos(Long usuarioId, Long sobreId, Long gastoIdExcluir) {
        return gastoRepository
                .findAllByUsuario_IdAndSobre_IdAndActivoTrueOrderByFechaCreacionAsc(usuarioId, sobreId)
                .stream()
                .filter(gasto -> !gasto.getId().equals(gastoIdExcluir))
                .map(GastoRecurrente::getImporte)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static void validarCobertura(
            BigDecimal presupuestoMensual, BigDecimal totalGastos, Supplier<String> mensaje) {

        if (totalGastos.compareTo(presupuestoMensual) > 0) {
            throw new IllegalArgumentException(mensaje.get());
        }
    }
}
