
package com.example.demo.ingreso;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "ingresos_recurrentes_ejecuciones_intentos")
public class IngresoRecurrenteEjecucionIntento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ejecucion_id", nullable = false)
    private IngresoRecurrenteEjecucion ejecucion;

    @Column(name = "fecha_intento", nullable = false)
    private LocalDateTime fechaIntento;

    @Enumerated(EnumType.STRING)
    @Column(name = "resultado", nullable = false, length = 20)
    private ResultadoIngresoRecurrenteIntento resultado;

    @Column(name = "error", length = 500)
    private String error;

    public Long getId() {
        return id;
    }

    public IngresoRecurrenteEjecucion getEjecucion() {
        return ejecucion;
    }

    public void setEjecucion(IngresoRecurrenteEjecucion ejecucion) {
        this.ejecucion = ejecucion;
    }

    public LocalDateTime getFechaIntento() {
        return fechaIntento;
    }

    public void setFechaIntento(LocalDateTime fechaIntento) {
        this.fechaIntento = fechaIntento;
    }

    public ResultadoIngresoRecurrenteIntento getResultado() {
        return resultado;
    }

    public void setResultado(ResultadoIngresoRecurrenteIntento resultado) {
        this.resultado = resultado;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }
}
