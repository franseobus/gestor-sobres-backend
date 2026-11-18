package com.example.demo.support;

import static java.util.concurrent.TimeUnit.SECONDS;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class EjecutorConcurrente implements AutoCloseable {

  private final ExecutorService ejecutor =
      Executors.newFixedThreadPool(2, Thread.ofPlatform().daemon().factory());

  public <T> Future<T> submit(Callable<T> tarea) {
    return ejecutor.submit(tarea);
  }

  @Override
  public void close() {
    ejecutor.shutdownNow();
    try {
      if (!ejecutor.awaitTermination(15, SECONDS)) {
        throw new AssertionError("Los hilos de la prueba no terminaron después de ser interrumpidos");
      }
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw new AssertionError("Interrupción al cerrar el ejecutor de pruebas", ex);
    }
  }
}
