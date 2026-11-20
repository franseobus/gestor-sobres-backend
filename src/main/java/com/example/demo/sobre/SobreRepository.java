package com.example.demo.sobre;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface SobreRepository extends JpaRepository<Sobre, Long> {

  List<Sobre> findAllByUsuario_IdOrderByIdAsc(Long usuarioId);

  List<Sobre> findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(Long usuarioId);
  
  default List<Sobre> findAllByUsuario_IdAndIdIn(Long usuarioId, Collection<Long> ids) {
    return ids.isEmpty() ? List.of() : buscarSobresPorIds(usuarioId, ids.toArray(Long[]::new));
  }

  @Query(value = """
      SELECT s.* FROM sobres s
      WHERE s.usuario_id = :usuarioId AND s.id = ANY(CAST(:ids AS bigint[]))
      """, nativeQuery = true)
  List<Sobre> buscarSobresPorIds(Long usuarioId, Long[] ids);

  @Query("""
      SELECT COALESCE(SUM(s.presupuestoMensual), 0)
      FROM Sobre s WHERE s.usuario.id = :usuarioId AND s.activo = true
        AND (:excluirId IS NULL OR s.id <> :excluirId)
      """)
  BigDecimal sumarPresupuestosActivos(Long usuarioId, Long excluirId);

  Optional<Sobre> findByIdAndUsuario_Id(Long id, Long usuarioId);
  
}
