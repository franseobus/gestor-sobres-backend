package com.example.demo.usuario.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
    @NotBlank(message = "El email es obligatorio")
        @Email(message = "Debe introducir un email válido")
        String email,
    @NotBlank(message = "La contraseña es obligatoria") String contrasena) {}
