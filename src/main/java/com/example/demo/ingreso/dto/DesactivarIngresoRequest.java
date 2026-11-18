
package com.example.demo.ingreso.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

public record DesactivarIngresoRequest(

    @NotNull(message = "Debes indicar las reducciones presupuestarias")
    List<@Valid ReduccionPresupuestoRequest> reduccionesPresupuesto

) {}
