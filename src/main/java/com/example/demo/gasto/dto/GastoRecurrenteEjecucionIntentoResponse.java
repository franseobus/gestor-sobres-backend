
package com.example.demo.gasto.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.example.demo.gasto.ResultadoGastoRecurrenteIntento;

public record GastoRecurrenteEjecucionIntentoResponse(
        Long id,
        Long ejecucionId,
        LocalDate periodo,
        LocalDate fechaProgramada,
        String nombre,
        BigDecimal importe,
        LocalDateTime fechaIntento,
        ResultadoGastoRecurrenteIntento resultado,
        String error) {
}
