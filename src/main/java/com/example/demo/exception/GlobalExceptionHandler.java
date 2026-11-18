package com.example.demo.exception;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
public class GlobalExceptionHandler {

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Map<String, String>> manejarArgumentoInvalido(IllegalArgumentException ex) {

    Map<String, String> respuesta = Map.of("error", ex.getMessage());

    return ResponseEntity.status(HttpStatus.CONFLICT).body(respuesta);
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<Map<String, Object>> manejarErroresValidacion(
      MethodArgumentNotValidException ex) {

    Map<String, String> errores = new LinkedHashMap<>();

    ex.getBindingResult()
        .getFieldErrors()
        .forEach(error -> errores.putIfAbsent(error.getField(), error.getDefaultMessage()));

    Map<String, Object> respuesta = Map.of("errores", errores);

    return ResponseEntity.badRequest().body(respuesta);
  }

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Map<String, Object>> manejarResponseStatusException(
      ResponseStatusException ex) {

    Map<String, Object> respuesta =
        Map.of(
            "status", ex.getStatusCode().value(),
            "message", ex.getReason());

    return ResponseEntity.status(ex.getStatusCode()).body(respuesta);
  }
  

@ExceptionHandler(CoberturaInsuficienteException.class)
public ResponseEntity<CoberturaInsuficienteResponse> manejarCoberturaInsuficiente(
    CoberturaInsuficienteException ex) {

  CoberturaInsuficienteResponse respuesta =
      new CoberturaInsuficienteResponse(
          "COBERTURA_INSUFICIENTE",
          ex.getMessage(),
          ex.getImporteGasto(),
          ex.getSaldoSobre(),
          ex.getSaldoSinAsignar(),
          ex.getImportePendiente(),
          ex.getSobresDisponibles());

  return ResponseEntity.status(HttpStatus.CONFLICT).body(respuesta);
}

  
}
