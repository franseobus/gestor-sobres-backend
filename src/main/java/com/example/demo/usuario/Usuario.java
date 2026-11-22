
package com.example.demo.usuario;

import java.time.LocalDateTime;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "usuarios")
public class Usuario {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String nombre;

    @Column(nullable = false, unique = true, length = 150)
    private String email;

    @Column(name = "contrasena", nullable = false, length = 255)
    private String contrasena;

    @Column(name = "fecha_creacion", nullable = false)
    private LocalDateTime fechaCreacion;

    @Column(name = "configuracion_inicial_completada", nullable = false)
    private boolean configuracionInicialCompletada = false;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getNombre() {
        return nombre;
    }

    public void setNombre(String nombre) {
        this.nombre = nombre;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getContrasena() {
        return contrasena;
    }

    public void setContrasena(String contrasena) {
        this.contrasena = contrasena;
    }

    public LocalDateTime getFechaCreacion() {
        return fechaCreacion;
    }

    public void setFechaCreacion(LocalDateTime fechaCreacion) {
        this.fechaCreacion = fechaCreacion;
    }

    public boolean isConfiguracionInicialCompletada() {
        return configuracionInicialCompletada;
    }

    public void setConfiguracionInicialCompletada(
            boolean configuracionInicialCompletada) {
        this.configuracionInicialCompletada =
                configuracionInicialCompletada;
    }

    @Override
    public int hashCode() {
        return Objects.hash(
            contrasena,
            email,
            fechaCreacion,
            id,
            nombre
        );
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj == null) return false;
        if (getClass() != obj.getClass()) return false;

        Usuario other = (Usuario) obj;

        return Objects.equals(contrasena, other.contrasena)
            && Objects.equals(email, other.email)
            && Objects.equals(fechaCreacion, other.fechaCreacion)
            && Objects.equals(id, other.id)
            && Objects.equals(nombre, other.nombre);
    }
}

