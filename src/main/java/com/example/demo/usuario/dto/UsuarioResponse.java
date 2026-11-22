
package com.example.demo.usuario.dto;

import java.time.LocalDateTime;

public record UsuarioResponse(

        Long id,

        String nombre,

        String email,

        LocalDateTime fechaCreacion,

        boolean configuracionInicialCompletada

) {}
