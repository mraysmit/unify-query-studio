package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.Problem;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import java.util.Map;

@Provider
public class TargetProblemMapper implements ExceptionMapper<Problem> {
    @Override
    public Response toResponse(Problem problem) {
        return Response.status(status(problem.reason)).entity(Map.of("message", problem.getMessage())).build();
    }

    static int status(Problem.Reason reason) {
        return switch (reason) {
            case INVALID_INPUT -> 400;
            case NOT_FOUND -> 404;
            case FORBIDDEN -> 403;
            case CONFLICT -> 409;
        };
    }
}
