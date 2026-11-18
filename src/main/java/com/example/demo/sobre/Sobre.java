package com.example.demo.sobre;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.example.demo.usuario.Usuario;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "sobres")
public class Sobre {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    @Column(nullable = false, length = 100)
    private String nombre;

    @Column(length = 255)
    private String descripcion;

    @Column(length = 50)
    private String icono;

    @Column(length = 50)
    private String color;

    @Column(nullable = false)
    private boolean activo = true;

    @Column(name = "fecha_creacion", nullable = false)
    private LocalDateTime fechaCreacion;

    @Column(name = "presupuesto_mensual", nullable = false, precision = 12, scale = 2)
    private BigDecimal presupuestoMensual = BigDecimal.ZERO;

    @Column(nullable = false)
    private Integer prioridad = 2;

    @Column(name = "periodo_asignacion", length = 7)
    private String periodoAsignacion;

    @Column(name = "importe_asignado_periodo", nullable = false, precision = 12, scale = 2)
    private BigDecimal importeAsignadoPeriodo = BigDecimal.ZERO;

    public Sobre() {
    }

    public Long getId() {
        return id;
    }

    public Usuario getUsuario() {
        return usuario;
    }

    public void setUsuario(Usuario usuario) {
        this.usuario = usuario;
    }

    public String getNombre() {
        return nombre;
    }

    public void setNombre(String nombre) {
        this.nombre = nombre;
    }

    public String getDescripcion() {
        return descripcion;
    }

    public void setDescripcion(String descripcion) {
        this.descripcion = descripcion;
    }

    public String getIcono() {
        return icono;
    }

    public void setIcono(String icono) {
        this.icono = icono;
    }

    public String getColor() {
        return color;
    }

    public void setColor(String color) {
        this.color = color;
    }

    public boolean isActivo() {
        return activo;
    }

    public void setActivo(boolean activo) {
        this.activo = activo;
    }

    public LocalDateTime getFechaCreacion() {
        return fechaCreacion;
    }

    public void setFechaCreacion(LocalDateTime fechaCreacion) {
        this.fechaCreacion = fechaCreacion;
    }

    public BigDecimal getPresupuestoMensual() {
        return presupuestoMensual;
    }

    public void setPresupuestoMensual(BigDecimal presupuestoMensual) {
        this.presupuestoMensual = presupuestoMensual;
    }

    public Integer getPrioridad() {
        return prioridad;
    }

    public void setPrioridad(Integer prioridad) {
        this.prioridad = prioridad;
    }

    public String getPeriodoAsignacion() {
        return periodoAsignacion;
    }

    public void setPeriodoAsignacion(String periodoAsignacion) {
        this.periodoAsignacion = periodoAsignacion;
    }

    public BigDecimal getImporteAsignadoPeriodo() {
        return importeAsignadoPeriodo;
    }

    public void setImporteAsignadoPeriodo(BigDecimal importeAsignadoPeriodo) {
        this.importeAsignadoPeriodo = importeAsignadoPeriodo;
    }
}


