package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.connections.TargetRegistry;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import java.util.Map;

@Provider
public class TargetProblemMapper implements ExceptionMapper<TargetRegistry.Problem> {
    @Override
    public Response toResponse(TargetRegistry.Problem problem) {
        return Response.status(problem.status).entity(Map.of("message", problem.getMessage())).build();
    }
}
