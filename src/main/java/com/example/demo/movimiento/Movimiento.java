package com.example.demo.movimiento;

import java.time.Instant;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;

import com.example.demo.gasto.GastoRecurrente;
import com.example.demo.ingreso.IngresoRecurrente;
import com.example.demo.sobre.Sobre;
import com.example.demo.usuario.Usuario;

@Entity
@Table(name = "movimientos")
public class Movimiento {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "usuario_id", nullable = false)
  private Usuario usuario;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "sobre_id")
  private Sobre sobre;

  @Enumerated(EnumType.STRING)
  @Column(name = "tipo", nullable = false, length = 20)
  private TipoMovimiento tipo;

  @Column(name = "importe", nullable = false, precision = 12, scale = 2)
  private BigDecimal importe;

  @Column(name = "concepto", nullable = false, length = 255)
  private String concepto;

  @Column(name = "fecha", nullable = false)
  private LocalDate fecha;

  @Column(name = "fecha_creacion", nullable = false, updatable = false)
  private Instant fechaCreacion;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "ingreso_recurrente_id")
  private IngresoRecurrente ingresoRecurrente;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "gasto_recurrente_id")
  private GastoRecurrente gastoRecurrente;

  @Column(name = "periodo_recurrente")
  private LocalDate periodoRecurrente;

  public Movimiento() {}

  public Long getId() {
    return id;
  }

  public Usuario getUsuario() {
    return usuario;
  }

  public void setUsuario(Usuario usuario) {
    this.usuario = usuario;
  }

  public Sobre getSobre() {
    return sobre;
  }

  public void setSobre(Sobre sobre) {
    this.sobre = sobre;
  }

  public TipoMovimiento getTipo() {
    return tipo;
  }

  public void setTipo(TipoMovimiento tipo) {
    this.tipo = tipo;
  }

  public BigDecimal getImporte() {
    return importe;
  }

  public void setImporte(BigDecimal importe) {
    this.importe = importe;
  }

  public String getConcepto() {
    return concepto;
  }

  public void setConcepto(String concepto) {
    this.concepto = concepto;
  }

  public LocalDate getFecha() {
    return fecha;
  }

  public void setFecha(LocalDate fecha) {
    this.fecha = fecha;
  }

  public Instant getFechaCreacion() {
    return fechaCreacion;
  }

  public void setFechaCreacion(Instant fechaCreacion) {
    this.fechaCreacion = fechaCreacion;
  }

  public IngresoRecurrente getIngresoRecurrente() {
    return ingresoRecurrente;
  }

  public void setIngresoRecurrente(IngresoRecurrente ingresoRecurrente) {
    this.ingresoRecurrente = ingresoRecurrente;
  }

  public GastoRecurrente getGastoRecurrente() {
    return gastoRecurrente;
  }

  public void setGastoRecurrente(GastoRecurrente gastoRecurrente) {
    this.gastoRecurrente = gastoRecurrente;
  }

  public LocalDate getPeriodoRecurrente() {
    return periodoRecurrente;
  }

  public void setPeriodoRecurrente(LocalDate periodoRecurrente) {
    this.periodoRecurrente = periodoRecurrente;
  }
}
