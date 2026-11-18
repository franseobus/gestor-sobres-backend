package com.example.demo.sobre;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class ValidadorSobreActivo {

  private ValidadorSobreActivo() {}

  public static void validar(Sobre sobre, Long usuarioId) {
    validar(sobre, usuarioId, "No se pueden realizar operaciones financieras en un sobre desactivado.");
  }

  public static void validar(Sobre sobre, Long usuarioId, String motivo) {
    if (sobre == null) {
      return;
    }
    if (!sobre.getUsuario().getId().equals(usuarioId)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sobre no encontrado");
    }
    if (!sobre.isActivo()) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, motivo);
    }
  }
}
