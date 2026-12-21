package com.unify.querystudio.server.application.preview;

import com.unify.querystudio.server.application.library.RequestScope;
import org.junit.jupiter.api.Test;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RunsTest {
    @Test
    void onlyTheOriginatingProjectCanCancelAndCancelledRowsCannotBePublished() {
        var registry = new Runs();
        var origin = new RequestScope("alice", UUID.randomUUID().toString());
        var id = UUID.randomUUID().toString();
        assertThat(registry.reserve(id, origin)).isTrue();
        assertThat(registry.cancel(id, new RequestScope("alice", ""))).isFalse();
        assertThat(registry.cancel(id, new RequestScope("bob", origin.workspace()))).isFalse();
        assertThat(registry.cancel(id, origin)).isTrue();
        assertThat(registry.complete(id)).isFalse();
        registry.finished(id);
        assertThat(registry.cancel(id, origin)).isFalse();
        assertThat(registry.reserve(id, origin)).isTrue();
        assertThat(registry.complete(id)).isTrue();
        assertThat(registry.cancel(id, origin)).isFalse();
        registry.finished(id);
    }
}
