package me.glaremasters.guilds.challenges;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import me.glaremasters.guilds.Guilds;
import me.glaremasters.guilds.arena.Arena;
import me.glaremasters.guilds.guild.Guild;
import me.glaremasters.guilds.guild.GuildChallenge;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Covers the add, find and remove behaviour of a tracked challenge.
 *
 * <p>Every war path mutates the challenge it is holding and then, on the way out, asks the handler
 * to drop it: {@code /guild war deny} flips the arena flag and then removes, and the join and ready
 * timers set the joinable flag before removing. With the challenge hashing its own mutable state the
 * removals returned false and left the challenge in the handler. Because a leftover challenge is not
 * marked completed, {@link ChallengeHandler#getChallenge(Guild)} kept returning it, so both guilds
 * were told they were already challenging for the rest of the session.
 *
 * <p>The arena is released on those same paths, so the leak showed up as a war that could never be
 * started again rather than as an exhausted arena. These tests replay the ordering and check both
 * halves.
 */
class ChallengeHandlerTest {

    private Gson previousGson;

    @BeforeEach
    void setGsonForPersistenceTests() throws Exception {
        final Field gsonField = Guilds.class.getDeclaredField("gson");
        gsonField.setAccessible(true);
        previousGson = (Gson) gsonField.get(null);
        gsonField.set(null, new GsonBuilder().setPrettyPrinting().create());
    }

    @AfterEach
    void restoreGson() throws Exception {
        final Field gsonField = Guilds.class.getDeclaredField("gson");
        gsonField.setAccessible(true);
        gsonField.set(null, previousGson);
    }

    @Test
    @DisplayName("a denied challenge is really removed and no longer blocks a new challenge")
    void deniedChallengeIsRemoved() {
        final ChallengeHandler handler = handler();
        final Guild challenger = new Guild(UUID.randomUUID());
        final Guild defender = new Guild(UUID.randomUUID());
        final Arena arena = arena();
        final GuildChallenge challenge = challenge(challenger, defender, arena);

        handler.addChallenge(challenge);
        assertEquals(challenge, handler.getChallenge(defender), "the pending challenge is not visible");

        // `/guild war challenge` reserves the arena right after the challenge is stored.
        arena.setInUse(true);
        // The defender accepted, players signed up, and then the challenge was denied.
        challenge.setAccepted(true);
        challenge.setJoinble(true);
        challenge.getDefendPlayers().add(UUID.randomUUID());
        // `/guild war deny` releases the arena and then removes the challenge.
        arena.setInUse(false);
        handler.removeChallenge(challenge);

        assertNull(handler.getChallenge(challenge.getId()), "the denied challenge was still tracked");
        assertNull(handler.getChallenge(defender), "the denied challenge still blocks a new challenge");
    }

    @Test
    @DisplayName("a challenge abandoned after players joined is really removed")
    void abandonedChallengeIsRemoved() {
        final ChallengeHandler handler = handler();
        final Arena arena = arena();
        final GuildChallenge challenge = challenge(new Guild(UUID.randomUUID()), new Guild(UUID.randomUUID()), arena);

        handler.addChallenge(challenge);

        // The challenge was accepted, players joined, then the ready timer gave up.
        challenge.setAccepted(true);
        challenge.setJoinble(true);
        challenge.getChallengePlayers().add(UUID.randomUUID());
        challenge.getDefendPlayers().add(UUID.randomUUID());
        challenge.setAliveChallengers(new LinkedHashMap<>());
        challenge.setAliveDefenders(new LinkedHashMap<>());
        arena.setInUse(false);
        handler.removeChallenge(challenge);

        assertNull(handler.getChallenge(challenge.getId()), "the abandoned challenge was still tracked");
    }

    @Test
    @DisplayName("a finished challenge is kept for its history but no longer offered as pending")
    void completedChallengeIsKept() {
        final ChallengeHandler handler = handler();
        final Guild challenger = new Guild(UUID.randomUUID());
        final Guild defender = new Guild(UUID.randomUUID());
        final GuildChallenge challenge = challenge(challenger, defender, arena());

        handler.addChallenge(challenge);
        challenge.setCompleted(true);
        challenge.setWinner(challenger);
        challenge.setLoser(defender);

        assertTrue(handler.getChallenges().contains(challenge), "a completed challenge is no longer tracked");
        assertNull(handler.getChallenge(defender), "a completed challenge is still offered as pending");
    }

    @Test
    @DisplayName("war-end save enqueues only the completed challenge when no other challenge is incomplete")
    void warEndSaveUsesSingleCompletedRecord() throws Exception {
        final Guilds guilds = Mockito.mock(Guilds.class);
        final ChallengeHandler handler = new ChallengeHandler(guilds);
        final GuildChallenge completed = challenge(new Guild(UUID.randomUUID()), new Guild(UUID.randomUUID()), arena());
        completed.setCompleted(true);
        handler.addChallenge(completed);

        handler.saveDataAfterWarEnd(completed);
        handler.saveData();

        final org.mockito.ArgumentCaptor<Map<String, String>> records = mapCaptor();
        verify(guilds, times(2)).enqueueChallengeRecords(records.capture());
        assertEquals(List.of(completed.getId().toString()), List.copyOf(records.getAllValues().get(0).keySet()));
        assertEquals(records.getAllValues().get(1), records.getAllValues().get(0),
                "the incremental record must match the normal persisted challenge JSON exactly");
    }

    @Test
    @DisplayName("war-end save uses a full snapshot while another challenge is incomplete")
    void warEndSaveFallsBackForIncompleteChallenge() throws Exception {
        final Guilds guilds = Mockito.mock(Guilds.class);
        final ChallengeHandler handler = new ChallengeHandler(guilds);
        final GuildChallenge completed = challenge(new Guild(UUID.randomUUID()), new Guild(UUID.randomUUID()), arena());
        final GuildChallenge pending = challenge(new Guild(UUID.randomUUID()), new Guild(UUID.randomUUID()), arena());
        completed.setCompleted(true);
        handler.addChallenge(completed);
        handler.addChallenge(pending);

        handler.saveDataAfterWarEnd(completed);

        final org.mockito.ArgumentCaptor<Map<String, String>> records = mapCaptor();
        verify(guilds).enqueueChallengeRecords(records.capture());
        assertEquals(2, records.getValue().size());
        assertTrue(records.getValue().containsKey(completed.getId().toString()));
        assertTrue(records.getValue().containsKey(pending.getId().toString()));
    }

    @Test
    @DisplayName("repeated war-end saves enqueue the latest completed record each time")
    void repeatedWarEndSaveUpdatesSameRecord() throws Exception {
        final Guilds guilds = Mockito.mock(Guilds.class);
        final ChallengeHandler handler = new ChallengeHandler(guilds);
        final Guild challenger = new Guild(UUID.randomUUID());
        final Guild defender = new Guild(UUID.randomUUID());
        final GuildChallenge completed = challenge(challenger, defender, arena());
        completed.setCompleted(true);
        handler.addChallenge(completed);

        handler.saveDataAfterWarEnd(completed);
        completed.setWinner(challenger);
        completed.setLoser(defender);
        handler.saveDataAfterWarEnd(completed);

        final org.mockito.ArgumentCaptor<Map<String, String>> records = mapCaptor();
        verify(guilds, times(2)).enqueueChallengeRecords(records.capture());
        assertEquals(1, records.getAllValues().get(0).size());
        assertEquals(1, records.getAllValues().get(1).size());
        assertTrue(records.getAllValues().get(1).get(completed.getId().toString()).contains("\"winner\":"));
    }

    @Test
    @DisplayName("war-end save preserves enqueue failures for the existing failure path")
    void warEndSavePropagatesEnqueueFailure() {
        final Guilds guilds = Mockito.mock(Guilds.class);
        final ChallengeHandler handler = new ChallengeHandler(guilds);
        final GuildChallenge completed = challenge(new Guild(UUID.randomUUID()), new Guild(UUID.randomUUID()), arena());
        completed.setCompleted(true);
        handler.addChallenge(completed);
        doThrow(new IllegalStateException("queue rejected")).when(guilds).enqueueChallengeRecords(anyMap());

        assertThrows(IllegalStateException.class, () -> handler.saveDataAfterWarEnd(completed));
    }

    @Test
    @DisplayName("the tracked challenges cannot be modified through the getter")
    void trackedChallengesAreReadOnly() {
        final ChallengeHandler handler = handler();
        final GuildChallenge challenge = challenge(new Guild(UUID.randomUUID()), new Guild(UUID.randomUUID()), arena());
        handler.addChallenge(challenge);

        assertThrows(UnsupportedOperationException.class, () -> handler.getChallenges().clear());
        assertThrows(UnsupportedOperationException.class, () -> handler.getChallenges().remove(challenge));
        assertFalse(handler.getChallenges().isEmpty(), "the collection is still mutable through the getter");
    }

    @Test
    @DisplayName("removing by id still finds a challenge that has been mutated")
    void removalByIdStillWorks() {
        final ChallengeHandler handler = handler();
        final GuildChallenge challenge = challenge(new Guild(UUID.randomUUID()), new Guild(UUID.randomUUID()), arena());

        handler.addChallenge(challenge);
        challenge.setStarted(true);
        handler.removeChallenge(challenge.getId());

        assertNull(handler.getChallenge(challenge.getId()));
    }

    @Test
    @DisplayName("a side's roster is the players that fought for it")
    void rosterResolvesToThePlayersOfThatSide() {
        final UUID challengerId = UUID.randomUUID();
        final Guild challenger = new Guild(challengerId);
        final Guild defender = new Guild(UUID.randomUUID());
        final List<UUID> challengers = new ArrayList<>(List.of(UUID.randomUUID()));
        final List<UUID> defenders = new ArrayList<>(List.of(UUID.randomUUID()));
        final GuildChallenge challenge = new GuildChallenge(UUID.randomUUID(), System.currentTimeMillis(),
                challenger, defender, false, false, false, false, 1, 2,
                challengers, defenders, arena(), null, null,
                new LinkedHashMap<>(), new LinkedHashMap<>());
        final ChallengeHandler handler = handler();

        assertEquals(challengers, handler.rosterOf(new Guild(UUID.fromString(challengerId.toString())), challenge));
        assertEquals(defenders, handler.rosterOf(defender, challenge));
    }

    private static ChallengeHandler handler() {
        // Only loadChallenges and saveData reach for the plugin, and neither is exercised here.
        return new ChallengeHandler(Mockito.mock(Guilds.class));
    }

    private static Arena arena() {
        return new Arena(UUID.randomUUID(), "Coliseum");
    }

    private static GuildChallenge challenge(Guild challenger, Guild defender, Arena arena) {
        return new GuildChallenge(UUID.randomUUID(), System.currentTimeMillis(), challenger, defender,
                false, false, false, false, 1, 2,
                new ArrayList<>(), new ArrayList<>(), arena,
                null, null, new LinkedHashMap<>(), new LinkedHashMap<>());
    }

    @SuppressWarnings("unchecked")
    private static org.mockito.ArgumentCaptor<Map<String, String>> mapCaptor() {
        return (org.mockito.ArgumentCaptor<Map<String, String>>) (org.mockito.ArgumentCaptor<?>)
                org.mockito.ArgumentCaptor.forClass(Map.class);
    }
}
