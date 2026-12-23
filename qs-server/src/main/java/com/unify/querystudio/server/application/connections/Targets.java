package com.unify.querystudio.server.application.connections;

import com.unify.querystudio.server.application.library.RequestScope;
import com.unify.querystudio.dialects.DialectSupport;
import org.apache.calcite.schema.SchemaPlus;
import java.util.Set;

public interface Targets {
    interface Target {
        String id();
        DialectSupport dialect();
    }
    final class Unavailable extends RuntimeException {
        public Unavailable(Throwable cause) { super(cause); }
    }
    Target target(RequestScope scope, String id);
    Target runnable(RequestScope scope, String id);
    Set<String> usable(RequestScope scope);
    Personal.ConnectionInfo describe(RequestScope scope, String id);
    SchemaPlus schema(Target target);
}
