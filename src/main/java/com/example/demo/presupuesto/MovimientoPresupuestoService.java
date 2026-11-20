
package com.example.demo.presupuesto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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
import com.example.demo.temporal.TiempoNegocio;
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
  private final TiempoNegocio tiempo;

  public MovimientoPresupuestoService(
      MovimientoPresupuestoRepository movimientoPresupuestoRepository,
      MovimientoRepository movimientoRepository,
      UsuarioRepository usuarioRepository,
      SobreRepository sobreRepository,
      BloqueoFinancieroUsuario bloqueoFinanciero,
      TiempoNegocio tiempo) {
      this.tiempo = tiempo;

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
    return asignar(usuarioId, request, null);
  }

  @Transactional
  public MovimientoPresupuestoResponse asignar(
      Long usuarioId, AsignarPresupuestoRequest request, LocalDate fecha) {

    return asignar(
        usuarioId,
        request.sobreId(),
        request.importe(),
        request.concepto(),
        null,
        fecha);
  }

  @Transactional
  public void asignarMensualmente(Long usuarioId, Long sobreId, BigDecimal importe, LocalDate fecha) {
    asignar(usuarioId, sobreId, importe, "Asignación mensual " + YearMonth.from(fecha), null, fecha);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> retirar(
      Long usuarioId, RetirarPresupuestoRequest request) {
    return retirar(usuarioId, request, null);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> retirar(
      Long usuarioId, RetirarPresupuestoRequest request, LocalDate fecha) {

    return retirar(
        usuarioId,
        request.sobreId(),
        request.importe(),
        request.concepto(),
        null,
        fecha);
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
        null,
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
      Movimiento movimientoEconomico,
      LocalDate fecha) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    return asignar(
        usuarioId,
        sobreId,
        importe,
        concepto,
        movimientoEconomico,
        fecha);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> retirarPorMovimiento(
      Long usuarioId,
      Long sobreId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico,
      LocalDate fecha) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    return retirar(
        usuarioId,
        sobreId,
        importe,
        concepto,
        movimientoEconomico,
        fecha);
  }

  @Transactional
  public List<MovimientoPresupuestoResponse> transferirPorMovimiento(
      Long usuarioId,
      Long sobreOrigenId,
      Long sobreDestinoId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico,
      LocalDate fecha) {

    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    return transferir(
        usuarioId,
        sobreOrigenId,
        sobreDestinoId,
        importe,
        concepto,
        movimientoEconomico,
        fecha);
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
      LocalDate fechaDelegada) {

    Usuario usuario = bloquearUsuario(usuarioId);
    LocalDate fecha = fechaDelegada == null ? tiempo.hoy() : fechaDelegada;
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
            fecha);

    return convertirAResponse(movimientoPresupuestoRepository.save(movimiento));
  }

  private List<MovimientoPresupuestoResponse> retirar(
      Long usuarioId,
      Long sobreId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico,
      LocalDate fechaDelegada) {

    Usuario usuario = bloquearUsuario(usuarioId);
    LocalDate fecha = fechaDelegada == null ? tiempo.hoy() : fechaDelegada;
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
            fecha);

    MovimientoPresupuesto guardado = movimientoPresupuestoRepository.save(movimiento);

    return List.of(convertirAResponse(guardado));
  }

  private List<MovimientoPresupuestoResponse> transferir(
      Long usuarioId,
      Long sobreOrigenId,
      Long sobreDestinoId,
      BigDecimal importe,
      String concepto,
      Movimiento movimientoEconomico,
      LocalDate fechaDelegada) {

    if (sobreOrigenId.equals(sobreDestinoId)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "El sobre de origen y el de destino deben ser diferentes");
    }

    Usuario usuario = bloquearUsuario(usuarioId);
    LocalDate fecha = fechaDelegada == null ? tiempo.hoy() : fechaDelegada;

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

  @Transactional(propagation = Propagation.MANDATORY)
  public Set<Long> validarEfectoPresupuestarioPorMovimiento(
      Long usuarioId, Movimiento movimientoEconomico) {

    bloqueoFinanciero.bloquear(usuarioId);
    return calcularEfectoVigente(usuarioId, consultarPartidasVinculadas(usuarioId, movimientoEconomico)).keySet();
  }

  @Transactional(propagation = Propagation.MANDATORY)
  public Set<Long> compensarOperacionesPorMovimiento(
      Long usuarioId, Movimiento movimientoEconomico, LocalDate fecha) {

    Usuario usuario = bloquearUsuario(usuarioId);
    List<MovimientoPresupuesto> partidas = consultarPartidasVinculadas(usuarioId, movimientoEconomico);
    Map<Long, EfectoSobre> efecto = calcularEfectoVigente(usuarioId, partidas);
    if (efecto.isEmpty()) {
      return Set.of();
    }

    Map<Flujo, Long> referencias = referenciasParaCompensaciones(partidas, efecto);
    var cargos = new ArrayDeque<EfectoSobre>();
    var abonos = new ArrayDeque<EfectoSobre>();
    for (EfectoSobre saldo : efecto.values()) {
      if (saldo.importe().signum() > 0) {
        cargos.addLast(saldo);
      } else {
        abonos.addLast(new EfectoSobre(saldo.sobre(), saldo.importe().negate()));
      }
    }

    var compensaciones = new ArrayList<MovimientoPresupuesto>();
    while (!cargos.isEmpty() && !abonos.isEmpty()) {
      EfectoSobre cargo = cargos.removeFirst();
      EfectoSobre abono = abonos.removeFirst();
      BigDecimal importe = cargo.importe().min(abono.importe());
      agregarCompensacion(compensaciones, usuario, movimientoEconomico, fecha, referencias,
          cargo.sobre(), abono.sobre(), importe);
      conservarPendiente(cargos, cargo, importe);
      conservarPendiente(abonos, abono, importe);
    }
    for (EfectoSobre cargo : cargos) {
      agregarCompensacion(compensaciones, usuario, movimientoEconomico, fecha, referencias,
          cargo.sobre(), null, cargo.importe());
    }
    for (EfectoSobre abono : abonos) {
      agregarCompensacion(compensaciones, usuario, movimientoEconomico, fecha, referencias,
          null, abono.sobre(), abono.importe());
    }

    // La edición aplica la cobertura nueva sobre el efecto ya neutralizado y valida los saldos al final.
    movimientoPresupuestoRepository.saveAll(compensaciones);
    return efecto.keySet();
  }

  private List<MovimientoPresupuesto> consultarPartidasVinculadas(Long usuarioId, Movimiento movimientoEconomico) {
    validarMovimientoEconomico(usuarioId, movimientoEconomico);

    if (movimientoEconomico.getId() == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST,
          "El movimiento económico todavía no está guardado");
    }
    return movimientoPresupuestoRepository.findAllByMovimiento_IdOrderByIdDesc(movimientoEconomico.getId());
  }

  private Map<Long, EfectoSobre> calcularEfectoVigente(Long usuarioId, List<MovimientoPresupuesto> partidas) {
    Map<Long, EfectoSobre> efecto = new LinkedHashMap<>();
    for (MovimientoPresupuesto partida : partidas) {
      Sobre sobre = partida.getSobre();
      if (!partida.getUsuario().getId().equals(usuarioId) || !sobre.getUsuario().getId().equals(usuarioId)) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sobre no encontrado");
      }
      efecto.merge(sobre.getId(), new EfectoSobre(sobre, partida.getImporte()),
          (anterior, nuevo) -> new EfectoSobre(sobre, anterior.importe().add(nuevo.importe())));
    }
    efecto.values().removeIf(saldo -> saldo.importe().signum() == 0);
    for (EfectoSobre saldo : efecto.values()) {
      ValidadorSobreActivo.validar(saldo.sobre(), usuarioId,
          "No se puede editar el movimiento porque una compensación presupuestaria afecta a un sobre desactivado.");
    }
    return efecto;
  }

  private Map<Flujo, Long> referenciasParaCompensaciones(
      List<MovimientoPresupuesto> partidas, Map<Long, EfectoSobre> efecto) {

    // Si hubo cancelaciones, el neto acredita el flujo, pero no una operación original concreta.
    for (MovimientoPresupuesto partida : partidas) {
      EfectoSobre saldo = efecto.get(partida.getSobre().getId());
      if (saldo == null || saldo.importe().signum() != partida.getImporte().signum()) {
        return Map.of();
      }
    }

    var operaciones = partidas.stream().collect(Collectors.groupingBy(
        MovimientoPresupuesto::getOperacionId, LinkedHashMap::new, Collectors.toList()));
    Map<Flujo, Long> referencias = new LinkedHashMap<>();
    for (var operacion : operaciones.entrySet()) {
      var filas = operacion.getValue();
      MovimientoPresupuesto primera = filas.getFirst();
      if (filas.size() == 1 && primera.getTipo() == TipoMovimientoPresupuesto.ASIGNACION) {
        referencias.putIfAbsent(new Flujo(primera.getSobre().getId(), null, primera.getImporte()), operacion.getKey());
      } else if (filas.size() == 1 && primera.getTipo() == TipoMovimientoPresupuesto.RETIRADA) {
        referencias.putIfAbsent(new Flujo(null, primera.getSobre().getId(), primera.getImporte().negate()),
            operacion.getKey());
      } else if (filas.size() == 2 && filas.stream().allMatch(p -> p.getTipo() == TipoMovimientoPresupuesto.TRANSFERENCIA)
          && primera.getImporte().add(filas.getLast().getImporte()).signum() == 0) {
        MovimientoPresupuesto entrada = primera.getImporte().signum() > 0 ? primera : filas.getLast();
        MovimientoPresupuesto salida = entrada == primera ? filas.getLast() : primera;
        referencias.putIfAbsent(new Flujo(entrada.getSobre().getId(), salida.getSobre().getId(), entrada.getImporte()),
            operacion.getKey());
      }
    }
    return referencias;
  }

  private void agregarCompensacion(List<MovimientoPresupuesto> partidas, Usuario usuario, Movimiento movimiento,
      LocalDate fecha, Map<Flujo, Long> referencias, Sobre origen, Sobre destino, BigDecimal importe) {

    Long operacionId = movimientoPresupuestoRepository.siguienteOperacionId();
    Long referencia = referencias.get(new Flujo(
        origen == null ? null : origen.getId(), destino == null ? null : destino.getId(), importe));
    String concepto = referencia == null
        ? "Compensación de edición del movimiento " + movimiento.getId()
        : "Compensación de edición: " + referencia;
    if (origen != null) {
      var tipo = destino == null ? TipoMovimientoPresupuesto.RETIRADA : TipoMovimientoPresupuesto.TRANSFERENCIA;
      partidas.add(crearMovimiento(usuario, origen, operacionId, importe.negate(), concepto, tipo, movimiento, fecha));
    }
    if (destino != null) {
      var tipo = origen == null ? TipoMovimientoPresupuesto.ASIGNACION : TipoMovimientoPresupuesto.TRANSFERENCIA;
      partidas.add(crearMovimiento(usuario, destino, operacionId, importe, concepto, tipo, movimiento, fecha));
    }
  }

  private static void conservarPendiente(ArrayDeque<EfectoSobre> efectos, EfectoSobre saldo, BigDecimal compensado) {
    BigDecimal pendiente = saldo.importe().subtract(compensado);
    if (pendiente.signum() > 0) {
      efectos.addFirst(new EfectoSobre(saldo.sobre(), pendiente));
    }
  }

  private record EfectoSobre(Sobre sobre, BigDecimal importe) {}

  private record Flujo(Long origen, Long destino, BigDecimal importe) {}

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
