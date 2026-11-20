package com.example.demo.validacion;

import java.nio.charset.StandardCharsets;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class LongitudMaximaUtf8Validator implements ConstraintValidator<LongitudMaximaUtf8, String> {
    private int max;

    @Override
    public void initialize(LongitudMaximaUtf8 restriccion) {
        max = restriccion.max();
    }

    @Override
    public boolean isValid(String valor, ConstraintValidatorContext contexto) {
        return valor == null || valor.getBytes(StandardCharsets.UTF_8).length <= max;
    }
}
