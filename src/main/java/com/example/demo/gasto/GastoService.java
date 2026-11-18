
package com.example.demo.gasto;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.example.demo.gasto.dto.GastoRequest;
import com.example.demo.gasto.dto.GastoResponse;
import com.example.demo.gasto.dto.GastoRecurrenteEjecucionIntentoResponse;
import com.example.demo.sobre.Sobre;
import com.example.demo.sobre.SobreRepository;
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

    public GastoService(
            GastoRepository gastoRepository,
            BloqueoFinancieroUsuario bloqueoFinanciero,
            EntityManager entityManager,
            SobreRepository sobreRepository,
            GastoRecurrenteEjecucionIntentoRepository intentoRepository) {

        this.gastoRepository = gastoRepository;
        this.bloqueoFinanciero = bloqueoFinanciero;
        this.entityManager = entityManager;
        this.sobreRepository = sobreRepository;
        this.intentoRepository = intentoRepository;
    }

    @Transactional(readOnly = true)
    public List<GastoResponse> listarGastos(Long usuarioId) {

        return gastoRepository
                .findAllByUsuario_IdAndActivoTrueOrderByFechaCreacionAsc(usuarioId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<GastoResponse> listarGastosPorSobre(Long usuarioId, Long sobreId) {

        sobreRepository
                .findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        return gastoRepository
                .findAllByUsuario_IdAndSobre_IdAndActivoTrueOrderByFechaCreacionAsc(
                        usuarioId, sobreId)
                .stream()
                .map(this::convertirAResponse)
                .toList();
    }

    @Transactional
    public GastoResponse crearGasto(Long usuarioId, GastoRequest request) {

        Usuario usuario = bloqueoFinanciero.bloquear(usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Usuario no encontrado"));

        Sobre sobre = sobreRepository
                .findByIdAndUsuario_Id(request.sobreId(), usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        validarPresupuestoSobre(
                usuarioId,
                sobre.getId(),
                null,
                request.importe());

        GastoRecurrente gasto = new GastoRecurrente();
        gasto.setUsuario(usuario);
        gasto.setSobre(sobre);
        gasto.setActivo(true);
        gasto.setDiaMes(request.diaMes());
        gasto.setImporte(request.importe());
        gasto.setNombre(request.nombre());

        GastoRecurrente guardado = gastoRepository.save(gasto);

        entityManager.refresh(guardado);

        return convertirAResponse(guardado);
    }

    @Transactional
    public GastoResponse actualizarGasto(
            Long usuarioId,
            Long gastoId,
            GastoRequest request) {

        bloqueoFinanciero.bloquear(usuarioId);
        GastoRecurrente gasto = gastoRepository
                .findByIdAndUsuario_IdAndActivoTrue(gastoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Gasto no encontrado"));

        Sobre sobre = sobreRepository
                .findByIdAndUsuario_Id(request.sobreId(), usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        validarPresupuestoSobre(
                usuarioId,
                sobre.getId(),
                gastoId,
                request.importe());

        gasto.setNombre(request.nombre());
        gasto.setImporte(request.importe());
        gasto.setDiaMes(request.diaMes());
        gasto.setSobre(sobre);

        GastoRecurrente actualizado = gastoRepository.save(gasto);

        return convertirAResponse(actualizado);
    }

    @Transactional(readOnly = true)
    public GastoResponse obtenerGasto(Long usuarioId, Long gastoId) {

        GastoRecurrente gasto = gastoRepository
                .findByIdAndUsuario_IdAndActivoTrue(gastoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Gasto no encontrado"));

        return convertirAResponse(gasto);
    }

    @Transactional
    public GastoResponse desactivarGasto(Long usuarioId, Long gastoId) {

        bloqueoFinanciero.bloquear(usuarioId);
        GastoRecurrente gasto = gastoRepository
                .findByIdAndUsuario_IdAndActivoTrue(gastoId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Gasto no encontrado"));

        gasto.setActivo(false);

        GastoRecurrente desactivado = gastoRepository.save(gasto);

        return convertirAResponse(desactivado);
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
                            intento.getFechaIntento(),
                            intento.getResultado(),
                            intento.getError());
                })
                .toList();
    }

    private void validarPresupuestoSobre(
            Long usuarioId,
            Long sobreId,
            Long gastoIdExcluir,
            BigDecimal importeNuevo) {

        List<GastoRecurrente> gastosActivos = gastoRepository
                .findAllByUsuario_IdAndSobre_IdAndActivoTrueOrderByFechaCreacionAsc(
                        usuarioId, sobreId);

        BigDecimal totalGastos = gastosActivos.stream()
                .filter(gasto -> gastoIdExcluir == null
                        || !gasto.getId().equals(gastoIdExcluir))
                .map(GastoRecurrente::getImporte)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        totalGastos = totalGastos.add(importeNuevo);

        Sobre sobre = sobreRepository.findByIdAndUsuario_Id(sobreId, usuarioId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Sobre no encontrado"));

        if (!sobre.isActivo()) {
            throw new IllegalArgumentException(
                    "No se pueden asociar gastos periódicos a un sobre desactivado");
        }

        if (totalGastos.compareTo(sobre.getPresupuestoMensual()) > 0) {
            throw new IllegalArgumentException(
                    "Los gastos periódicos activos del sobre sumarían "
                    + totalGastos
                    + " €, superando su presupuesto mensual de "
                    + sobre.getPresupuestoMensual()
                    + " €");
        }
    }

    private GastoResponse convertirAResponse(GastoRecurrente gasto) {

        return new GastoResponse(
                gasto.getId(),
                gasto.getNombre(),
                gasto.getImporte(),
                gasto.getDiaMes(),
                gasto.getSobre().getId(),
                gasto.getSobre().getNombre(),
                gasto.isActivo(),
                gasto.getUltimaEjecucion(),
                gasto.getFechaCreacion());
    }
}
