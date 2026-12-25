package me.glaremasters.guilds.guild;

import ch.jalu.configme.SettingsManager;
import me.glaremasters.guilds.arena.ArenaHandler;
import me.glaremasters.guilds.challenges.ChallengeHandler;
import me.glaremasters.guilds.cooldowns.CooldownHandler;
import me.glaremasters.guilds.database.PersistenceSnapshot;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

class PersistenceSnapshotCaptureConcurrencyTest {

    @Test
    void captureKeepsItsGuildSnapshotWhileThePublicMapChanges() throws Exception {
        GuildHandler handler = Mockito.spy(new GuildHandler((SettingsManager) null));
        Guild first = guild(1);
        Guild second = guild(2);
        Guild replacement = guild(3);
        handler.getGuilds().put(first.getId(), first);
        handler.getGuilds().put(second.getId(), second);

        CountDownLatch firstGuildStarted = new CountDownLatch(1);
        CountDownLatch continueCapture = new CountDownLatch(1);
        AtomicBoolean pauseOnce = new AtomicBoolean();
        doAnswer(invocation -> {
            Guild guild = invocation.getArgument(0);
            if (pauseOnce.compareAndSet(false, true)) {
                firstGuildStarted.countDown();
                if (!continueCapture.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("capture test was not released");
                }
            }
            return "guild-" + guild.getId();
        }).when(handler).captureSerializedGuild(any(Guild.class));

        ArenaHandler arenaHandler = Mockito.mock(ArenaHandler.class);
        when(arenaHandler.getArenas()).thenReturn(Collections.emptyList());
        ChallengeHandler challengeHandler = Mockito.mock(ChallengeHandler.class);
        when(challengeHandler.getChallenges()).thenReturn(Collections.emptySet());
        CooldownHandler cooldownHandler = Mockito.mock(CooldownHandler.class);
        when(cooldownHandler.latestCooldowns()).thenReturn(Collections.emptyList());

        FutureTask<PersistenceSnapshot> capture = new FutureTask<>(
            () -> PersistenceSnapshot.capture(handler, arenaHandler, challengeHandler, cooldownHandler));
        Thread captureThread = new Thread(capture);
        captureThread.start();
        try {
            assertTrue(firstGuildStarted.await(5, TimeUnit.SECONDS));
            synchronized (handler.getGuilds()) {
                handler.getGuilds().remove(second.getId());
                handler.getGuilds().put(replacement.getId(), replacement);
            }
        } finally {
            continueCapture.countDown();
        }

        PersistenceSnapshot snapshot = capture.get(5, TimeUnit.SECONDS);
        assertEquals(Set.of(first.getId().toString(), second.getId().toString()), snapshot.getGuilds().keySet());
    }

    private static Guild guild(long id) {
        return Guild.builder().id(new UUID(id, id)).name("guild-" + id).guildScore(new GuildScore()).build();
    }
}
