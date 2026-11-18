
package com.example.demo.ingreso;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

import com.example.demo.movimiento.Movimiento;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(
    name = "ingresos_recurrentes_ejecuciones",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_ingreso_ejecucion_periodo",
            columnNames = {"ingreso_recurrente_id", "periodo"}
        )
    },
    indexes = {
        @Index(
            name = "idx_ingreso_ejecucion_estado_fecha",
            columnList = "estado, fecha_programada"
        )
    }
)
public class IngresoRecurrenteEjecucion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "ingreso_recurrente_id", nullable = false)
    private IngresoRecurrente ingresoRecurrente;

    @Column(name = "periodo", nullable = false)
    private LocalDate periodo;

    @Column(name = "fecha_programada", nullable = false)
    private LocalDate fechaProgramada;

    @Column(name = "nombre", length = 100)
    private String nombre;

    @Column(name = "importe", precision = 12, scale = 2)
    private BigDecimal importe;

    @Enumerated(EnumType.STRING)
    @Column(name = "estado", nullable = false, length = 20)
    private EstadoIngresoRecurrenteEjecucion estado =
            EstadoIngresoRecurrenteEjecucion.PENDIENTE;

    @Column(name = "numero_intentos", nullable = false)
    private Integer numeroIntentos = 0;

    @Column(name = "fecha_ultimo_intento")
    private LocalDateTime fechaUltimoIntento;

    @Column(name = "fecha_ejecucion")
    private LocalDateTime fechaEjecucion;

    @Column(name = "ultimo_error", length = 500)
    private String ultimoError;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "movimiento_id", unique = true)
    private Movimiento movimiento;

    public Long getId() {
        return id;
    }

    public IngresoRecurrente getIngresoRecurrente() {
        return ingresoRecurrente;
    }

    public void setIngresoRecurrente(IngresoRecurrente ingresoRecurrente) {
        this.ingresoRecurrente = ingresoRecurrente;
    }

    public LocalDate getPeriodo() {
        return periodo;
    }

    public void setPeriodo(LocalDate periodo) {
        this.periodo = periodo;
    }

    public LocalDate getFechaProgramada() {
        return fechaProgramada;
    }

    public void setFechaProgramada(LocalDate fechaProgramada) {
        this.fechaProgramada = fechaProgramada;
    }

    public String getNombre() {
        return nombre;
    }

    public void setNombre(String nombre) {
        this.nombre = nombre;
    }

    public BigDecimal getImporte() {
        return importe;
    }

    public void setImporte(BigDecimal importe) {
        this.importe = importe;
    }

    public EstadoIngresoRecurrenteEjecucion getEstado() {
        return estado;
    }

    public void setEstado(EstadoIngresoRecurrenteEjecucion estado) {
        this.estado = estado;
    }

    public Integer getNumeroIntentos() {
        return numeroIntentos;
    }

    public void setNumeroIntentos(Integer numeroIntentos) {
        this.numeroIntentos = numeroIntentos;
    }

    public LocalDateTime getFechaUltimoIntento() {
        return fechaUltimoIntento;
    }

    public void setFechaUltimoIntento(LocalDateTime fechaUltimoIntento) {
        this.fechaUltimoIntento = fechaUltimoIntento;
    }

    public LocalDateTime getFechaEjecucion() {
        return fechaEjecucion;
    }

    public void setFechaEjecucion(LocalDateTime fechaEjecucion) {
        this.fechaEjecucion = fechaEjecucion;
    }

    public String getUltimoError() {
        return ultimoError;
    }

    public void setUltimoError(String ultimoError) {
        this.ultimoError = ultimoError;
    }

    public Movimiento getMovimiento() {
        return movimiento;
    }

    public void setMovimiento(Movimiento movimiento) {
        this.movimiento = movimiento;
    }
}
