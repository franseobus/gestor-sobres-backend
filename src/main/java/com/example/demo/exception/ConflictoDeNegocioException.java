package com.example.demo.exception;

/** Conflictos con mensajes funcionales que se pueden devolver al cliente. */
public class ConflictoDeNegocioException extends IllegalArgumentException {

  private final String codigo;

  public ConflictoDeNegocioException(String mensaje) {
    this("CONFLICTO", mensaje);
  }

  private ConflictoDeNegocioException(String codigo, String mensaje) {
    super(mensaje);
    this.codigo = codigo;
  }

  public static ConflictoDeNegocioException emailDuplicado() {
    return new ConflictoDeNegocioException("EMAIL_DUPLICADO", "Ya existe un usuario con ese email");
  }

  public String getCodigo() {
    return codigo;
  }
}
