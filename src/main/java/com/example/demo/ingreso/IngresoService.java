
package com.example.demo.ingreso;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.ingreso.dto.ActualizarIngresoRequest;
import com.example.demo.ingreso.dto.DesactivarIngresoRequest;
import com.example.demo.ingreso.dto.IngresoRequest;
import com.example.demo.ingreso.dto.IngresoResponse;
import com.example.demo.ingreso.dto.ReduccionPresupuestoRequest;
import com.example.demo.presupuesto.AsignacionMensualService;
import com.example.demo.presupuesto.ValidadorPresupuestoSobre;
import com.example.demo.recurrente.DiagnosticoFalloRecurrente;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.BloqueoFinancieroUsuario;
import com.example.demo.usuario.Usuario;

@Service
public class IngresoService {

    private static final Logger logger = LoggerFactory.getLogger(IngresoService.class);

    private final IngresoRepository ingresoRepository;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final IngresoRecurrenteEjecucionService ejecucionService;
    private final SobreRepository sobreRepository;
    private final AsignacionMensualService asignacionMensualService;
    private final ValidadorPresupuestoSobre validadorPresupuestoSobre;
    private final TransactionTemplate transaccion;
    private final TiempoNegocio tiempo;

    public IngresoService(
            IngresoRepository ingresoRepository,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            IngresoRecurrenteEjecucionService ejecucionService,
            SobreRepository sobreRepository,
            AsignacionMensualService asignacionMensualService,
            ValidadorPresupuestoSobre validadorPresupuestoSobre,
            PlatformTransactionManager gestorTransacciones,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

        this.ingresoRepository = ingresoRepository;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.ejecucionService = ejecucionService;
        this.sobreRepository = sobreRepository;
        this.asignacionMensualService = asignacionMensualService;
        this.validadorPresupuestoSobre = validadorPresupuestoSobre;
        this.transaccion = new TransactionTemplate(gestorTransacciones);
    }

    @Transactional(readOnly = true)
    public List<IngresoResponse> listarIngresos(Long usuarioId) {

        return ingresoRepository
                .findAllByUsuario_IdAndActivoTrueOrderByFechaCreacionAsc(usuarioId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    /**
     * Crea un ingreso recurrente y genera su primera obligación.
     *
     * La configuración y su obligación inicial se confirman juntas.
     * El intento de ejecución comienza después, en su propia transacción.
     *
     * Si el primer intento falla, el ingreso y su obligación
     * permanecen guardados para poder reintentarlos posteriormente.
     */
    @Transactional(propagation = Propagation.NEVER)
    public IngresoResponse crearIngreso(
            Long usuarioId,
            IngresoRequest request) {

        var alta = transaccion.execute(estado -> {
            Usuario usuario = bloqueoFinanciero.bloquear(usuarioId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND, "Usuario no encontrado"));

            var referencia = tiempo.referencia();
            IngresoRecurrente ingreso = new IngresoRecurrente();
            ingreso.setFechaCreacion(referencia.instante());
            ingreso.setFechaAltaNegocio(referencia.fecha());
            ingreso.setUsuario(usuario);
            ingreso.setNombre(request.nombre());
            ingreso.setImporte(request.importe());
            ingreso.setDiaMes((short) 1);
            ingreso.setActivo(true);
            Long ingresoId = ingresoRepository.save(ingreso).getId();
            LocalDate fechaEjecucion = referencia.fecha();
            Long ejecucionId = ejecucionService.generarObligacionInicial(ingresoId, fechaEjecucion);
            return new AltaIngreso(ingresoId, ejecucionId, fechaEjecucion);
        });

        if (ejecucionService.procesarEjecucionInicial(alta.ejecucionId(), alta.fechaEjecucion())) {
            try {
                asignacionMensualService.procesarAsignacionesMensuales(usuarioId);
            } catch (RuntimeException ex) {
                // El abono ya está confirmado. Las asignaciones pendientes pueden completarse más adelante.
                DiagnosticoFalloRecurrente.registrar(logger, "asignaciones_tras_alta_ingreso", alta.ejecucionId(), ex);
            }
        }

        IngresoRecurrente resultado = ingresoRepository.findById(alta.ingresoId())
                .orElseThrow(() -> new IllegalStateException(
                        "No se encontró el ingreso recurrente recién creado."));

        return convertirAResponse(resultado);
    }

    @Transactional
    public IngresoResponse actualizarIngreso(
            Long usuarioId,
            Long ingresoId,
            ActualizarIngresoRequest request) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate hoy = tiempo.hoy();
        IngresoRecurrente ingreso = ingresoRepository
                .findByIdAndUsuario_Id(ingresoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Ingreso no encontrado"));

        BigDecimal ingresosProyectados =
                ingresoRepository.sumarImportesActivosPorUsuario(usuarioId);

        // Si está activo, sustituimos su importe en el total.
        // Si está inactivo, su modificación no afecta al total.
        if (ingreso.isActivo()) {
            ingresosProyectados = ingresosProyectados
                    .subtract(ingreso.getImporte())
                    .add(request.importe());
        }

        boolean hayReducciones = ajustarPresupuestos(
                usuarioId,
                ingresosProyectados,
                request.reduccionesPresupuesto());

        ejecucionService.materializarVencidas(ingreso, hoy);
        ingreso.iniciarVigenciaDeCambios(hoy.plusDays(1));
        ingreso.setNombre(request.nombre());
        ingreso.setImporte(request.importe());

        IngresoRecurrente actualizado = ingresoRepository.save(ingreso);

        // Si hemos reducido presupuestos, recalculamos las
        // asignaciones pendientes respetando las prioridades.
        if (hayReducciones) {
            asignacionMensualService.procesarAsignacionesConFecha(usuarioId, hoy);
        }

        return convertirAResponse(actualizado);
    }

    @Transactional(readOnly = true)
    public IngresoResponse obtenerIngreso(
            Long usuarioId,
            Long ingresoId) {

        IngresoRecurrente ingreso = ingresoRepository
                .findByIdAndUsuario_Id(ingresoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Ingreso no encontrado"));

        return convertirAResponse(ingreso);
    }

    @Transactional
    public IngresoResponse desactivarIngreso(
            Long usuarioId,
            Long ingresoId,
            DesactivarIngresoRequest request) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate hoy = tiempo.hoy();
        IngresoRecurrente ingreso = ingresoRepository
                .findByIdAndUsuario_Id(ingresoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Ingreso no encontrado"));

        BigDecimal ingresosProyectados =
                ingresoRepository.sumarImportesActivosPorUsuario(usuarioId);

        // Solo descontamos el importe si el ingreso estaba activo.
        if (ingreso.isActivo()) {
            ingresosProyectados = ingresosProyectados
                    .subtract(ingreso.getImporte());
        }

        boolean hayReducciones = ajustarPresupuestos(
                usuarioId,
                ingresosProyectados,
                request.reduccionesPresupuesto());

        ejecucionService.materializarVencidas(ingreso, hoy);
        ingreso.setActivo(false);

        IngresoRecurrente desactivado = ingresoRepository.save(ingreso);

        if (hayReducciones) {
            asignacionMensualService.procesarAsignacionesConFecha(usuarioId, hoy);
        }

        return convertirAResponse(desactivado);
    }

    /**
     * Comprueba si los presupuestos mensuales de los sobres activos
     * superan los ingresos recurrentes proyectados.
     *
     * Si es necesario reducirlos, valida las reducciones indicadas
     * por el usuario y las aplica sin modificar los saldos reales.
     *
     * @return true si se han aplicado reducciones presupuestarias.
     */
    private boolean ajustarPresupuestos(
            Long usuarioId,
            BigDecimal ingresosProyectados,
            List<ReduccionPresupuestoRequest> reducciones) {

        List<Sobre> sobresActivos = sobreRepository
                .findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(usuarioId);

        BigDecimal totalPresupuestos = sobresActivos.stream()
                .map(Sobre::getPresupuestoMensual)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal reduccionNecesaria = totalPresupuestos
                .subtract(ingresosProyectados)
                .max(BigDecimal.ZERO);

        BigDecimal totalReducciones = BigDecimal.ZERO;

        Set<Long> sobresIncluidos = new HashSet<>();

        List<AjusteSobre> ajustes = new ArrayList<>();

        for (ReduccionPresupuestoRequest reduccion : reducciones) {

            if (!sobresIncluidos.add(reduccion.sobreId())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "No puedes indicar el mismo sobre más de una vez");
            }

            Sobre sobre = sobreRepository
                    .findByIdAndUsuario_Id(reduccion.sobreId(), usuarioId)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Uno de los sobres indicados no existe"));

            if (!sobre.isActivo()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "No puedes reducir el presupuesto de un sobre inactivo");
            }

            if (reduccion.importe().compareTo(sobre.getPresupuestoMensual()) > 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "La reducción supera el presupuesto mensual actual del sobre "
                                + sobre.getNombre());
            }

            totalReducciones = totalReducciones.add(reduccion.importe());

            BigDecimal nuevoPresupuesto = sobre.getPresupuestoMensual().subtract(reduccion.importe());
            ajustes.add(new AjusteSobre(sobre, nuevoPresupuesto));
        }

        // La suma debe coincidir exactamente con la reducción necesaria.
        if (totalReducciones.compareTo(reduccionNecesaria) != 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Las reducciones presupuestarias deben sumar exactamente "
                            + reduccionNecesaria.toPlainString()
                            + " €");
        }

        for (AjusteSobre ajuste : ajustes) {
            validadorPresupuestoSobre.validarPresupuestoMensual(
                    usuarioId, ajuste.sobre().getId(), ajuste.nuevoPresupuesto());
        }

        for (AjusteSobre ajuste : ajustes) {
            ajuste.sobre().setPresupuestoMensual(ajuste.nuevoPresupuesto());
        }

        if (!ajustes.isEmpty()) {
            sobreRepository.saveAll(
                    ajustes.stream()
                            .map(AjusteSobre::sobre)
                            .toList());
        }

        return reduccionNecesaria.compareTo(BigDecimal.ZERO) > 0;
    }

    private record AjusteSobre(
            Sobre sobre,
            BigDecimal nuevoPresupuesto) {
    }

    private record AltaIngreso(Long ingresoId, Long ejecucionId, LocalDate fechaEjecucion) {
    }

    private IngresoResponse convertirAResponse(IngresoRecurrente ingreso) {

        return new IngresoResponse(
                ingreso.getId(),
                ingreso.getNombre(),
                ingreso.getImporte(),
                ingreso.getDiaMes(),
                ingreso.isActivo(),
                TiempoNegocio.horaMadrid(ingreso.getFechaCreacion()));
    }
}

