package com.example.demo.exception;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.example.demo.temporal.TiempoNegocio;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  private static final String MENSAJE_INTERNO = "Se ha producido un error interno.";

  private final TiempoNegocio tiempo;

  public GlobalExceptionHandler(TiempoNegocio tiempo) {
    this.tiempo = tiempo;
  }

  @ExceptionHandler(ConflictoDeNegocioException.class)
  public ResponseEntity<Object> manejarConflicto(ConflictoDeNegocioException ex) {
    return conflicto(ex.getCodigo(), ex.getMessage());
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ResponseEntity<Object> manejarArgumentoInvalido() {
    return conflicto("CONFLICTO", "No se pudo realizar la operación solicitada.");
  }

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    Map<String, String> errores = new LinkedHashMap<>();
    ex.getBindingResult().getFieldErrors().forEach(error ->
        errores.putIfAbsent(error.getField(), error.getDefaultMessage()));

    var respuesta = cuerpo(status, "VALIDACION", "Revisa los campos indicados.");
    respuesta.put("errores", errores);
    return super.handleExceptionInternal(ex, respuesta, headers, status, request);
  }

  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException ex, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    var respuesta = cuerpoErrorMvc(status, "JSON_INVALIDO", "El cuerpo de la solicitud debe contener JSON válido.", request);
    return super.handleExceptionInternal(ex, respuesta, headers, status, request);
  }

  @ExceptionHandler(ResponseStatusException.class)
  public ResponseEntity<Object> manejarEstado(ResponseStatusException ex) {
    var status = ex.getStatusCode();
    var motivo = ex.getReason();
    String mensaje = status.is5xxServerError() ? MENSAJE_INTERNO
        : motivo == null || motivo.isBlank() ? tituloHttp(status) : motivo;
    var respuesta = cuerpo(status, codigoHttp(status), mensaje);
    respuesta.put("message", mensaje);
    return ResponseEntity.status(status).headers(ex.getHeaders()).body(respuesta);
  }

  @ExceptionHandler(CoberturaInsuficienteException.class)
  public ResponseEntity<CoberturaInsuficienteResponse> manejarCoberturaInsuficiente(CoberturaInsuficienteException ex) {
    String codigo = "COBERTURA_INSUFICIENTE";
    return ResponseEntity.status(HttpStatus.CONFLICT).body(new CoberturaInsuficienteResponse(
        codigo, CoberturaInsuficienteException.MENSAJE, ex.getImporteGasto(), ex.getSaldoSobre(),
        ex.getSaldoSinAsignar(), ex.getImportePendiente(), ex.getSobresDisponibles(),
        HttpStatus.CONFLICT.value(), codigo));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Object> manejarFalloInesperado(Exception ex, WebRequest request) {
    logger.error("Fallo inesperado al atender la petición: " + ex.getClass().getName()
        + ", sqlstate=" + DiagnosticoJdbc.obtenerSqlState(ex));
    return handleExceptionInternal(ex, null, HttpHeaders.EMPTY, HttpStatus.INTERNAL_SERVER_ERROR, request);
  }

  @Override
  protected ResponseEntity<Object> handleExceptionInternal(
      Exception ex, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    var respuesta = cuerpoErrorMvc(status, codigoHttp(status),
        status.is5xxServerError() ? MENSAJE_INTERNO : tituloHttp(status), request);
    return super.handleExceptionInternal(ex, respuesta, headers, status, request);
  }

  private Map<String, Object> cuerpoErrorMvc(
      HttpStatusCode status, String codigo, String mensaje, WebRequest request) {
    var respuesta = cuerpo(status, codigo, mensaje);
    respuesta.put("error", tituloHttp(status));
    respuesta.put("timestamp", Date.from(tiempo.instante()));
    if (request instanceof ServletWebRequest servlet) {
      respuesta.put("path", servlet.getRequest().getRequestURI());
    }
    return respuesta;
  }

  private static ResponseEntity<Object> conflicto(String codigo, String mensaje) {
    var respuesta = cuerpo(HttpStatus.CONFLICT, codigo, mensaje);
    respuesta.put("error", mensaje);
    return ResponseEntity.status(HttpStatus.CONFLICT).body(respuesta);
  }

  private static Map<String, Object> cuerpo(HttpStatusCode status, String codigo, String mensaje) {
    return new LinkedHashMap<>(Map.of("status", status.value(), "codigo", codigo, "mensaje", mensaje));
  }

  private static String codigoHttp(HttpStatusCode status) {
    if (status.is5xxServerError()) {
      return "ERROR_INTERNO";
    }
    return switch (status.value()) {
      case 400 -> "SOLICITUD_INVALIDA";
      case 401 -> "NO_AUTENTICADO";
      case 404 -> "RECURSO_NO_ENCONTRADO";
      case 409 -> "CONFLICTO";
      default -> "HTTP_" + status.value();
    };
  }

  private static String tituloHttp(HttpStatusCode status) {
    HttpStatus conocido = HttpStatus.resolve(status.value());
    return conocido == null ? "Error HTTP" : conocido.getReasonPhrase();
  }
}
