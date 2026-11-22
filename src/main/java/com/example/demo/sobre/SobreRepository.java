
package com.example.demo.sobre;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SobreRepository extends JpaRepository<Sobre, Long> {

    List<Sobre> findAllByUsuario_IdOrderByIdAsc(Long usuarioId);

    List<Sobre> findAllByUsuario_IdAndActivoTrueOrderByPrioridadAscIdAsc(Long usuarioId);

    Optional<Sobre> findByIdAndUsuario_Id(Long id, Long usuarioId);

    boolean existsByUsuario_IdAndActivoTrue(Long usuarioId);
}
