package com.example.demo.presupuesto.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public interface MovimientoHistorialProyeccion {

  Long getId();

  String getOrigen();

  Long getOperacionId();

  String getTipo();

  String getConcepto();

  BigDecimal getImporte();

  LocalDate getFecha();
}
