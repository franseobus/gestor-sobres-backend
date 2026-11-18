
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.example.demo.movimiento.Movimiento;
import com.example.demo.sobre.Sobre;
import com.example.demo.usuario.Usuario;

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
@Table(name = "movimientos_presupuesto")
public class MovimientoPresupuesto {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(name = "operacion_id", nullable = false)
  private Long operacionId;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "usuario_id", nullable = false)
  private Usuario usuario;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "sobre_id", nullable = false)
  private Sobre sobre;

  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "movimiento_id")
  private Movimiento movimiento;

  @Column(nullable = false, precision = 12, scale = 2)
  private BigDecimal importe;

  @Column(length = 255)
  private String concepto;

  @Column(nullable = false)
  private LocalDate fecha;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 20)
  private TipoMovimientoPresupuesto tipo;

  public MovimientoPresupuesto() {}

  public Long getId() {
    return id;
  }

  public Long getOperacionId() {
    return operacionId;
  }

  public void setOperacionId(Long operacionId) {
    this.operacionId = operacionId;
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

  public Movimiento getMovimiento() {
    return movimiento;
  }

  public void setMovimiento(Movimiento movimiento) {
    this.movimiento = movimiento;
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

  public TipoMovimientoPresupuesto getTipo() {
    return tipo;
  }

  public void setTipo(TipoMovimientoPresupuesto tipo) {
    this.tipo = tipo;
  }
}

