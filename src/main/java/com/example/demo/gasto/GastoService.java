
package com.example.demo.gasto;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.gasto.dto.GastoRecurrenteEjecucionIntentoResponse;
import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.gasto.dto.GastoResponse;
import com.example.demo.presupuesto.ValidadorPresupuestoSobre;
import com.example.demo.recurrente.MotivoFalloRecurrente;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
import com.example.demo.temporal.TiempoNegocio;
import com.example.demo.usuario.BloqueoFinancieroUsuario;
import com.example.demo.usuario.Usuario;

import jakarta.persistence.EntityManager;

@Service
public class GastoService {

    private final GastoRepository gastoRepository;
    private final BloqueoFinancieroUsuario bloqueoFinanciero;
    private final SobreRepository sobreRepository;
    private final EntityManager entityManager;
    private final GastoRecurrenteEjecucionIntentoRepository intentoRepository;
    private final ValidadorPresupuestoSobre validadorPresupuestoSobre;
    private final GastoRecurrenteEjecucionService ejecuciones;
    private final TiempoNegocio tiempo;

    public GastoService(
            GastoRepository gastoRepository,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            EntityManager entityManager,
            SobreRepository sobreRepository,
            GastoRecurrenteEjecucionIntentoRepository intentoRepository,
            ValidadorPresupuestoSobre validadorPresupuestoSobre,
            GastoRecurrenteEjecucionService ejecuciones,
            TiempoNegocio tiempo) {
        this.tiempo = tiempo;

        this.gastoRepository = gastoRepository;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.entityManager = entityManager;
        this.sobreRepository = sobreRepository;
        this.intentoRepository = intentoRepository;
        this.validadorPresupuestoSobre = validadorPresupuestoSobre;
        this.ejecuciones = ejecuciones;
    }

    @Transactional(readOnly = true)
    public List<GastoResponse> listarGastos(Long usuarioId) {

        return convertirListado(usuarioId,
                gastoRepository.findAllByUsuario_IdAndActivoTrueOrderByFechaCreacionAsc(usuarioId));
    }

    @Transactional(readOnly = true)
    public List<GastoResponse> listarGastosPorSobre(Long usuarioId, Long sobreId) {

        sobreRepository
                .findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        return convertirListado(usuarioId,
                gastoRepository.findAllByUsuario_IdAndSobre_IdAndActivoTrueOrderByFechaCreacionAsc(
                        usuarioId, sobreId));
    }

    @Transactional
    public GastoResponse crearGasto(Long usuarioId, GastoRequest request) {

        Usuario usuario = bloqueoFinanciero.bloquear(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Usuario no encontrado"));
        var referencia = tiempo.referencia();

        Sobre sobre = sobreRepository
                .findByIdAndUsuario_Id(request.sobreId(), usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        validadorPresupuestoSobre.validarGastoRecurrente(
                usuarioId,
                sobre,
                null,
                request.importe());

        GastoRecurrente gasto = new GastoRecurrente();
        gasto.setFechaCreacion(referencia.instante());
        gasto.setFechaAltaNegocio(referencia.fecha());
        gasto.setUsuario(usuario);
        gasto.setSobre(sobre);
        gasto.setActivo(true);
        gasto.setDiaMes(request.diaMes());
        gasto.setImporte(request.importe());
        gasto.setNombre(request.nombre());

        GastoRecurrente guardado = gastoRepository.save(gasto);

        entityManager.refresh(guardado);

        return convertirAResponse(guardado, null);
    }

    @Transactional
    public GastoResponse actualizarGasto(
            Long usuarioId,
            Long gastoId,
            GastoRequest request) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate hoy = tiempo.hoy();
        GastoRecurrente gasto = gastoRepository
                .findByIdAndUsuario_IdAndActivoTrue(gastoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Gasto no encontrado"));

        Sobre sobre = sobreRepository
                .findByIdAndUsuario_Id(request.sobreId(), usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        validadorPresupuestoSobre.validarGastoRecurrente(
                usuarioId,
                sobre,
                gastoId,
                request.importe());

        ejecuciones.materializarVencidas(gasto, hoy);
        gasto.iniciarVigenciaDeCambios(hoy.plusDays(1));

        gasto.setNombre(request.nombre());
        gasto.setImporte(request.importe());
        gasto.setDiaMes(request.diaMes());
        gasto.setSobre(sobre);

        GastoRecurrente actualizado = gastoRepository.save(gasto);

        return convertirConUltimoCargo(usuarioId, actualizado);
    }

    @Transactional(readOnly = true)
    public GastoResponse obtenerGasto(Long usuarioId, Long gastoId) {

        GastoRecurrente gasto = gastoRepository
                .findByIdAndUsuario_IdAndActivoTrue(gastoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Gasto no encontrado"));

        return convertirConUltimoCargo(usuarioId, gasto);
    }

    @Transactional
    public GastoResponse desactivarGasto(Long usuarioId, Long gastoId) {

        bloqueoFinanciero.bloquear(usuarioId);
        LocalDate hoy = tiempo.hoy();
        GastoRecurrente gasto = gastoRepository
                .findByIdAndUsuario_IdAndActivoTrue(gastoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Gasto no encontrado"));

        ejecuciones.materializarVencidas(gasto, hoy);
        gasto.setActivo(false);

        GastoRecurrente desactivado = gastoRepository.save(gasto);

        return convertirConUltimoCargo(usuarioId, desactivado);
    }

    @Transactional(readOnly = true)
    public List<GastoRecurrenteEjecucionIntentoResponse> consultarHistorial(
            Long usuarioId,
            Long gastoId) {

        boolean perteneceAlUsuario =
                gastoRepository.existsByIdAndUsuario_Id(gastoId, usuarioId);

        if (!perteneceAlUsuario) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Gasto no encontrado");
        }

        return intentoRepository
                .findAllByGastoRecurrenteIdOrderByFechaIntentoAsc(gastoId)
                .stream()
                .map(intento -> {
                    GastoRecurrenteEjecucion ejecucion = intento.getEjecucion();

                    return new GastoRecurrenteEjecucionIntentoResponse(
                            intento.getId(),
                            ejecucion.getId(),
                            ejecucion.getPeriodo(),
                            ejecucion.getFechaProgramada(),
                            ejecucion.getNombre(),
                            ejecucion.getImporte(),
                            TiempoNegocio.horaMadrid(intento.getFechaIntento()),
                            intento.getResultado(),
                            intento.getResultado() == ResultadoGastoRecurrenteIntento.FALLIDO
                                    ? MotivoFalloRecurrente.proyectarGastoFallido(intento.getError()).mensaje()
                                    : null);
                })
                .toList();
    }

    private List<GastoResponse> convertirListado(Long usuarioId, List<GastoRecurrente> gastos) {
        if (gastos.isEmpty()) {
            return List.of();
        }

        var ids = gastos.stream().map(GastoRecurrente::getId).toList();
        var fechas = gastoRepository.buscarFechasUltimoCargo(usuarioId, ids).stream()
                .collect(Collectors.toMap(GastoRepository.FechaUltimoCargo::getGastoId,
                        GastoRepository.FechaUltimoCargo::getFecha));
        return gastos.stream()
                .map(gasto -> convertirAResponse(gasto, fechas.get(gasto.getId())))
                .toList();
    }

    private GastoResponse convertirConUltimoCargo(Long usuarioId, GastoRecurrente gasto) {
        LocalDate fecha = gastoRepository.buscarFechasUltimoCargo(usuarioId, List.of(gasto.getId())).stream()
                .findFirst()
                .map(GastoRepository.FechaUltimoCargo::getFecha)
                .orElse(null);
        return convertirAResponse(gasto, fecha);
    }

    private GastoResponse convertirAResponse(GastoRecurrente gasto, LocalDate ultimaEjecucion) {

        return new GastoResponse(
                gasto.getId(),
                gasto.getNombre(),
                gasto.getImporte(),
                gasto.getDiaMes(),
                gasto.getSobre().getId(),
                gasto.getSobre().getNombre(),
                gasto.isActivo(),
                ultimaEjecucion,
                TiempoNegocio.horaMadrid(gasto.getFechaCreacion()));
    }
}
