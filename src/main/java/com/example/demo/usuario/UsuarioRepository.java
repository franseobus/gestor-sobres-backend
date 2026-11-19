package com.example.demo.usuario;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface UsuarioRepository extends JpaRepository<Usuario, Long> {

  Optional<Usuario> findByEmail(String email);

  boolean existsByEmail(String Email);

  @Query("SELECT u.id FROM Usuario u ORDER BY u.id")
  List<Long> buscarIdsOrdenados();
}
