package com.ycom.replay;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class ReplayCodecTest {

    private static Replay replay(int finalScore) {
        ReplayHeader header = new ReplayHeader(
                ReplayCodec.FORMAT_VERSION,
                ReplayCodec.GAME_VERSION,
                0xCEE35349ADF26EC1L,
                "ENDLESS",
                "MEDIUM",
                "CITY",
                "DEFAULT",
                60,
                1783699200000L,
                1800,
                null,
                null,
                true,
                25,
                1,
                finalScore,
                1500);
        return new Replay(header, List.of(
                new Replay.Event(4, Replay.Action.MOVE_LEFT),
                new Replay.Event(12, Replay.Action.JUMP),
                new Replay.Event(25, Replay.Action.REVIVE_CAPSULE),
                new Replay.Event(40, Replay.Action.SLIDE)));
    }

    @Test
    void roundTripPreservesHeaderFieldsAndEvents() {
        Replay original = replay(4200);

        Replay decoded = ReplayCodec.fromJson(ReplayCodec.toJson(original));

        assertNotNull(decoded);
        assertEquals(original.header().formatVersion(), decoded.header().formatVersion());
        assertEquals(original.header().gameVersion(), decoded.header().gameVersion());
        assertEquals(original.header().seed(), decoded.header().seed());
        assertEquals(original.header().mode(), decoded.header().mode());
        assertEquals(original.header().difficulty(), decoded.header().difficulty());
        assertEquals(original.header().theme(), decoded.header().theme());
        assertEquals(original.header().skin(), decoded.header().skin());
        assertEquals(original.header().tickRate(), decoded.header().tickRate());
        assertEquals(original.header().startedAtEpochMs(), decoded.header().startedAtEpochMs());
        assertEquals(original.header().durationTicks(), decoded.header().durationTicks());
        assertEquals(original.header().dailyDate(), decoded.header().dailyDate());
        assertEquals(original.header().rulesVersion(), decoded.header().rulesVersion());
        assertEquals(original.header().headStart(), decoded.header().headStart());
        assertEquals(original.header().startingCoins(), decoded.header().startingCoins());
        assertEquals(original.header().startingCapsules(), decoded.header().startingCapsules());
        assertEquals(original.header().finalScore(), decoded.header().finalScore());
        assertEquals(original.header().finalDistance(), decoded.header().finalDistance());
        assertEquals(original.events(), decoded.events());
    }

    @Test
    void tamperedEventsAreRejected() {
        String json = ReplayCodec.toJson(replay(4200)).replace("\"a\": \"JUMP\"", "\"a\": \"MOVE_RIGHT\"");

        assertNull(ReplayCodec.fromJson(json));
    }

    @Test
    void unsupportedFormatVersionIsRejected() {
        String json = ReplayCodec.toJson(replay(4200)).replace("\"formatVersion\": 1", "\"formatVersion\": 2");

        assertNull(ReplayCodec.fromJson(json));
    }

    @Test
    void garbageInputReturnsNull() {
        assertNull(ReplayCodec.fromJson("{not json"));
    }

    @Test
    void checksumIsStableAndChangesWithFinalScore() {
        Replay replay = replay(4200);

        assertEquals(ReplayCodec.checksum(replay), ReplayCodec.checksum(replay));
        org.junit.jupiter.api.Assertions.assertNotEquals(
                ReplayCodec.checksum(replay),
                ReplayCodec.checksum(replay(4201)));
    }
}
