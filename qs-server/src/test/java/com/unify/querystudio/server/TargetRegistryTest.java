package com.unify.querystudio.server;

import com.unify.querystudio.server.application.Problem;
import com.unify.querystudio.server.application.connections.TargetRegistry;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.*;

class TargetRegistryTest {
    @Test
    void distinguishExpiredAttemptsFromConflictsWithoutRequiringAnHttpAdapter() {
        var registry = new TargetRegistry<String>(() -> 0L, value -> {});
        var id = UUID.randomUUID();
        assertThatThrownBy(() -> registry.commit(id)).isInstanceOfSatisfying(Problem.class,
                error -> assertThat(error.reason).isEqualTo(Problem.Reason.NOT_FOUND));
        registry.begin(id);
        assertThatThrownBy(() -> registry.commit(id)).isInstanceOfSatisfying(Problem.class,
                error -> assertThat(error.reason).isEqualTo(Problem.Reason.CONFLICT));
    }

    @Test
    void expiryReleasesEveryPrivateTargetWithoutTouchingTheLiveOne() {
        var released = new ArrayList<String>();
        var clock = new AtomicLong();
        var registry = new TargetRegistry<String>(clock::get, released::add);
        var attempt = UUID.randomUUID();
        registry.stage(null, "old", "original");
        registry.begin(attempt);
        registry.stage(attempt, "old", "replacement");
        registry.stage(attempt, "other", "second");
        assertThat(registry.find(null, "old")).isEqualTo("original");
        assertThat(registry.find(attempt, "old")).isEqualTo("replacement");
        clock.set(600_001);
        registry.expire();
        assertThat(released).containsExactlyInAnyOrder("replacement", "second");
        assertThat(registry.commit(attempt)).isEqualTo("cancelled");
        assertThat(registry.find(null, "old")).isEqualTo("original");
        assertThat(registry.ids()).containsExactly("old");
        registry.close();
        assertThat(released).containsOnlyOnce("original", "replacement", "second");
    }

    @Test
    void aBatchOverTheLimitPublishesNothingAndALateStageCannotReviveACancelledAttempt() {
        var released = new ArrayList<String>();
        var registry = new TargetRegistry<String>(() -> 0L, released::add);
        for (int i = 0; i < 7; i++) registry.stage(null, "live" + i, "set" + i);
        var attempt = UUID.randomUUID();
        registry.begin(attempt);
        registry.stage(attempt, "new1", "one");
        registry.stage(attempt, "new2", "two");
        assertThatThrownBy(() -> registry.commit(attempt)).isInstanceOf(Problem.class);
        assertThat(registry.ids()).hasSize(7);
        assertThat(registry.cancel(attempt)).isEqualTo("cancelled");
        assertThat(released).containsExactlyInAnyOrder("one","two");
        assertThatThrownBy(() -> registry.stage(attempt, "new3", "late")).isInstanceOf(Problem.class);
    }
}
