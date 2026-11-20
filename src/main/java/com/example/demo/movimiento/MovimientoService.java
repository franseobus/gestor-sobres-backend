package com.example.demo.movimiento;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.exception.CoberturaInsuficienteException;
import com.example.demo.exception.SobreDisponibleCoberturaResponse;
import com.example.demo.gasto.EstadoGastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrente;
import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.ingreso.EstadoIngresoRecurrenteEjecucion;
import com.example.demo.ingreso.IngresoRecurrente;
import com.example.demo.ingreso.IngresoRecurrenteEjecucion;
import com.example.demo.movimiento.dto.CoberturaMovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoRequest;
import com.example.demo.movimiento.dto.MovimientoResponse;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.recurrente.BloqueoEjecucionRecurrente;
import com.example.demo.recurrente.EvidenciaRecurrencia;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.sobre.ValidadorSobreActivo;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.BloqueoFinancieroUsuario;
import com.example.demo.usuario.Usuario;
import com.example.demo.usuario.UsuarioRepository;

import jakarta.persistence.EntityManager;

@Service
public class MovimientoService {

    private final MovimientoRepository movimientoRepository;
    private final UsuarioRepository usuarioRepository;
    private final SobreRepository sobreRepository;
    private final EntityManager entityManager;
    private final AsignacionMensualService asignacionMensualService;
    private final MovimientoPresupuestoService movimientoPresupuestoService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final BloqueoEjecucionRecurrente bloqueoEjecucion;
    private final TiempoNegocio tiempo;

    public MovimientoService(
            MovimientoRepository movimientoRepository,
            UsuarioRepository usuarioRepository,
            SobreRepository sobreRepository,
            EntityManager entityManager,
            AsignacionMensualService asignacionMensualService,
            MovimientoPresupuestoService movimientoPresupuestoService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            BloqueoEjecucionRecurrente bloqueoEjecucion,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

        this.movimientoRepository = movimientoRepository;
        this.usuarioRepository = usuarioRepository;
        this.sobreRepository = sobreRepository;
        this.entityManager = entityManager;
        this.asignacionMensualService = asignacionMensualService;
        this.movimientoPresupuestoService = movimientoPresupuestoService;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.bloqueoEjecucion = bloqueoEjecucion;
    }

    @Transactional(readOnly = true)
    public List<MovimientoResponse> listarMovimientos(Long usuarioId) {

        return movimientoRepository.findAllByUsuario_IdOrderByFechaAsc(usuarioId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MovimientoResponse> listarMovimientoPorSobre(Long usuarioId, Long sobreId) {

        sobreRepository.findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        return movimientoRepository
                .findAllByUsuario_IdAndSobre_IdOrderByFechaAsc(usuarioId, sobreId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MovimientoResponse> listarMovimientoSinSobre(Long usuarioId) {

        return movimientoRepository
                .findAllByUsuario_IdAndSobre_IdIsNullOrderByFechaAsc(usuarioId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public MovimientoResponse obtenerMovimiento(Long usuarioId, Long movimientoId) {

        Movimiento movimiento = movimientoRepository
                .findByIdAndUsuario_Id(movimientoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Movimiento no encontrado"));

        return convertirAResponse(movimiento);
    }

    @Transactional
    public MovimientoResponse crearMovimiento(Long usuarioId, MovimientoRequest request) {

        Usuario usuario = bloqueoFinanciero.bloquear(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Usuario no encontrado"));
        LocalDate hoy = tiempo.hoy();

        Sobre sobre = obtenerSobreOpcional(request.sobreId(), usuarioId);
        ValidadorSobreActivo.validar(sobre, usuarioId);

        CoberturaPreparada coberturaPreparada = null;

        if (request.tipo() == TipoMovimiento.GASTO) {
            coberturaPreparada = prepararCoberturaGasto(
                    usuarioId,
                    sobre,
                    request);
        }

        Movimiento movimiento = new Movimiento();

        movimiento.setUsuario(usuario);
        movimiento.setSobre(sobre);
        movimiento.setTipo(request.tipo());
        movimiento.setConcepto(request.concepto());
        movimiento.setImporte(request.importe());
        movimiento.setFecha(request.fecha());

        movimiento.setFechaCreacion(tiempo.instante());
        Movimiento guardado = movimientoRepository.save(movimiento);

        entityManager.flush();

        if (guardado.getTipo() == TipoMovimiento.GASTO) {
            ejecutarCoberturaGasto(
                    usuarioId,
                    sobre,
                    coberturaPreparada,
                    guardado, hoy);
        }

        if (guardado.getTipo() == TipoMovimiento.INGRESO) {
            asignacionMensualService.procesarAsignacionesConFecha(usuarioId, hoy);
        }

        entityManager.flush();
        entityManager.refresh(guardado);

        return convertirAResponse(guardado);
    }

    private CoberturaPreparada prepararCoberturaGasto(
            Long usuarioId,
            Sobre sobreDestino,
            MovimientoRequest request) {

        BigDecimal saldoSobre = sobreDestino != null
                ? movimientoPresupuestoService.consultarSaldoSobre(
                        usuarioId, sobreDestino.getId())
                : BigDecimal.ZERO;

        BigDecimal saldoSinAsignar =
                movimientoPresupuestoService.consultarSaldoSinAsignar(usuarioId);

        BigDecimal saldoDisponibleSinAsignar =
                saldoSinAsignar.max(BigDecimal.ZERO);

        BigDecimal importeAsignar = BigDecimal.ZERO;
        BigDecimal importePendiente;

        if (sobreDestino == null) {

            importePendiente = request.importe()
                    .subtract(saldoDisponibleSinAsignar)
                    .max(BigDecimal.ZERO);

        } else {

            BigDecimal importeNecesario = request.importe()
                    .subtract(saldoSobre.max(BigDecimal.ZERO))
                    .max(BigDecimal.ZERO);

            importeAsignar = importeNecesario.min(saldoDisponibleSinAsignar);

            importePendiente = importeNecesario.subtract(importeAsignar);
        }

        List<CoberturaMovimientoRequest> coberturas = request.coberturas();

        if (importePendiente.compareTo(BigDecimal.ZERO) > 0) {

            if (coberturas == null || coberturas.isEmpty()) {

                throw new CoberturaInsuficienteException(
                        request.importe(),
                        saldoSobre,
                        saldoSinAsignar,
                        importePendiente,
                        consultarSobresDisponiblesCobertura(
                                usuarioId,
                                sobreDestino != null ? sobreDestino.getId() : null));
            }

            validarCoberturas(
                    usuarioId,
                    sobreDestino,
                    coberturas,
                    importePendiente);

        } else if (coberturas != null && !coberturas.isEmpty()) {

            throw new IllegalArgumentException(
                    "No se necesitan coberturas adicionales para realizar este gasto.");
        }

        return new CoberturaPreparada(
                importeAsignar,
                coberturas);
    }

    private void ejecutarCoberturaGasto(
            Long usuarioId,
            Sobre sobreDestino,
            CoberturaPreparada coberturaPreparada,
            Movimiento movimientoEconomico,
            LocalDate hoy) {

        if (sobreDestino != null
                && coberturaPreparada.importeAsignar()
                        .compareTo(BigDecimal.ZERO) > 0) {

            movimientoPresupuestoService.asignarPorMovimiento(
                    usuarioId,
                    sobreDestino.getId(),
                    coberturaPreparada.importeAsignar(),
                    "Cobertura automática de gasto",
                    movimientoEconomico, hoy);
        }

        List<CoberturaMovimientoRequest> coberturas =
                coberturaPreparada.coberturas();

        if (coberturas != null) {

            for (CoberturaMovimientoRequest cobertura : coberturas) {

                if (sobreDestino != null) {

                    movimientoPresupuestoService.transferirPorMovimiento(
                            usuarioId,
                            cobertura.sobreOrigenId(),
                            sobreDestino.getId(),
                            cobertura.importe(),
                            "Cobertura de gasto",
                            movimientoEconomico, hoy);

                } else {

                    movimientoPresupuestoService.retirarPorMovimiento(
                            usuarioId,
                            cobertura.sobreOrigenId(),
                            cobertura.importe(),
                            "Cobertura de gasto sin sobre",
                            movimientoEconomico, hoy);
                }
            }
        }
    }

    private record CoberturaPreparada(
            BigDecimal importeAsignar,
            List<CoberturaMovimientoRequest> coberturas) {
    }

    private void validarCoberturas(
            Long usuarioId,
            Sobre sobreDestino,
            List<CoberturaMovimientoRequest> coberturas,
            BigDecimal importePendiente) {

        Set<Long> sobresUtilizados = new HashSet<>();

        BigDecimal importeTotalCoberturas = BigDecimal.ZERO;

        List<Sobre> sobresActivos =
                sobreRepository.findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(
                        usuarioId);

        Set<Long> idsSobresActivos = sobresActivos.stream()
                .map(Sobre::getId)
                .collect(java.util.stream.Collectors.toSet());

        for (CoberturaMovimientoRequest cobertura : coberturas) {

            Long sobreOrigenId = cobertura.sobreOrigenId();
            BigDecimal importe = cobertura.importe();

            if (sobreOrigenId == null || importe == null) {
                throw new IllegalArgumentException(
                        "Los datos de la cobertura son obligatorios.");
            }

            if (importe.compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException(
                        "El importe de cada cobertura debe ser mayor que cero.");
            }

            if (!sobresUtilizados.add(sobreOrigenId)) {
                throw new IllegalArgumentException(
                        "No se puede utilizar el mismo sobre más de una vez.");
            }

            if (sobreDestino != null
                    && sobreDestino.getId().equals(sobreOrigenId)) {

                throw new IllegalArgumentException(
                        "El sobre de destino no puede utilizarse como origen de la cobertura.");
            }

            comprobarSobreDelUsuario(sobreOrigenId, usuarioId);

            if (!idsSobresActivos.contains(sobreOrigenId)) {
                throw new IllegalArgumentException(
                        "No se puede utilizar un sobre desactivado como cobertura.");
            }

            BigDecimal saldoDisponible =
                    movimientoPresupuestoService.consultarSaldoSobre(
                            usuarioId, sobreOrigenId);

            if (saldoDisponible.compareTo(importe) < 0) {
                throw new IllegalArgumentException(
                        "El sobre " + sobreOrigenId
                                + " no tiene saldo suficiente para aportar "
                                + importe + " euros.");
            }

            importeTotalCoberturas =
                    importeTotalCoberturas.add(importe);
        }

        if (importeTotalCoberturas.compareTo(importePendiente) != 0) {

            throw new IllegalArgumentException(
                    "La suma de las coberturas debe ser exactamente "
                            + importePendiente + " euros.");
        }
    }

    @Transactional
    public MovimientoResponse actualizarMovimiento(
            Long usuarioId,
            Long movimientoId,
            MovimientoRequest request) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate hoy = tiempo.hoy();
        Movimiento movimiento = movimientoRepository
                .findByIdAndUsuario_Id(movimientoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Movimiento no encontrado"));

        if (esMovimientoRecurrente(movimiento)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "No se pueden editar directamente los movimientos generados por recurrencias.");
        }

        Sobre sobreOriginal = movimiento.getSobre();
        Sobre nuevoSobre = obtenerSobreOpcional(request.sobreId(), usuarioId);

        ValidadorSobreActivo.validar(sobreOriginal, usuarioId,
                "No se puede editar un movimiento asociado a un sobre desactivado.");
        ValidadorSobreActivo.validar(nuevoSobre, usuarioId);

        if (request.coberturas() == null
                && movimiento.getImporte().compareTo(request.importe()) == 0
                && movimiento.getTipo() == request.tipo()
                && Objects.equals(
                        sobreOriginal == null ? null : sobreOriginal.getId(), request.sobreId())) {
            var sobresConCobertura = movimientoPresupuestoService.validarEfectoPresupuestarioPorMovimiento(
                    usuarioId, movimiento);
            movimiento.setConcepto(request.concepto());
            movimiento.setFecha(request.fecha());
            entityManager.flush();
            validarSaldosTrasEdicion(usuarioId, sobreOriginal, nuevoSobre, sobresConCobertura);
            return convertirAResponse(movimiento);
        }

        Movimiento compensacionTemporal =
                crearMovimientoCompensacionTemporal(movimiento);

        compensacionTemporal.setFechaCreacion(tiempo.instante());
        movimientoRepository.save(compensacionTemporal);

        entityManager.flush();

        Set<Long> sobresAfectados = new LinkedHashSet<>(
                movimientoPresupuestoService.compensarOperacionesPorMovimiento(usuarioId, movimiento, hoy));
        entityManager.flush();

        CoberturaPreparada coberturaPreparada = null;

        if (request.tipo() == TipoMovimiento.GASTO) {

            coberturaPreparada = prepararCoberturaGasto(
                    usuarioId,
                    nuevoSobre,
                    request);
        }

        movimiento.setSobre(nuevoSobre);
        movimiento.setTipo(request.tipo());
        movimiento.setConcepto(request.concepto());
        movimiento.setImporte(request.importe());
        movimiento.setFecha(request.fecha());

        movimientoRepository.save(movimiento);

        movimientoRepository.delete(compensacionTemporal);

        entityManager.flush();

        if (movimiento.getTipo() == TipoMovimiento.GASTO) {

            ejecutarCoberturaGasto(
                    usuarioId,
                    nuevoSobre,
                    coberturaPreparada,
                    movimiento, hoy);
            if (coberturaPreparada.coberturas() != null) {
                for (var cobertura : coberturaPreparada.coberturas()) {
                    sobresAfectados.add(cobertura.sobreOrigenId());
                }
            }
        }

        entityManager.flush();
        validarSaldosTrasEdicion(usuarioId, sobreOriginal, nuevoSobre, sobresAfectados);
        entityManager.refresh(movimiento);

        return convertirAResponse(movimiento);
    }

    private void validarSaldosTrasEdicion(
            Long usuarioId, Sobre sobreOriginal, Sobre nuevoSobre, Set<Long> sobresConCobertura) {

        var saldos = movimientoPresupuestoService.consultarSaldos(usuarioId);
        if (saldos.sinAsignar().signum() < 0) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "No se puede editar el movimiento porque el dinero sin asignar quedaría en negativo.");
        }

        Set<Long> sobresAfectados = new LinkedHashSet<>(sobresConCobertura);
        if (sobreOriginal != null) {
            sobresAfectados.add(sobreOriginal.getId());
        }
        if (nuevoSobre != null) {
            sobresAfectados.add(nuevoSobre.getId());
        }

        for (Long sobreId : sobresAfectados) {
            BigDecimal saldoSobre = saldos.saldosSobres().get(sobreId);
            if (saldoSobre == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sobre no encontrado");
            }
            if (saldoSobre.signum() < 0) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "No se puede editar el movimiento porque el saldo del sobre "
                                + sobreId + " quedaría en negativo.");
            }
        }
    }

    private Movimiento crearMovimientoCompensacionTemporal(
            Movimiento original) {

        Movimiento compensacion = new Movimiento();

        compensacion.setUsuario(original.getUsuario());
        compensacion.setSobre(original.getSobre());

        compensacion.setTipo(
                original.getTipo() == TipoMovimiento.GASTO
                        ? TipoMovimiento.INGRESO
                        : TipoMovimiento.GASTO);

        compensacion.setConcepto("Compensación temporal de edición");
        compensacion.setImporte(original.getImporte());
        compensacion.setFecha(original.getFecha());

        return compensacion;
    }

    private boolean esMovimientoRecurrente(Movimiento movimiento) {

        return movimiento.getIngresoRecurrente() != null
                || movimiento.getGastoRecurrente() != null
                || movimiento.getPeriodoRecurrente() != null;
    }

    @Transactional(readOnly = true)
    public BigDecimal consultarSaldoTotal(Long usuarioId) {

        usuarioRepository.findById(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Usuario no encontrado"));

        return movimientoRepository.calcularSaldoReal(
                usuarioId, TipoMovimiento.INGRESO, TipoMovimiento.GASTO);
    }

    @Transactional(readOnly = true)
    public BigDecimal consultarGastosSobrePeriodo(
            Long usuarioId,
            Long sobreId,
            LocalDate desde,
            LocalDate hasta) {

        return movimientoRepository.calcularGastosSobrePeriodo(
                usuarioId, sobreId, TipoMovimiento.GASTO, desde, hasta);
    }

    /**
     * Registra el movimiento económico correspondiente a una obligación
     * de ingreso recurrente.
     *
     * Utiliza el nombre y el importe históricos de la obligación.
     * No procesa las asignaciones mensuales.
     *
     * @param solicitada referencia a la obligación que se va a ejecutar
     * @return true si se ha registrado el movimiento
     */
    @Transactional
    public boolean registrarEjecucionIngresoRecurrente(
            IngresoRecurrenteEjecucion solicitada) {

        var persistida = bloqueoEjecucion.bloquearIngreso(solicitada.getId());
        if (persistida.isEmpty()) {
            return false;
        }
        IngresoRecurrenteEjecucion ejecucion = persistida.get();
        if (ejecucion.getEstado() != EstadoIngresoRecurrenteEjecucion.PENDIENTE
                || !EvidenciaRecurrencia.snapshotValido(ejecucion)) {
            return false;
        }
        IngresoRecurrente ingreso = ejecucion.getIngresoRecurrente();

        LocalDate periodo = ejecucion.getPeriodo();

        boolean yaExiste = movimientoRepository
                .existsByIngresoRecurrente_IdAndPeriodoRecurrente(
                        ingreso.getId(),
                        periodo);

        if (yaExiste) {
            return false;
        }

        Movimiento movimiento = new Movimiento();

        movimiento.setUsuario(ingreso.getUsuario());
        movimiento.setTipo(TipoMovimiento.INGRESO);
        movimiento.setConcepto(ejecucion.getNombre());
        movimiento.setImporte(ejecucion.getImporte());
        movimiento.setFecha(ejecucion.getFechaProgramada());

        movimiento.setIngresoRecurrente(ingreso);
        movimiento.setPeriodoRecurrente(periodo);

        movimiento.setFechaCreacion(tiempo.instante());
        movimientoRepository.save(movimiento);

        entityManager.flush();

        return true;
    }

    @Transactional
    public boolean registrarEjecucionGastoRecurrente(
            GastoRecurrenteEjecucion solicitada) {
        return registrarEjecucionGastoRecurrente(solicitada, null);
    }

    @Transactional
    public boolean registrarEjecucionGastoRecurrente(
            GastoRecurrenteEjecucion solicitada, LocalDate fechaDelegada) {

        var persistida = bloqueoEjecucion.bloquearGasto(solicitada.getId());
        if (persistida.isEmpty()) {
            return false;
        }
        GastoRecurrenteEjecucion ejecucion = persistida.get();
        if (ejecucion.getEstado() != EstadoGastoRecurrenteEjecucion.PENDIENTE
                || !EvidenciaRecurrencia.snapshotValido(ejecucion)) {
            return false;
        }
        LocalDate hoy = fechaDelegada == null ? tiempo.hoy() : fechaDelegada;
        GastoRecurrente gasto = ejecucion.getGastoRecurrente();
        Long usuarioId = gasto.getUsuario().getId();

        LocalDate periodo = ejecucion.getPeriodo();

        boolean yaExiste = movimientoRepository
                .existsByGastoRecurrente_IdAndPeriodoRecurrente(
                        gasto.getId(),
                        periodo);

        if (yaExiste) {
            return false;
        }

        Sobre sobre = ejecucion.getSobre();

        if (!sobre.isActivo()) {
            throw new IllegalStateException(
                    "No se puede ejecutar una obligación de un sobre desactivado.");
        }

        MovimientoRequest request = new MovimientoRequest(
                ejecucion.getNombre(),
                ejecucion.getImporte(),
                TipoMovimiento.GASTO,
                ejecucion.getFechaProgramada(),
                sobre.getId(),
                List.of());

        CoberturaPreparada coberturaPreparada = prepararCoberturaGasto(
                usuarioId,
                sobre,
                request);

        Movimiento movimiento = new Movimiento();

        movimiento.setUsuario(gasto.getUsuario());
        movimiento.setSobre(sobre);
        movimiento.setTipo(TipoMovimiento.GASTO);
        movimiento.setConcepto(ejecucion.getNombre());
        movimiento.setImporte(ejecucion.getImporte());
        movimiento.setFecha(ejecucion.getFechaProgramada());

        movimiento.setGastoRecurrente(gasto);
        movimiento.setPeriodoRecurrente(periodo);

        movimiento.setFechaCreacion(tiempo.instante());
        Movimiento guardado = movimientoRepository.save(movimiento);

        entityManager.flush();

        ejecutarCoberturaGasto(
                usuarioId,
                sobre,
                coberturaPreparada,
                guardado, hoy);

        entityManager.flush();

        return true;
    }

    private List<SobreDisponibleCoberturaResponse> consultarSobresDisponiblesCobertura(
            Long usuarioId,
            Long sobreDestinoId) {

        return sobreRepository
                .findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(usuarioId)
                .stream()
                .filter(sobre -> sobreDestinoId == null
                        || !sobre.getId().equals(sobreDestinoId))
                .map(sobre -> new SobreDisponibleCoberturaResponse(
                        sobre.getId(),
                        sobre.getNombre(),
                        movimientoPresupuestoService.consultarSaldoSobre(
                                usuarioId, sobre.getId())))
                .filter(sobre -> sobre.saldoDisponible()
                        .compareTo(BigDecimal.ZERO) > 0)
                .toList();
    }

    private Sobre comprobarSobreDelUsuario(Long sobreId, Long usuarioId) {

        return sobreRepository.findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));
    }

    private Sobre obtenerSobreOpcional(Long sobreId, Long usuarioId) {

        if (sobreId == null) {
            return null;
        }

        return comprobarSobreDelUsuario(sobreId, usuarioId);
    }

    private MovimientoResponse convertirAResponse(Movimiento movimiento) {

        Sobre sobre = movimiento.getSobre();

        return new MovimientoResponse(
                movimiento.getId(),
                movimiento.getTipo(),
                movimiento.getConcepto(),
                movimiento.getImporte(),
                movimiento.getFecha(),
                sobre != null ? sobre.getId() : null,
                sobre != null ? sobre.getNombre() : null,
                TiempoNegocio.horaMadrid(movimiento.getFechaCreacion()));
    }
}
