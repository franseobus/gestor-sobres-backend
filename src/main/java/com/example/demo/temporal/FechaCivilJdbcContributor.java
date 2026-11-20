package com.example.demo.temporal;

import java.sql.Types;

import org.hibernate.boot.model.TypeContributions;
import org.hibernate.boot.model.TypeContributor;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.type.descriptor.jdbc.LocalDateJdbcType;

public final class FechaCivilJdbcContributor implements TypeContributor {

    @Override
    public void contribute(TypeContributions tipos, ServiceRegistry servicios) {
        // DATE también se resuelve por metadatos JDBC al ejecutar proyecciones nativas.
        tipos.getTypeConfiguration().getJdbcTypeRegistry().addDescriptor(Types.DATE, LocalDateJdbcType.INSTANCE);
    }
}
