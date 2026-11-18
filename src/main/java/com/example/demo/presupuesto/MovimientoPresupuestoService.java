
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.movimiento.Movimiento;
import com.example.demo.movimiento.MovimientoRepository;
import com.example.demo.movimiento.TipoMovimiento;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.MovimientoHistorialProyeccion;
import com.example.demo.presupuesto.dto.MovimientoHistorialResponse;
import com.example.demo.presupuesto.dto.MovimientoPresupuestoResponse;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.presupuesto.dto.TransferirPresupuestoRequest;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.sobre.ValidadorSobreActivo;
import com.example.demo.usuario.BloqueoFinancieroUsuario;
import com.example.demo.usuario.Usuario;
import com.example.demo.usuario.UsuarioRepository;

@Service
public class MovimientoPresupuestoService {

  private final MovimientoPresupuestoRepository movimientoPresupuestoRepository;
  private final MovimientoRepository movimientoRepository;
  private final UsuarioRepository usuarioRepository;
  private final SobreRepository sobreRepository;
  private final BloqueoFinancieroUsuario bloqueoFinanciero;

  public MovimientoPresupuestoService(
      MovimientoPresupuestoRepository movimientoPresupuestoRepository,
      MovimientoRepository movimientoRepository,
      UsuarioRepository usuarioRepository,
      SobreRepository sobreRepository,
      BloqueoFinancieroUsuario bloqueoFinanciero) {

    this.movimientoPresupuestoRepository = movimientoPresupuestoRepository;
    this.movimientoRepository = movimientoRepository;
    this.usuarioRepository = usuarioRepository;
    this.sobreRepository = sobreRepository;
    this.bloqueoFinanciero = bloqueoFinanciero;
  }

  // =========================================================
  // OPERACIONES INDEPENDIENTES
  // =========================================================

  @Transactional
  public MovimientoPresupuestoResponse asignar(
      Long usuarioId, AsignarPresupuestoRequest request) {

    return asignar(
        usuarioId,
        request.sobreId(),
        request.importe(),
        request.concepto(),
        null,
        null);
  }

  @Transactional
  public void asignarMensualmente(Long usuarioId, Long sobreId, BigDecimal importe, LocalDate fecha) {
    asignar(usuarioId, sobreId, importe, "Asignación mensual " + YearMonth.from(fecha), null, fecha);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> retirar(
      Long usuarioId, RetirarPresupuestoRequest request) {

    return retirar(
        usuarioId,
        request.sobreId(),
        request.importe(),
        request.concepto(),
        null);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> transferir(
      Long usuarioId, TransferirPresupuestoRequest request) {

    return transferir(
        usuarioId,
        request.sobreOrigenId(),
        request.sobreDestinoId(),
        request.importe(),
        request.concepto(),
        null);
  }

  // =========================================================
  // OPERACIONES VINCULADAS A UN MOVIMIENTO ECONÓMICO
  // =========================================================

  @Transactional
  public MovimientoPresupuestoResponse asignarPorMovimiento(
      Long usuarioId,
      Long sobreId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    return asignar(
        usuarioId,
        sobreId,
        importe,
        concepto,
        movimientoEconomico,
        null);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> retirarPorMovimiento(
      Long usuarioId,
      Long sobreId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    return retirar(
        usuarioId,
        sobreId,
        importe,
        concepto,
        movimientoEconomico);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> transferirPorMovimiento(
      Long usuarioId,
      Long sobreOrigenId,
      Long sobreDestinoId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    return transferir(
        usuarioId,
        sobreOrigenId,
        sobreDestinoId,
        importe,
        concepto,
        movimientoEconomico);
  }

  // =========================================================
  // LÓGICA INTERNA DE LAS OPERACIONES
  // =========================================================

  private MovimientoPresupuestoResponse asignar(
      Long usuarioId,
      Long sobreId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico,
      LocalDate fecha) {

    Usuario usuario = bloquearUsuario(usuarioId);
    Sobre sobre = obtenerSobre(sobreId, usuarioId);
    ValidadorSobreActivo.validar(sobre, usuarioId);

    BigDecimal sinAsignar = consultarSaldoSinAsignar(usuarioId);

    if (sinAsignar.compareTo(importe) < 0) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "No hay suficiente dinero sin asignar");
    }

    Long operacionId = movimientoPresupuestoRepository.siguienteOperacionId();

    MovimientoPresupuesto movimiento =
        crearMovimiento(
            usuario,
            sobre,
            operacionId,
            importe,
            concepto,
            TipoMovimientoPresupuesto.ASIGNACION,
            movimientoEconomico,
            fecha != null ? fecha : LocalDate.now());

    return convertirAResponse(movimientoPresupuestoRepository.save(movimiento));
  }

  private List<MovimientoPresupuestoResponse> retirar(
      Long usuarioId,
      Long sobreId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico) {

    Usuario usuario = bloquearUsuario(usuarioId);
    Sobre sobre = obtenerSobre(sobreId, usuarioId);
    ValidadorSobreActivo.validar(sobre, usuarioId);

    BigDecimal saldoSobre = consultarSaldoSobre(usuarioId, sobre.getId());

    if (saldoSobre.compareTo(importe) < 0) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "El sobre no tiene suficiente saldo para retirar esa cantidad");
    }

    Long operacionId = movimientoPresupuestoRepository.siguienteOperacionId();

    MovimientoPresupuesto movimiento =
        crearMovimiento(
            usuario,
            sobre,
            operacionId,
            importe.negate(),
            concepto,
            TipoMovimientoPresupuesto.RETIRADA,
            movimientoEconomico,
            LocalDate.now());

    MovimientoPresupuesto guardado = movimientoPresupuestoRepository.save(movimiento);

    return List.of(convertirAResponse(guardado));
  }

  private List<MovimientoPresupuestoResponse> transferir(
      Long usuarioId,
      Long sobreOrigenId,
      Long sobreDestinoId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico) {

    if (sobreOrigenId.equals(sobreDestinoId)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "El sobre de origen y el de destino deben ser diferentes");
    }

    Usuario usuario = bloquearUsuario(usuarioId);

    Sobre origen = obtenerSobre(sobreOrigenId, usuarioId);
    Sobre destino = obtenerSobre(sobreDestinoId, usuarioId);

    // Las transferencias solo se permiten entre sobres activos.
    if (!origen.isActivo() || !destino.isActivo()) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "Solo se pueden realizar transferencias entre sobres activos");
    }

    BigDecimal saldoOrigen = consultarSaldoSobre(usuarioId, origen.getId());

    if (saldoOrigen.compareTo(importe) < 0) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT,
          "El sobre de origen no tiene suficiente saldo");
    }

    Long operacionId = movimientoPresupuestoRepository.siguienteOperacionId();

    LocalDate fecha = LocalDate.now();
    MovimientoPresupuesto salida =
        crearMovimiento(
            usuario,
            origen,
            operacionId,
            importe.negate(),
            concepto,
            TipoMovimientoPresupuesto.TRANSFERENCIA,
            movimientoEconomico,
            fecha);

    MovimientoPresupuesto entrada =
        crearMovimiento(
            usuario,
            destino,
            operacionId,
            importe,
            concepto,
            TipoMovimientoPresupuesto.TRANSFERENCIA,
            movimientoEconomico,
            fecha);

    List<MovimientoPresupuesto> guardados =
        movimientoPresupuestoRepository.saveAll(List.of(salida, entrada));

    return guardados.stream()
        .map(this::convertirAResponse)
        .toList();
  }

  private void validarMovimientoEconomico(
      Long usuarioId, Movimiento movimientoEconomico) {

    if (movimientoEconomico == null
        || movimientoEconomico.getUsuario() == null
        || movimientoEconomico.getUsuario().getId() == null
        || !movimientoEconomico.getUsuario().getId().equals(usuarioId)) {

      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "El movimiento económico no es válido para este usuario");
    }
  }

  // =========================================================
  // COMPENSACIÓN DE OPERACIONES DE UN MOVIMIENTO ECONÓMICO
  // =========================================================

  @Transactional
  public void compensarOperacionesPorMovimiento(
      Long usuarioId, Movimiento movimientoEconomico) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    if (movimientoEconomico.getId() == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "El movimiento económico todavía no está guardado");
    }

    bloqueoFinanciero.bloquear(usuarioId);
    List<MovimientoPresupuesto> operaciones =
        movimientoPresupuestoRepository
            .findAllByMovimiento_IdAndUsuario_IdOrderByIdDesc(
                movimientoEconomico.getId(), usuarioId);

    Map<Long, List<MovimientoPresupuesto>> operacionesAgrupadas =
        new LinkedHashMap<>();

    // Comprueba todos los sobres antes de aplicar la primera compensación presupuestaria.
    for (MovimientoPresupuesto operacion : operaciones) {
      ValidadorSobreActivo.validar(operacion.getSobre(), usuarioId,
          "No se puede editar el movimiento porque una compensación presupuestaria afecta a un sobre desactivado.");
      operacionesAgrupadas
          .computeIfAbsent(
              operacion.getOperacionId(),
              id -> new ArrayList<>())
          .add(operacion);
    }

    for (Map.Entry<Long, List<MovimientoPresupuesto>> entrada :
        operacionesAgrupadas.entrySet()) {

      Long operacionId = entrada.getKey();
      List<MovimientoPresupuesto> filas = entrada.getValue();

      TipoMovimientoPresupuesto tipo = filas.get(0).getTipo();

      String concepto = "Compensación de edición: " + operacionId;

      switch (tipo) {

        case ASIGNACION -> {

          if (filas.size() != 1) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "La operación de asignación tiene un formato inválido");
          }

          BigDecimal importe = filas.get(0).getImporte().abs();

          retirar(
              usuarioId,
              filas.get(0).getSobre().getId(),
              importe,
              concepto,
              movimientoEconomico);
        }

        case RETIRADA -> {

          if (filas.size() != 1) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "La operación de retirada tiene un formato inválido");
          }

          BigDecimal importe = filas.get(0).getImporte().abs();

          asignar(
              usuarioId,
              filas.get(0).getSobre().getId(),
              importe,
              concepto,
              movimientoEconomico,
              null);
        }

        case TRANSFERENCIA -> {

          if (filas.size() != 2) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "La operación de transferencia tiene un formato inválido");
          }

          MovimientoPresupuesto entradaOriginal =
              filas.stream()
                  .filter(mp -> mp.getImporte().compareTo(BigDecimal.ZERO) > 0)
                  .findFirst()
                  .orElseThrow(
                      () -> new ResponseStatusException(
                          HttpStatus.CONFLICT,
                          "No se encuentra la entrada de la transferencia"));

          MovimientoPresupuesto salidaOriginal =
              filas.stream()
                  .filter(mp -> mp.getImporte().compareTo(BigDecimal.ZERO) < 0)
                  .findFirst()
                  .orElseThrow(
                      () -> new ResponseStatusException(
                          HttpStatus.CONFLICT,
                          "No se encuentra la salida de la transferencia"));

          if (entradaOriginal.getImporte().compareTo(
                  salidaOriginal.getImporte().negate()) != 0) {

            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Los importes de la transferencia original no coinciden");
          }

          transferir(
              usuarioId,
              entradaOriginal.getSobre().getId(),
              salidaOriginal.getSobre().getId(),
              entradaOriginal.getImporte().abs(),
              concepto,
              movimientoEconomico);
        }
      }
    }
  }

  // =========================================================
  // CONSULTAS
  // =========================================================

  @Transactional(readOnly = true)
  public List<MovimientoPresupuestoResponse> listar(Long usuarioId) {

    obtenerUsuario(usuarioId);

    return movimientoPresupuestoRepository
        .findAllByUsuario_IdOrderByFechaDescIdDesc(usuarioId)
        .stream()
        .map(this::convertirAResponse)
        .toList();
  }

  @Transactional(readOnly = true)
  public BigDecimal consultarSaldoSobre(Long usuarioId, Long sobreId) {

    obtenerSobre(sobreId, usuarioId);

    BigDecimal saldoPresupuestado =
        movimientoPresupuestoRepository.calcularMovimientosPresupuestoSobre(
            usuarioId, sobreId);

    BigDecimal saldoRealDelSobre =
        movimientoRepository.calcularSaldoRealSobre(
            usuarioId,
            sobreId,
            TipoMovimiento.INGRESO,
            TipoMovimiento.GASTO);

    return saldoPresupuestado.add(saldoRealDelSobre);
  }

  @Transactional(readOnly = true)
  public BigDecimal consultarSaldoSinAsignar(Long usuarioId) {
    return consultarSaldos(usuarioId).sinAsignar();
  }

  @Transactional(readOnly = true)
  public SaldosPresupuesto consultarSaldos(Long usuarioId) {

    obtenerUsuario(usuarioId);

    BigDecimal saldoReal =
        movimientoRepository.calcularSaldoReal(
            usuarioId,
            TipoMovimiento.INGRESO,
            TipoMovimiento.GASTO);

    Map<Long, BigDecimal> saldosSobres = new LinkedHashMap<>();
    BigDecimal totalSaldosSobres = BigDecimal.ZERO;
    for (Sobre sobre : sobreRepository.findAllByUsuario_IdOrderByIdAsc(usuarioId)) {
      BigDecimal saldoSobre = consultarSaldoSobre(usuarioId, sobre.getId());
      saldosSobres.put(sobre.getId(), saldoSobre);
      totalSaldosSobres = totalSaldosSobres.add(saldoSobre);
    }

    return new SaldosPresupuesto(saldoReal.subtract(totalSaldosSobres), Map.copyOf(saldosSobres));
  }

  public record SaldosPresupuesto(BigDecimal sinAsignar, Map<Long, BigDecimal> saldosSobres) {}

  @Transactional(readOnly = true)
  public Page<MovimientoHistorialResponse> consultarHistorialSobre(
      Long usuarioId, Long sobreId, int numeroPagina) {

    obtenerSobre(sobreId, usuarioId);

    if (numeroPagina < 0) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "El número de página no puede ser negativo");
    }

    Pageable pageable = PageRequest.of(numeroPagina, 10);

    Page<MovimientoHistorialProyeccion> movimientos =
        movimientoPresupuestoRepository.consultarHistorialSobre(
            usuarioId, sobreId, pageable);

    return movimientos.map(
        movimiento ->
            new MovimientoHistorialResponse(
                movimiento.getId(),
                movimiento.getOrigen(),
                movimiento.getOperacionId(),
                movimiento.getTipo(),
                movimiento.getConcepto(),
                movimiento.getImporte(),
                movimiento.getFecha()));
  }

  @Transactional(readOnly = true)
  public BigDecimal consultarSalidasPresupuestoSobrePeriodo(
      Long usuarioId,
      Long sobreId,
      LocalDate desde,
      LocalDate hasta) {

    obtenerSobre(sobreId, usuarioId);

    return movimientoPresupuestoRepository.calcularSalidasPresupuestoSobrePeriodo(
        usuarioId, sobreId, desde, hasta);
  }

  @Transactional(readOnly = true)
  public List<MovimientoPresupuesto> consultarOperacionesPorMovimiento(
      Long usuarioId, Movimiento movimientoEconomico) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    if (movimientoEconomico.getId() == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "El movimiento económico todavía no está guardado");
    }

    return movimientoPresupuestoRepository
        .findAllByMovimiento_IdAndUsuario_IdOrderByIdDesc(
            movimientoEconomico.getId(), usuarioId);
  }

  // =========================================================
  // MÉTODOS AUXILIARES
  // =========================================================

  private Usuario obtenerUsuario(Long usuarioId) {

    return usuarioRepository
        .findById(usuarioId)
        .orElseThrow(
            () -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Usuario no encontrado"));
  }

  private Usuario bloquearUsuario(Long usuarioId) {
    return bloqueoFinanciero.bloquear(usuarioId)
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado"));
  }

  private Sobre obtenerSobre(Long sobreId, Long usuarioId) {

    return sobreRepository
        .findByIdAndUsuario_Id(sobreId, usuarioId)
        .orElseThrow(
            () -> new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Sobre no encontrado"));
  }

  private MovimientoPresupuesto crearMovimiento(
      Usuario usuario,
      Sobre sobre,
      Long operacionId,
      BigDecimal importe,
      String concepto,
      TipoMovimientoPresupuesto tipo,
      Movimiento movimientoEconomico,
      LocalDate fecha) {

    MovimientoPresupuesto movimiento = new MovimientoPresupuesto();

    movimiento.setUsuario(usuario);
    movimiento.setSobre(sobre);
    movimiento.setMovimiento(movimientoEconomico);
    movimiento.setOperacionId(operacionId);
    movimiento.setImporte(importe);
    movimiento.setConcepto(concepto);
    movimiento.setFecha(fecha);
    movimiento.setTipo(tipo);

    return movimiento;
  }

  private MovimientoPresupuestoResponse convertirAResponse(
      MovimientoPresupuesto movimiento) {

    return new MovimientoPresupuestoResponse(
        movimiento.getId(),
        movimiento.getOperacionId(),
        movimiento.getTipo(),
        movimiento.getImporte(),
        movimiento.getConcepto(),
        movimiento.getFecha(),
        movimiento.getSobre().getId());
  }
}
