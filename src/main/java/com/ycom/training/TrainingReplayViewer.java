package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayCodec;
import com.ycom.replay.ScriptedInput;
import com.ycom.resource.AssetManager;
import com.ycom.settings.GameAction;
import com.ycom.system.GameSession;
import com.ycom.system.RenderSystem;
import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;

import java.nio.file.Files;
import java.nio.file.Path;

/** Plays a recorded training run with the game's Canvas renderer and simulation. */
public final class TrainingReplayViewer extends Application {
    private static final double TICK_SECONDS = Config.FIXED_TIMESTEP_SECONDS;
    private static final String TITLE = "Marathon Runner AI";

    private Replay replay;
    private TrainingCourse course;
    private GameSession session;
    private ScriptedInput input;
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
        if (course == null || replay.header().durationTicks() <= 0
                || replay.header().durationTicks() > Replay.MAX_DURATION_TICKS) {
            throw new IllegalArgumentException("Expected a completed Marathon Runner AI training replay.");
        }

        AssetManager.init();
        canvas = new Canvas(Config.LOGICAL_WIDTH / 2, Config.LOGICAL_HEIGHT / 2);
        renderer = new RenderSystem(canvas);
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
        var header = replay.header();
        session = course.newSession(header.seed(), Math.max(course.tickLimit(), header.durationTicks()),
                true, () -> died = true);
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
            if (course == TrainingCourse.MIXED_ACTIONS) {
                var actions = session.player().verticalActions();
                System.out.printf("Vertical actions: jumps=%d/%d slides=%d/%d/%d%n",
                        jumpCommands, actions.jumpStarts(), slideCommands, actions.slideStarts(), actions.slideExtensions());
            }
            System.out.printf("Replay finished: ticks=%d distance=%dm score=%d matched=%s%n",
                    session.ticks(), session.distanceMeters(), session.score(), matches);
        } else if (course == TrainingCourse.MIXED_ACTIONS) {
            showTitle(stage, runningTitle());
        }
    }

    private void showTitle(Stage stage, String title) {
        if (course == TrainingCourse.MIXED_ACTIONS) {
            var actions = session.player().verticalActions();
            title += " · 跳跃 指令/起跳 " + jumpCommands + "/" + actions.jumpStarts()
                    + " · 滑铲 指令/开始/续时 " + slideCommands + "/" + actions.slideStarts() + "/" + actions.slideExtensions();
        }
        if (!title.equals(stage.getTitle())) {
            stage.setTitle(title);
        }
    }

    private boolean finished() {
        return died || session.ticks() >= replay.header().durationTicks();
    }

    private void render() {
        var graphics = canvas.getGraphicsContext2D();
        graphics.save();
        graphics.scale(canvas.getWidth() / Config.LOGICAL_WIDTH, canvas.getHeight() / Config.LOGICAL_HEIGHT);
        renderer.render(session.snapshot(false, false, 0), session.particles());
        graphics.restore();
    }

    @Override
    public void stop() {
        if (timer != null) {
            timer.stop();
        }
    }
}
