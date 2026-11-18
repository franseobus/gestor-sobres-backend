
package com.example.demo.gasto;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GastoRepository extends JpaRepository<GastoRecurrente, Long> {

    List<GastoRecurrente>
            findAllByUsuario_IdOrderByFechaCreacionAsc(Long usuarioId);

    List<GastoRecurrente>
            findAllByUsuario_IdAndActivoTrueOrderByFechaCreacionAsc(
                    Long usuarioId);

    List<GastoRecurrente>
            findAllByUsuario_IdAndSobre_IdAndActivoTrueOrderByFechaCreacionAsc(
                    Long usuarioId,
                    Long sobreId);

    boolean existsByIdAndUsuario_Id(Long id, Long usuarioId);

    Optional<GastoRecurrente>
            findByIdAndUsuario_IdAndActivoTrue(Long id, Long usuarioId);

    @Query("SELECT DISTINCT g.usuario.id FROM GastoRecurrente g WHERE g.activo = true ORDER BY g.usuario.id")
    List<Long> buscarUsuariosConGastosActivos();

    @Query("""
            SELECT g
            FROM GastoRecurrente g
            JOIN FETCH g.sobre s
            WHERE g.activo = true AND g.usuario.id = :usuarioId
            ORDER BY s.prioridad ASC,
                     g.fechaCreacion ASC,
                     g.importe DESC,
                     g.id ASC
            """)
    List<GastoRecurrente> buscarGastosActivosOrdenados(@Param("usuarioId") Long usuarioId);
}
