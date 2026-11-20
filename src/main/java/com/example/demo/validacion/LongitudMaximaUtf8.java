package com.example.demo.validacion;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

@Documented
@Constraint(validatedBy = LongitudMaximaUtf8Validator.class)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.ANNOTATION_TYPE, ElementType.TYPE_USE})
@Retention(RetentionPolicy.RUNTIME)
public @interface LongitudMaximaUtf8 {
    int max();

    String message() default "El valor no puede superar los {max} bytes en UTF-8";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
