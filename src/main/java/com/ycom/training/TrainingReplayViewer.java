package com.ycom.training;

import com.ycom.account.PlayerSkin;
import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayCodec;
import com.ycom.replay.ScriptedInput;
import com.ycom.resource.AssetManager;
import com.ycom.settings.GameAction;
import com.ycom.system.GameSession;
import com.ycom.system.RenderSystem;
import com.ycom.theme.TrackTheme;
import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Plays a recorded training run with the game's Canvas renderer and simulation. */
public final class TrainingReplayViewer extends Application {
    private static final double TICK_SECONDS = Config.FIXED_TIMESTEP_SECONDS;
    private static final String TITLE = "Marathon Runner AI";

    private Replay replay;
    private TrainingCourse course;
    private boolean endlessMode;
    private TrackTheme initialTheme = TrackTheme.CLASSIC_UKIYO_E;
    private TrackTheme currentTheme = TrackTheme.CLASSIC_UKIYO_E;
    private int currentZoneIndex = 0;
    private GameSession session;
    private ScriptedInput input;
    private Map<Integer, Replay.Action> revives = Map.of();
    private Canvas canvas;
    private RenderSystem renderer;
    private AnimationTimer timer;
    private long lastFrame;
    private double elapsed;
    private int jumpCommands;
    private int slideCommands;
    private boolean died;
    private boolean paused;

    public static void open(String replayPath) {
        launch(TrainingReplayViewer.class, replayPath);
    }

    @Override
    public void start(Stage stage) throws Exception {
        replay = ReplayCodec.fromJson(Files.readString(Path.of(getParameters().getRaw().getFirst())));
        course = replay == null ? null : TrainingCourse.fromReplayMode(replay.header().mode());
        endlessMode = replay != null && course == null && GameMode.ENDLESS.name().equals(replay.header().mode());
        if (replay == null || (course == null && !endlessMode)
                || replay.header().durationTicks() <= 0
                || replay.header().durationTicks() > Replay.MAX_DURATION_TICKS) {
            throw new IllegalArgumentException("Expected a completed Marathon Runner AI or Endless replay.");
        }

        AssetManager.init();
        canvas = new Canvas(Config.LOGICAL_WIDTH / 2, Config.LOGICAL_HEIGHT / 2);
        initialTheme = TrackTheme.fromId(replay.header().theme());
        currentTheme = initialTheme;
        renderer = new RenderSystem(canvas, PlayerSkin.fromId(replay.header().skin()), initialTheme);
        Scene scene = new Scene(new StackPane(canvas));
        scene.setOnKeyReleased(event -> {
            if (event.getCode() == KeyCode.R) {
                restart(stage);
            } else if (event.getCode() == KeyCode.SPACE && !finished()) {
                paused = !paused;
                showTitle(stage, paused ? TITLE + " · 已暂停 · 空格继续 / R 重播" : runningTitle());
            } else if (event.getCode() == KeyCode.ESCAPE) {
                stage.close();
            }
        });
        stage.setResizable(false);
        stage.setScene(scene);
        restart(stage);
        stage.show();
        timer = new AnimationTimer() {
            @Override
            public void handle(long now) {
                advance(now, stage);
            }
        };
        timer.start();
    }

    private String runningTitle() {
        return TITLE + " · 种子 " + replay.header().seed() + " · 空格暂停 / R 重播";
    }

    private void restart(Stage stage) {
        died = false;
        paused = false;
        lastFrame = 0;
        elapsed = 0;
        jumpCommands = slideCommands = 0;
        currentZoneIndex = 0;
        currentTheme = initialTheme;
        var header = replay.header();
        renderer = new RenderSystem(canvas, PlayerSkin.fromId(header.skin()), initialTheme);
        if (course != null) {
            session = course.newSession(header.seed(), Math.max(course.tickLimit(), header.durationTicks()),
                    true, () -> died = true);
        } else {
            Config.Difficulty diff = Config.DEFAULT_DIFFICULTY;
            try {
                diff = Config.Difficulty.valueOf(header.difficulty());
            } catch (IllegalArgumentException | NullPointerException ignored) {
            }
            boolean endlessV2 = GameMode.usesEndlessV2Rules(header.rulesVersion());
            session = GameSession.forReplay(diff, GameMode.ENDLESS, header.seed(),
                    header.startingCoins(), header.startingCapsules(), header.headStart(),
                    endlessV2, () -> died = true);
        }
        Map<Integer, Replay.Action> reviveMap = new HashMap<>();
        for (Replay.Event e : replay.events()) {
            if (e.action() == Replay.Action.REVIVE_CAPSULE || e.action() == Replay.Action.REVIVE_COINS) {
                reviveMap.put(e.tick(), e.action());
            }
        }
        revives = reviveMap;
        input = new ScriptedInput(replay.events());
        showTitle(stage, runningTitle());
        render();
    }

    private void advance(long now, Stage stage) {
        double frameSeconds = lastFrame == 0 ? 0 : Math.min(0.25, (now - lastFrame) / 1_000_000_000.0);
        lastFrame = now;
        if (paused || finished()) {
            return;
        }
        elapsed += frameSeconds;
        while (elapsed >= TICK_SECONDS && !finished()) {
            if (died) {
                Replay.Action revive = revives.get(session.ticks());
                if (revive == Replay.Action.REVIVE_CAPSULE && session.reviveWithCapsule()) {
                    died = false;
                } else if (revive == Replay.Action.REVIVE_COINS && session.reviveWithCoins()) {
                    died = false;
                } else {
                    break;
                }
            }
            input.tick(session.ticks());
            if (input.isActionJustPressed(GameAction.JUMP)) {
                jumpCommands++;
            }
            if (input.isActionJustPressed(GameAction.SLIDE)) {
                slideCommands++;
            }
            session.update(TICK_SECONDS, input);
            elapsed -= TICK_SECONDS;
        }
        render();
        if (finished()) {
            var header = replay.header();
            boolean matches = session.ticks() == header.durationTicks()
                    && session.score() == header.finalScore() && session.distanceMeters() == header.finalDistance();
            String outcome = matches ? (died ? "碰撞" : "达到时限") : "回放结果与记录不一致";
            showTitle(stage, TITLE + " · " + outcome + " · " + session.distanceMeters() + " 米 · R 重播");
            if (course == TrainingCourse.MIXED_ACTIONS || endlessMode) {
                var actions = session.player().verticalActions();
                System.out.printf("Vertical actions: jumps=%d/%d slides=%d/%d/%d%n",
                        jumpCommands, actions.jumpStarts(), slideCommands, actions.slideStarts(), actions.slideExtensions());
            }
            System.out.printf("Replay finished: ticks=%d distance=%dm score=%d matched=%s%n",
                    session.ticks(), session.distanceMeters(), session.score(), matches);
        } else if (course == TrainingCourse.MIXED_ACTIONS || endlessMode) {
            showTitle(stage, runningTitle());
        }
    }

    private void showTitle(Stage stage, String title) {
        if (course == TrainingCourse.MIXED_ACTIONS || endlessMode) {
            var actions = session.player().verticalActions();
            title += " · 跳跃 指令/起跳 " + jumpCommands + "/" + actions.jumpStarts()
                    + " · 滑铲 指令/开始/续时 " + slideCommands + "/" + actions.slideStarts() + "/" + actions.slideExtensions();
        }
        if (!title.equals(stage.getTitle())) {
            stage.setTitle(title);
        }
    }

    private boolean finished() {
        return (died && !revives.containsKey(session.ticks()))
                || session.ticks() >= replay.header().durationTicks();
    }

    private void render() {
        var snap = session.snapshot(false, false, 0);
        if (endlessMode) {
            int zoneIdx = Math.max(0, (int) (snap.playerZ() / Config.ENDLESS_ZONE_DISTANCE_METERS));
            if (zoneIdx != currentZoneIndex) {
                currentZoneIndex = zoneIdx;
                TrackTheme nextTheme = TrackTheme.endlessZoneTheme(initialTheme, replay.header().seed(), zoneIdx);
                if (nextTheme != currentTheme) {
                    currentTheme = nextTheme;
                    renderer.transitionToTheme(nextTheme, zoneIdx + 1);
                }
            }
        }
        var graphics = canvas.getGraphicsContext2D();
        graphics.save();
        graphics.scale(canvas.getWidth() / Config.LOGICAL_WIDTH, canvas.getHeight() / Config.LOGICAL_HEIGHT);
        renderer.render(snap, session.particles());
        graphics.restore();
    }

    @Override
    public void stop() {
        if (timer != null) {
            timer.stop();
        }
    }
}
