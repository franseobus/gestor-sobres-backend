package com.example.demo.gasto;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;

import com.example.demo.recurrente.OrigenVigencia;
import com.example.demo.sobre.Sobre;
import com.example.demo.usuario.Usuario;

@Entity
@Table(name = "gastos_recurrentes")
public class GastoRecurrente {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "usuario_id", nullable = false)
  private Usuario usuario;

  @ManyToOne(fetch = FetchType.LAZY, optional = false)
  @JoinColumn(name = "sobre_id", nullable = false)
  private Sobre sobre;

  @Column(name = "nombre", nullable = false, length = 100)
  private String nombre;

  @Column(name = "importe", nullable = false, precision = 12, scale = 2)
  private BigDecimal importe;

  @Column(name = "dia_mes", nullable = false)
  private Short diaMes;

  @Column(name = "activo", nullable = false)
  private boolean activo = true;

  @Column(name = "ultima_ejecucion", insertable = false, updatable = false)
  private LocalDate ultimaEjecucion;

  @Column(name = "fecha_creacion", nullable = false, updatable = false)
  private Instant fechaCreacion;

  @Column(name = "fecha_alta_negocio", nullable = false, updatable = false)
  private LocalDate fechaAltaNegocio;

  @Column(name = "vencimientos_desde")
  private LocalDate vencimientosDesde;

  @Enumerated(EnumType.STRING)
  @Column(name = "origen_vigencia", nullable = false)
  private OrigenVigencia origenVigencia = OrigenVigencia.ALTA;

  public GastoRecurrente() {}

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

  public Short getDiaMes() {
    return diaMes;
  }

  public void setDiaMes(Short diaMes) {
    this.diaMes = diaMes;
  }

  public boolean isActivo() {
    return activo;
  }

  public void setActivo(boolean activo) {
    this.activo = activo;
  }

  public LocalDate getUltimaEjecucion() {
    return ultimaEjecucion;
  }

  public Instant getFechaCreacion() {
    return fechaCreacion;
  }

  public void setFechaCreacion(Instant fechaCreacion) {
    this.fechaCreacion = fechaCreacion;
  }

  public LocalDate inicioDeVencimientosAcreditado() {
    return origenVigencia.inicioAcreditado(fechaAltaNegocio, vencimientosDesde);
  }

  public void iniciarVigenciaDeCambios(LocalDate desde) {
    if (vencimientosDesde == null || desde.isAfter(vencimientosDesde)) {
      vencimientosDesde = desde;
    }
    origenVigencia = OrigenVigencia.CAMBIO;
  }
  public LocalDate getFechaAltaNegocio() {
    return fechaAltaNegocio;
  }

  public void setFechaAltaNegocio(LocalDate fechaAltaNegocio) {
    this.fechaAltaNegocio = fechaAltaNegocio;
  }
}
