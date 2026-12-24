package dev.mars.querystudio.server.infrastructure;

import dev.mars.querystudio.engine.dialects.DialectSupport;
import io.agroal.api.AgroalDataSource;
import io.agroal.api.security.NamePrincipal;
import io.agroal.api.security.SimplePassword;
import io.agroal.api.configuration.supplier.AgroalDataSourceConfigurationSupplier;
import jakarta.enterprise.context.ApplicationScoped;

import java.sql.SQLException;
import java.time.Duration;
import java.util.Map;

@ApplicationScoped
public class PoolFactory {
    public AgroalDataSource create(int maxSize, Duration timeout, String url, DialectSupport dialect, Map<String, String> properties) throws SQLException {
        return AgroalDataSource.from(new AgroalDataSourceConfigurationSupplier()
                .connectionPoolConfiguration(pool -> pool
                        .maxSize(maxSize)
                        .acquisitionTimeout(timeout)
                        .connectionFactoryConfiguration(factory -> {
                            factory.jdbcUrl(url);
                            properties.forEach((key, value) -> {
                                switch (key) {
                                    case "user" -> factory.principal(new NamePrincipal(value));
                                    case "password" -> factory.credential(new SimplePassword(value));
                                    default -> factory.jdbcProperty(key, value);
                                }
                            });
                            dialect.readOnly().forEach((key, value) ->
                                    factory.jdbcProperty(key.toString(), value.toString()));
                            return factory;
                        })));
    }
}
