package com.magmaguy.magmacore.match;

import org.bukkit.event.entity.EntityDamageEvent;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.*;

class BorderWarningTest extends MatchTestSupport {
    private final List<String> warnings = new ArrayList<>();

    private PlayerMock ongoing() {
        server.getLogger().addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                if (record.getMessage().contains("WORLD_BORDER")) warnings.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        TestMatch match = openMatch(settings -> settings.countdownSeconds(0));
        var alex = player("Alex");
        match.admit(List.of(alex));
        server.getScheduler().performTicks(1);
        return alex;
    }

    private void borderHit(PlayerMock player) {
        server.getPluginManager().callEvent(
                new EntityDamageEvent(player, EntityDamageEvent.DamageCause.WORLD_BORDER, 1));
    }

    @Test
    void aBorderThatWasWrongFromTheStartIsReportedOnce() {
        arena.getWorldBorder().setSize(10);
        var alex = ongoing();
        borderHit(alex);
        borderHit(alex);
        assertEquals(1, warnings.size());
    }

    @Test
    void aBorderTheMatchShrinksIsNotReported() {
        var alex = ongoing();
        arena.getWorldBorder().setSize(10);
        borderHit(alex);
        assertTrue(warnings.isEmpty(), () -> warnings.toString());
    }
}
