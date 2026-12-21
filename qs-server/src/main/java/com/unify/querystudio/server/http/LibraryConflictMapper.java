package com.unify.querystudio.server.http;

import com.unify.querystudio.server.application.library.QueryData;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

@Provider
public class LibraryConflictMapper implements ExceptionMapper<QueryData.Conflict> {
    @Override
    public Response toResponse(QueryData.Conflict exception) {
        return Response.status(409).build();
    }
}
