package com.example.demo.usuario.dto;

import com.example.demo.validacion.LongitudMaximaUtf8;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record LoginRequest(
    @NotBlank(message = "El email es obligatorio")
        @Email(message = "Debe introducir un email válido")
        String email,
    @NotBlank(message = "La contraseña es obligatoria")
        @LongitudMaximaUtf8(max = 72, message = "La contraseña no puede superar los {max} bytes en UTF-8")
        String contrasena) {}
