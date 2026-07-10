package com.ycom.replay;

import com.ycom.util.Json;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * JSON codec for local replay files.
 */
public final class ReplayCodec {

    public static final int FORMAT_VERSION = 1;
    public static final String GAME_VERSION = "2.0.0";

    private ReplayCodec() {}

    public static String toJson(Replay replay) {
        ReplayHeader h = replay.header();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("formatVersion", h.formatVersion());
        root.put("gameVersion", h.gameVersion());
        root.put("seed", Long.toString(h.seed()));
        root.put("mode", h.mode());
        root.put("difficulty", h.difficulty());
        root.put("theme", h.theme());
        root.put("skin", h.skin());
        root.put("tickRate", h.tickRate());
        root.put("startedAtEpochMs", h.startedAtEpochMs());
        root.put("durationTicks", h.durationTicks());
        root.put("dailyDate", h.dailyDate());
        root.put("rulesVersion", h.rulesVersion());
        root.put("headStart", h.headStart());
        root.put("startingCoins", h.startingCoins());
        root.put("startingCapsules", h.startingCapsules());
        root.put("finalScore", h.finalScore());
        root.put("finalDistance", h.finalDistance());
        root.put("checksum", checksum(replay));

        List<Object> events = new ArrayList<>();
        for (Replay.Event e : replay.events()) {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("t", e.tick());
            event.put("a", e.action().name());
            events.add(event);
        }
        root.put("events", events);
        return Json.write(root);
    }

    public static Replay fromJson(String json) {
        try {
            Map<String, Object> root = Json.parseObject(json);
            int formatVersion = Json.getInt(root, "formatVersion", -1);
            if (formatVersion != FORMAT_VERSION) {
                return reject("unsupported format version");
            }

            String seedRaw = Json.getString(root, "seed", null);
            long seed;
            try {
                if (seedRaw == null || seedRaw.isBlank()) {
                    return reject("missing seed");
                }
                seed = Long.parseLong(seedRaw);
            } catch (NumberFormatException ex) {
                return reject("invalid seed");
            }

            String mode = Json.getString(root, "mode", null);
            if (mode == null || mode.isBlank()) {
                return reject("missing mode");
            }

            List<Object> rawEvents = Json.getList(root, "events");
            if (rawEvents == null) {
                return reject("missing events");
            }
            List<Replay.Event> events = new ArrayList<>();
            for (Object o : rawEvents) {
                if (!(o instanceof Map)) {
                    return reject("invalid event");
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> event = (Map<String, Object>) o;
                String actionName = Json.getString(event, "a", null);
                if (actionName == null) {
                    return reject("missing action");
                }
                Replay.Action action;
                try {
                    action = Replay.Action.valueOf(actionName);
                } catch (IllegalArgumentException ex) {
                    return reject("unknown action " + actionName);
                }
                events.add(new Replay.Event(Json.getInt(event, "t", 0), action));
            }

            ReplayHeader header = new ReplayHeader(
                    formatVersion,
                    Json.getString(root, "gameVersion", GAME_VERSION),
                    seed,
                    mode,
                    Json.getString(root, "difficulty", ""),
                    Json.getString(root, "theme", ""),
                    Json.getString(root, "skin", ""),
                    Json.getInt(root, "tickRate", 0),
                    Json.getLong(root, "startedAtEpochMs", 0L),
                    Json.getInt(root, "durationTicks", 0),
                    Json.getString(root, "dailyDate", null),
                    Json.getString(root, "rulesVersion", null),
                    Json.getBool(root, "headStart", false),
                    Json.getInt(root, "startingCoins", 0),
                    Json.getInt(root, "startingCapsules", 0),
                    Json.getInt(root, "finalScore", 0),
                    Json.getInt(root, "finalDistance", 0));
            Replay replay = new Replay(header, events);

            String storedChecksum = Json.getString(root, "checksum", null);
            if (storedChecksum == null || !storedChecksum.equals(checksum(replay))) {
                return reject("checksum mismatch");
            }
            return replay;
        } catch (IllegalArgumentException | NullPointerException ex) {
            return reject("invalid JSON");
        }
    }

    public static String checksum(Replay r) {
        ReplayHeader h = r.header();
        StringJoiner eventJoiner = new StringJoiner(",");
        for (Replay.Event e : r.events()) {
            eventJoiner.add(e.tick() + ":" + e.action().name());
        }
        String canonical = h.seed() + "|" + h.mode() + "|" + h.difficulty() + "|"
                + h.durationTicks() + "|" + h.finalScore() + "|" + h.finalDistance() + "|"
                + eventJoiner;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new RuntimeException(ex);
        }
    }

    private static Replay reject(String reason) {
        System.err.println("[YCOM] Ignoring replay: " + reason);
        return null;
    }
}
