package com.example.demo.usuario;

import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

@Service
public class BloqueoFinancieroUsuario {

  private final EntityManager entityManager;

  public BloqueoFinancieroUsuario(EntityManager entityManager) {
    this.entityManager = entityManager;
  }

  /**
   * Adquiere el bloqueo del usuario antes de leer fondos o bloquear sobres, movimientos,
   * configuraciones u obligaciones. Las llamadas delegadas participan en la misma transacción.
   * Los lotes deben procesar cada usuario en su propia transacción.
   * Si el usuario no existe, el llamador conserva su tratamiento habitual de ese caso.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public Optional<Usuario> bloquear(Long usuarioId) {
    return Optional.ofNullable(
        entityManager.find(Usuario.class, usuarioId, LockModeType.PESSIMISTIC_WRITE));
  }
}
