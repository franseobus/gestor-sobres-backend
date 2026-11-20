
package com.example.demo.notificacion;

import java.time.Instant;

import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionIntento;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrenteEjecucionIntento;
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
@Table(name = "notificaciones")
public class Notificacion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "usuario_id", nullable = false)
    private Usuario usuario;

    // Relaciones con ejecuciones de gastos recurrentes.

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ejecucion_gasto_id")
    private GastoRecurrenteEjecucion ejecucionGasto;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "intento_gasto_id")
    private GastoRecurrenteEjecucionIntento intentoGasto;

    // Relaciones con ejecuciones de ingresos recurrentes.

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "ejecucion_ingreso_id")
    private IngresoRecurrenteEjecucion ejecucionIngreso;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "intento_ingreso_id")
    private IngresoRecurrenteEjecucionIntento intentoIngreso;

    @Enumerated(EnumType.STRING)
    @Column(name = "tipo", nullable = false, length = 40)
    private TipoNotificacion tipo;

    @Column(name = "titulo", nullable = false, length = 150)
    private String titulo;

    @Column(name = "mensaje", nullable = false, length = 500)
    private String mensaje;

    @Column(name = "leida", nullable = false)
    private boolean leida = false;

    @Column(
        name = "fecha_creacion",
        nullable = false,
        updatable = false
    )
    private Instant fechaCreacion;

    @Column(name = "fecha_lectura")
    private Instant fechaLectura;

    public Long getId() {
        return id;
    }

    public Usuario getUsuario() {
        return usuario;
    }

    public void setUsuario(Usuario usuario) {
        this.usuario = usuario;
    }

    public GastoRecurrenteEjecucion getEjecucionGasto() {
        return ejecucionGasto;
    }

    public void setEjecucionGasto(GastoRecurrenteEjecucion ejecucionGasto) {
        this.ejecucionGasto = ejecucionGasto;
    }

    public GastoRecurrenteEjecucionIntento getIntentoGasto() {
        return intentoGasto;
    }

    public void setIntentoGasto(GastoRecurrenteEjecucionIntento intentoGasto) {
        this.intentoGasto = intentoGasto;
    }

    public IngresoRecurrenteEjecucion getEjecucionIngreso() {
        return ejecucionIngreso;
    }

    public void setEjecucionIngreso(IngresoRecurrenteEjecucion ejecucionIngreso) {
        this.ejecucionIngreso = ejecucionIngreso;
    }

    public IngresoRecurrenteEjecucionIntento getIntentoIngreso() {
        return intentoIngreso;
    }

    public void setIntentoIngreso(IngresoRecurrenteEjecucionIntento intentoIngreso) {
        this.intentoIngreso = intentoIngreso;
    }

    public TipoNotificacion getTipo() {
        return tipo;
    }

    public void setTipo(TipoNotificacion tipo) {
        this.tipo = tipo;
    }

    public String getTitulo() {
        return titulo;
    }

    public void setTitulo(String titulo) {
        this.titulo = titulo;
    }

    public String getMensaje() {
        return mensaje;
    }

    public void setMensaje(String mensaje) {
        this.mensaje = mensaje;
    }

    public boolean isLeida() {
        return leida;
    }

    public void setLeida(boolean leida) {
        this.leida = leida;
    }

    public Instant getFechaCreacion() {
        return fechaCreacion;
    }

    public void setFechaCreacion(Instant fechaCreacion) {
      this.fechaCreacion = fechaCreacion;
    }

    public Instant getFechaLectura() {
        return fechaLectura;
    }

    public void setFechaLectura(Instant fechaLectura) {
        this.fechaLectura = fechaLectura;
    }
}


