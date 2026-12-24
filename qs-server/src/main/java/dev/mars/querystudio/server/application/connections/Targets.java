package dev.mars.querystudio.server.application.connections;

import dev.mars.querystudio.server.application.library.RequestScope;
import dev.mars.querystudio.engine.dialects.DialectSupport;
import org.apache.calcite.schema.SchemaPlus;
import java.util.Set;

public interface Targets {
    interface Target {
        String id();
        DialectSupport dialect();
    }
    Target target(RequestScope scope, String id);
    Target runnable(RequestScope scope, String id);
    Set<String> usable(RequestScope scope);
    Personal.ConnectionInfo describe(RequestScope scope, String id);
    SchemaPlus schema(Target target);
}
