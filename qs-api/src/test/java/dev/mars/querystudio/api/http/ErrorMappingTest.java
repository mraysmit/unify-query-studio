package dev.mars.querystudio.api.http;

import dev.mars.querystudio.server.application.preview.PreviewService;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ErrorMappingTest {
    @Test
    void redirectsKeepTheirStatusAndLocation() {
        var location = URI.create("https://example.org/sign-in");
        try (var redirect = Response.seeOther(location).build()) {
            var response = new Errors().transport(new WebApplicationException(redirect));
            assertThat(response.getStatus()).isEqualTo(303);
            assertThat(response.getLocation()).isEqualTo(location);
        }
    }

    @Test
    void aCompletedPreviewCannotBeReportedAsAFailure() {
        var completed = new PreviewService.Result(PreviewService.Outcome.COMPLETED, null, List.of(), null, null);
        assertThatIllegalArgumentException().isThrownBy(() -> new Errors().of(completed))
                .withMessage("The run completed");
    }
}
