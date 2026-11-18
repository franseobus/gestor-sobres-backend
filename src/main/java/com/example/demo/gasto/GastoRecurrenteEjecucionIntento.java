
package com.example.demo.gasto;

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
@Table(name = "gastos_recurrentes_ejecuciones_intentos")
public class GastoRecurrenteEjecucionIntento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ejecucion_id", nullable = false)
    private GastoRecurrenteEjecucion ejecucion;

    @Column(name = "fecha_intento", nullable = false)
    private LocalDateTime fechaIntento;

    @Enumerated(EnumType.STRING)
    @Column(name = "resultado", nullable = false, length = 20)
    private ResultadoGastoRecurrenteIntento resultado;

    @Column(name = "error", length = 500)
    private String error;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public GastoRecurrenteEjecucion getEjecucion() {
        return ejecucion;
    }

    public void setEjecucion(GastoRecurrenteEjecucion ejecucion) {
        this.ejecucion = ejecucion;
    }

    public LocalDateTime getFechaIntento() {
        return fechaIntento;
    }

    public void setFechaIntento(LocalDateTime fechaIntento) {
        this.fechaIntento = fechaIntento;
    }

    public ResultadoGastoRecurrenteIntento getResultado() {
        return resultado;
    }

    public void setResultado(ResultadoGastoRecurrenteIntento resultado) {
        this.resultado = resultado;
    }

    public String getError() {
        return error;
    }

    public void setError(String error) {
        this.error = error;
    }
}
