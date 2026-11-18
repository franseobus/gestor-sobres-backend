
package com.example.demo.ingreso;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IngresoRepository extends JpaRepository<IngresoRecurrente, Long> {

    List<IngresoRecurrente> findAllByUsuario_IdOrderByFechaCreacionAsc(Long usuarioId);

    List<IngresoRecurrente> findAllByUsuario_IdAndActivoTrueOrderByFechaCreacionAsc(Long usuarioId);

    boolean existsByIdAndUsuario_Id(Long id, Long usuarioId);

    Optional<IngresoRecurrente> findByIdAndUsuario_Id(Long id, Long usuarioId);

    @Query("SELECT i.usuario.id FROM IngresoRecurrente i WHERE i.id = :id")
    Optional<Long> buscarUsuarioId(@Param("id") Long id);

    @Query("SELECT DISTINCT i.usuario.id FROM IngresoRecurrente i WHERE i.activo = true ORDER BY i.usuario.id")
    List<Long> buscarUsuariosConIngresosActivos();

    @Query("""
        SELECT i
        FROM IngresoRecurrente i
        WHERE i.activo = true AND i.usuario.id = :usuarioId
        ORDER BY i.fechaCreacion ASC, i.id ASC
        """)
    List<IngresoRecurrente> buscarIngresosActivosOrdenados(@Param("usuarioId") Long usuarioId);

    @Query("""
        SELECT COALESCE(SUM(i.importe), 0)
        FROM IngresoRecurrente i
        WHERE i.usuario.id = :usuarioId
          AND i.activo = true
        """)
    BigDecimal sumarImportesActivosPorUsuario(@Param("usuarioId") Long usuarioId);
}
