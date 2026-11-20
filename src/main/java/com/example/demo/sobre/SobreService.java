
package com.example.demo.sobre;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.gasto.EstadoGastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrente;
import com.example.demo.gasto.GastoRecurrenteEjecucion;
import com.example.demo.gasto.GastoRecurrenteEjecucionRepository;
import com.example.demo.gasto.GastoRecurrenteEjecucionService;
import com.example.demo.gasto.GastoRepository;
import com.example.demo.ingreso.IngresoRepository;
import com.example.demo.movimiento.MovimientoRepository;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.MovimientoPresupuestoService;
import com.example.demo.presupuesto.ValidadorPresupuestoSobre;
import com.example.demo.presupuesto.dto.AsignarPresupuestoRequest;
import com.example.demo.presupuesto.dto.RetirarPresupuestoRequest;
import com.example.demo.recurrente.EvidenciaRecurrencia;
import com.example.demo.sobre.dto.ActualizarSobreRequest;
import com.example.demo.sobre.dto.CrearSobreRequest;
import com.example.demo.sobre.dto.SobreResponse;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.BloqueoFinancieroUsuario;
import com.example.demo.usuario.Usuario;

@Service
public class SobreService {

    private final SobreRepository sobreRepository;
    private final IngresoRepository ingresoRepository;
    private final MovimientoPresupuestoService movimientoPresupuestoService;
    private final GastoRepository gastoRepository;
    private final GastoRecurrenteEjecucionRepository ejecucionRepository;
    private final AsignacionMensualService asignacionMensualService;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final ValidadorPresupuestoSobre validadorPresupuestoSobre;
    private final GastoRecurrenteEjecucionService ejecucionesGasto;
    private final MovimientoRepository movimientoRepository;
    private final TiempoNegocio tiempo;

    public SobreService(
            SobreRepository sobreRepository,
            IngresoRepository ingresoRepository,
            MovimientoPresupuestoService movimientoPresupuestoService,
            GastoRepository gastoRepository,
            GastoRecurrenteEjecucionRepository ejecucionRepository,
            AsignacionMensualService asignacionMensualService,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            ValidadorPresupuestoSobre validadorPresupuestoSobre,
            GastoRecurrenteEjecucionService ejecucionesGasto,
            MovimientoRepository movimientoRepository,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

        this.sobreRepository = sobreRepository;
        this.ingresoRepository = ingresoRepository;
        this.movimientoPresupuestoService = movimientoPresupuestoService;
        this.gastoRepository = gastoRepository;
        this.ejecucionRepository = ejecucionRepository;
        this.asignacionMensualService = asignacionMensualService;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.validadorPresupuestoSobre = validadorPresupuestoSobre;
        this.ejecucionesGasto = ejecucionesGasto;
        this.movimientoRepository = movimientoRepository;
    }

    @Transactional(readOnly = true)
    public List<SobreResponse> listarSobres(Long usuarioId) {
        return sobreRepository.findAllByUsuario_IdOrderByIdAsc(usuarioId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public SobreResponse obtenerSobre(Long usuarioId, Long sobreId) {
        Sobre sobre = buscarSobreDelUsuario(sobreId, usuarioId);
        return convertirAResponse(sobre);
    }

    @Transactional
    public SobreResponse crearSobre(Long usuarioId, CrearSobreRequest request) {

        Usuario usuario = bloqueoFinanciero.bloquear(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Usuario no encontrado"));
        LocalDate hoy = tiempo.hoy();

        BigDecimal presupuestoMensual = request.presupuestoMensual() != null
                ? request.presupuestoMensual()
                : BigDecimal.ZERO;

        validarPresupuestoGlobal(
                usuarioId, null, true, presupuestoMensual);

        Sobre sobre = new Sobre();
        sobre.setUsuario(usuario);
        sobre.setNombre(request.nombre());
        sobre.setDescripcion(request.descripcion());
        sobre.setIcono(request.icono());
        sobre.setColor(request.color());
        sobre.setPresupuestoMensual(presupuestoMensual);
        sobre.setPrioridad(request.prioridad() != null
                ? request.prioridad() : 2);
        sobre.setActivo(true);
        sobre.setFechaCreacion(tiempo.instante());

        Sobre sobreGuardado = sobreRepository.save(sobre);

        BigDecimal importeInicial = request.importeAsignacionInicial() != null
                ? request.importeAsignacionInicial()
                : BigDecimal.ZERO;

        if (importeInicial.compareTo(BigDecimal.ZERO) > 0) {

            AsignarPresupuestoRequest asignacion =
                    new AsignarPresupuestoRequest(
                            sobreGuardado.getId(),
                            importeInicial,
                            "Asignación inicial: " + sobreGuardado.getNombre());

            movimientoPresupuestoService.asignar(usuarioId, asignacion, hoy);
        }

        asignacionMensualService.procesarAsignacionesConFecha(usuarioId, hoy);

        return convertirAResponse(sobreGuardado);
    }

    /**
     * Actualiza los datos de un sobre sin modificar su estado activo.
     * Un sobre desactivado no puede reactivarse mediante esta operación.
     */
    @Transactional
    public SobreResponse actualizarSobre(
            Long usuarioId,
            Long sobreId,
            ActualizarSobreRequest request) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate hoy = tiempo.hoy();
        Sobre sobre = buscarSobreDelUsuario(sobreId, usuarioId);

        boolean activo = sobre.isActivo();

        BigDecimal nuevoPresupuesto = request.presupuestoMensual() != null
                ? request.presupuestoMensual()
                : sobre.getPresupuestoMensual();

        validarPresupuestoGlobal(
                usuarioId,
                sobreId,
                activo,
                nuevoPresupuesto);

        if (activo) {
            validadorPresupuestoSobre.validarPresupuestoMensual(
                    usuarioId,
                    sobreId,
                    nuevoPresupuesto);
        }

        sobre.setNombre(request.nombre());
        sobre.setDescripcion(request.descripcion());
        sobre.setIcono(request.icono());
        sobre.setColor(request.color());
        sobre.setPrioridad(request.prioridad());

        Sobre sobreActualizado;

        if (activo
                && nuevoPresupuesto.compareTo(sobre.getPresupuestoMensual()) != 0) {

            asignacionMensualService.actualizarPresupuestoMensual(
                    usuarioId,
                    sobreId,
                    nuevoPresupuesto, hoy);

            sobreActualizado = sobreRepository.save(sobre);

        } else {

            sobre.setPresupuestoMensual(nuevoPresupuesto);
            sobreActualizado = sobreRepository.save(sobre);
        }

        return convertirAResponse(sobreActualizado);
    }

    /**
     * Desactiva un sobre.
     *
     * Desactiva sus gastos recurrentes, cancela sus obligaciones pendientes
     * y devuelve su saldo real disponible al dinero sin asignar.
     */
    @Transactional
    public SobreResponse desactivarSobre(Long usuarioId, Long sobreId) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate hoy = tiempo.hoy();
        Sobre sobre = buscarSobreDelUsuario(sobreId, usuarioId);

        if (!sobre.isActivo()) {
            throw new IllegalArgumentException(
                    "El sobre ya está desactivado");
        }

        // 1. Bloqueamos los gastos recurrentes activos del sobre.
        List<GastoRecurrente> gastosActivos = gastoRepository
                .findAllByUsuario_IdAndSobre_IdAndActivoTrueOrderByFechaCreacionAsc(
                        usuarioId, sobreId);

        gastosActivos.forEach(gasto -> ejecucionesGasto.materializarVencidas(gasto, hoy));

        // 3. Cancelamos las obligaciones que todavía estén pendientes.
        cancelarObligacionesPendientes(usuarioId, sobreId);

        // 4. Consultamos el saldo real del sobre.
        BigDecimal saldoSobre = movimientoPresupuestoService
                .consultarSaldoSobre(usuarioId, sobreId);

        if (saldoSobre.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException(
                    "No se puede desactivar el sobre porque su saldo es negativo");
        }

        // 5. Devolvemos el saldo al dinero sin asignar.
        if (saldoSobre.compareTo(BigDecimal.ZERO) > 0) {

            RetirarPresupuestoRequest retirada =
                    new RetirarPresupuestoRequest(
                            sobreId,
                            saldoSobre,
                            "Devolución por desactivación del sobre: "
                                    + sobre.getNombre());

            movimientoPresupuestoService.retirar(usuarioId, retirada, hoy);
        }

        // 6. Marcamos el sobre como desactivado.
        gastosActivos.forEach(gasto -> gasto.setActivo(false));
        gastoRepository.saveAll(gastosActivos);
        sobre.setActivo(false);

        Sobre sobreDesactivado = sobreRepository.save(sobre);

        return convertirAResponse(sobreDesactivado);
    }

    /**
     * Cancela todas las obligaciones pendientes asociadas al sobre.
     * Las obligaciones ejecutadas se conservan intactas.
     */
    private void cancelarObligacionesPendientes(
            Long usuarioId,
            Long sobreId) {

        List<GastoRecurrenteEjecucion> obligacionesPendientes =
                ejecucionRepository
                        .findAllBySobre_IdAndGastoRecurrente_Usuario_IdAndEstadoIn(
                                sobreId,
                                usuarioId,
                                List.of(EstadoGastoRecurrenteEjecucion.PENDIENTE,
                                        EstadoGastoRecurrenteEjecucion.PENDIENTE_REVISION));

        var fechaCancelacion = tiempo.instante();

        for (GastoRecurrenteEjecucion ejecucion : obligacionesPendientes) {
            if (ejecucion.getEstado() == EstadoGastoRecurrenteEjecucion.PENDIENTE_REVISION
                    && hayEvidenciaDeOtroSobre(ejecucion)) {
                continue;
            }
            ejecucion.setEstado(
                    EstadoGastoRecurrenteEjecucion.CANCELADO);

            ejecucion.setFechaCancelacion(fechaCancelacion);
        }

        ejecucionRepository.saveAll(obligacionesPendientes);
    }

    private boolean hayEvidenciaDeOtroSobre(GastoRecurrenteEjecucion ejecucion) {
        if (ejecucion.getMovimiento() != null
                && !EvidenciaRecurrencia.mismoSobre(ejecucion, ejecucion.getMovimiento())) {
            return true;
        }
        return movimientoRepository.findByGastoRecurrente_IdAndPeriodoRecurrente(
                        ejecucion.getGastoRecurrente().getId(), ejecucion.getPeriodo())
                .filter(movimiento -> EvidenciaRecurrencia.acreditaOrigen(ejecucion, movimiento))
                .filter(movimiento -> !EvidenciaRecurrencia.mismoSobre(ejecucion, movimiento))
                .isPresent();
    }

    /**
     * Comprueba que la suma de los presupuestos mensuales
     * de los sobres activos no supere la suma de los ingresos
     * recurrentes activos del usuario.
     */
    private void validarPresupuestoGlobal(
            Long usuarioId,
            Long sobreIdExcluir,
            boolean incluirPresupuestoNuevo,
            BigDecimal presupuestoNuevo) {

        List<Sobre> sobresActivos = sobreRepository
                .findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(
                        usuarioId);

        BigDecimal presupuestoTotal = sobresActivos.stream()
                .filter(sobre -> sobreIdExcluir == null
                        || !sobre.getId().equals(sobreIdExcluir))
                .map(Sobre::getPresupuestoMensual)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        if (incluirPresupuestoNuevo) {
            presupuestoTotal = presupuestoTotal.add(presupuestoNuevo);
        }

        BigDecimal ingresosRecurrentesActivos = ingresoRepository
                .sumarImportesActivosPorUsuario(usuarioId);

        if (presupuestoTotal.compareTo(ingresosRecurrentesActivos) > 0) {

            throw new IllegalArgumentException(
                    "La suma de los presupuestos mensuales de los sobres activos ("
                            + presupuestoTotal
                            + " €) supera la suma de los ingresos recurrentes activos ("
                            + ingresosRecurrentesActivos
                            + " €)");
        }
    }

    private Sobre buscarSobreDelUsuario(Long sobreId, Long usuarioId) {

        return sobreRepository.findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));
    }

    private SobreResponse convertirAResponse(Sobre sobre) {

        return new SobreResponse(
                sobre.getId(),
                sobre.getNombre(),
                sobre.getDescripcion(),
                sobre.getIcono(),
                sobre.getColor(),
                sobre.getPresupuestoMensual(),
                sobre.getPrioridad(),
                sobre.isActivo(),
                TiempoNegocio.horaMadrid(sobre.getFechaCreacion()));
    }
}

