package com.unify.querystudio.server.application.connections;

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
    Target target(String id);
    Target runnable(String id);
    Set<String> usable();
    Personal.ConnectionInfo describe(String id);
    SchemaPlus schema(Target target);
}
