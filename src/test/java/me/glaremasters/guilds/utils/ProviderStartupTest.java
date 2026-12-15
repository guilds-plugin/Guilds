package me.glaremasters.guilds.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static me.glaremasters.guilds.utils.ProviderStartup.Step;

/** Covers every combination of Vault provider availability and load timing. */
class ProviderStartupTest {

    static Stream<Arguments> combinations() {
        return Stream.of(
                Arguments.of(true, true, false, Step.FINISH),
                Arguments.of(true, true, true, Step.FINISH),
                Arguments.of(true, false, false, Step.RETRY_AFTER_LOAD),
                Arguments.of(true, false, true, Step.STOP_NO_PERMISSIONS),
                Arguments.of(false, true, false, Step.RETRY_AFTER_LOAD),
                Arguments.of(false, true, true, Step.STOP_NO_ECONOMY),
                Arguments.of(false, false, false, Step.RETRY_AFTER_LOAD),
                Arguments.of(false, false, true, Step.STOP_NO_ECONOMY));
    }

    @ParameterizedTest(name = "economy={0}, permissions={1}, afterLoad={2} -> {3}")
    @MethodSource("combinations")
    @DisplayName("decide picks the right startup step for each provider combination")
    void decide(boolean economyFound, boolean permissionsFound, boolean afterLoad, Step expected) {
        assertEquals(expected,
                ProviderStartup.decide(economyFound, permissionsFound, afterLoad));
    }
}
