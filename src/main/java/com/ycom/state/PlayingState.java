package com.ycom.state;

import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.KeyCode;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import com.ycom.account.PlayerProfile;
import com.ycom.ai.AiActionInput;
import com.ycom.ai.AiGhostSimulator;
import com.ycom.ai.DuelingQNet;
import com.ycom.core.Config;
import com.ycom.core.DailyChallengeStore;
import com.ycom.core.DailySeed;
import com.ycom.core.GameMode;
import com.ycom.core.TimeManager;
import com.ycom.replay.GhostTrace;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayPlayer;
import com.ycom.replay.ReplayRecorder;
import com.ycom.replay.ReplayStore;
import com.ycom.system.ActionInput;
import com.ycom.system.GameSession;
import com.ycom.system.InputSystem;
import com.ycom.system.RenderSystem;
import com.ycom.resource.AudioManager;

/**
 * The in-run state. Simulation logic lives in {@link GameSession}; this class
 * keeps only presentation concerns: rendering, the death animation, the
 * revival prompt UI, and handing the finished run to {@link PlayerProfile}.
 */
public class PlayingState implements GameState {
    private static final java.util.concurrent.atomic.AtomicLong SESSION_IDS =
            new java.util.concurrent.atomic.AtomicLong();

    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;
    private final PlayerProfile profile;
    private final com.ycom.core.SnapshotChannel snapshots;

    // Read by the render/debug side while the physics thread restarts runs.
    private volatile long sessionId = -1L;
    private volatile long currentSeed = 0L;

    private volatile javafx.scene.Cursor currentCursor = javafx.scene.Cursor.DEFAULT;

    private GameSession session;
    private RenderSystem renderSystem;
    private Config.Difficulty currentDifficulty = Config.DEFAULT_DIFFICULTY;
    private GameMode currentMode = GameMode.ENDLESS;
    private DailySeed.Challenge dailyChallenge;
    private boolean awaitingRevival = false;
    private boolean settled = false;
    private GameResult pendingResult = null;

    private final ReplayPlayer replayPlayer = new ReplayPlayer();
    private ReplayRecorder recorder;
    private GhostTrace ghostTrace;
    private volatile Replay lastReplay;
    private com.ycom.theme.TrackTheme currentTheme = com.ycom.theme.TrackTheme.CLASSIC_UKIYO_E;
    private com.ycom.theme.TrackTheme initialTheme = com.ycom.theme.TrackTheme.CLASSIC_UKIYO_E;
    private int currentZoneIndex = 0;

    // 死亡升天动画（时序逻辑在 DeathSequence，可脱离 JavaFX 测试）
    private final DeathSequence deathSequence = new DeathSequence();

    private final com.ycom.core.ResumeCountdown resumeCountdown = new com.ycom.core.ResumeCountdown();
    private final com.ycom.core.TutorialController tutorial = new com.ycom.core.TutorialController();
    private boolean tutorialActive = false;
    private boolean aiControlled = false;
    private boolean racingAiGhost = false;
    private AiActionInput aiInput;
    private int aiGhostDistanceMeters = 0;
    // Set from the FX thread on window focus loss; consumed on the physics thread.
    private volatile boolean autoPauseRequested = false;

    public PlayingState(GameStateManager gsm, Canvas canvas, InputSystem input, PlayerProfile profile,
                        com.ycom.core.SnapshotChannel snapshots) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
        this.profile = profile;
        this.snapshots = snapshots;
    }

    /** Monotonic id of the current run; tags snapshots so stale ones are rejected. */
    public long sessionId() {
        return sessionId;
    }

    /** Seed of the current run's course, for the debug overlay. */
    public long currentSeed() {
        return currentSeed;
    }

    public void resetGame() {
        if (aiControlled) {
            startAiDemo(currentDifficulty);
        } else if (racingAiGhost) {
            startRaceAiGhost(currentDifficulty, currentMode);
        } else {
            resetGame(currentDifficulty, currentMode);
        }
    }

    public void resetGame(Config.Difficulty difficulty) {
        resetGame(difficulty, currentMode);
    }

    public void resetGame(Config.Difficulty difficulty, GameMode mode) {
        resetGame(difficulty, mode, null);
    }

    /** Starts an isolated Endless AI Spectator run controlled by the embedded Dueling DQN policy. */
    public void startAiDemo(Config.Difficulty difficulty) {
        currentDifficulty = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        currentMode = GameMode.ENDLESS;
        dailyChallenge = null;
        aiControlled = true;
        racingAiGhost = false;
        aiGhostDistanceMeters = 0;
        aiInput = new AiActionInput(DuelingQNet.loadDefault());
        ghostTrace = null;
        currentTheme = com.ycom.theme.TrackTheme.fromId(com.ycom.settings.SettingsService.get().selectedTheme);
        initialTheme = currentTheme;
        long seed = new java.util.Random().nextLong();
        GameSession nextSession = new GameSession(
                currentDifficulty, currentMode, seed, 0, 0, false, this::onPlayerDied);
        initLiveSession(nextSession, GameMode.ENDLESS_RULES_VERSION, false, 0, 0, false);
    }

    /** Pre-simulates an AI ghost on a fresh run seed (or today's Daily seed) and lets the player race it. */
    public void startRaceAiGhost(Config.Difficulty difficulty, GameMode mode) {
        currentDifficulty = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        currentMode = mode == null ? GameMode.ENDLESS : mode;
        aiControlled = false;
        aiInput = null;
        dailyChallenge = currentMode == GameMode.DAILY
                ? DailySeed.challengeFor(DailySeed.todayUtc())
                : null;
        long seed = dailyChallenge != null ? dailyChallenge.seed() : new java.util.Random().nextLong();
        currentTheme = dailyChallenge != null
                ? com.ycom.theme.TrackTheme.dailyTheme(dailyChallenge.seed())
                : com.ycom.theme.TrackTheme.fromId(com.ycom.settings.SettingsService.get().selectedTheme);
        initialTheme = currentTheme;

        // Pre-simulation must finish completely before constructing the live session (TimeManager is static).
        AiGhostSimulator.Result sim = AiGhostSimulator.simulate(
                currentDifficulty, currentMode, seed, currentTheme, AiGhostSimulator.DEFAULT_MAX_TICKS);
        ghostTrace = sim.trace();
        aiGhostDistanceMeters = sim.finalDistance();
        racingAiGhost = true;

        boolean headStart = profile.tryConsumeHeadStart();
        String rulesVersion = dailyChallenge != null
                ? dailyChallenge.rulesVersion()
                : (currentMode == GameMode.ENDLESS ? GameMode.ENDLESS_RULES_VERSION : null);
        GameSession nextSession = new GameSession(
                currentDifficulty, currentMode, seed,
                profile.coins(), profile.capsules(), headStart, this::onPlayerDied);
        initLiveSession(nextSession, rulesVersion, headStart, profile.coins(), profile.capsules(), true);
    }

    private void resetGame(Config.Difficulty difficulty, GameMode mode, Replay ghostReplay) {
        currentDifficulty = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        currentMode = mode == null ? GameMode.ENDLESS : mode;
        aiControlled = false;
        racingAiGhost = false;
        aiGhostDistanceMeters = 0;
        aiInput = null;
        dailyChallenge = null;
        if (currentMode == GameMode.DAILY) {
            if (ghostReplay != null) {
                var header = ghostReplay.header();
                dailyChallenge = DailySeed.recordedChallenge(header.dailyDate(), header.rulesVersion(), header.seed());
            }
            if (dailyChallenge == null) {
                dailyChallenge = DailySeed.challengeFor(DailySeed.todayUtc());
                ghostReplay = ReplayStore.shared().bestDaily(dailyChallenge, currentDifficulty.name());
            }
        }
        // A cache miss re-simulates using the static TimeManager before the live session starts.
        ghostTrace = ghostReplay == null ? null : replayPlayer.traceFor(ghostReplay);
        currentTheme = dailyChallenge != null
                ? com.ycom.theme.TrackTheme.dailyTheme(dailyChallenge.seed())
                : com.ycom.theme.TrackTheme.fromId(com.ycom.settings.SettingsService.get().selectedTheme);
        initialTheme = currentTheme;
        boolean headStart = profile.tryConsumeHeadStart();
        String runRulesVersion = null;
        GameSession nextSession;
        if (dailyChallenge != null) {
            runRulesVersion = dailyChallenge.rulesVersion();
            nextSession = new GameSession(currentDifficulty, currentMode, dailyChallenge.seed(),
                    profile.coins(), profile.capsules(), headStart, this::onPlayerDied);
        } else if (ghostReplay != null) {
            runRulesVersion = currentMode == GameMode.ENDLESS
                    ? ghostReplay.header().rulesVersion()
                    : null;
            boolean endlessV2 = currentMode != GameMode.ENDLESS || GameMode.usesEndlessV2Rules(runRulesVersion);
            nextSession = new GameSession(currentDifficulty, currentMode, ghostReplay.header().seed(),
                    profile.coins(), profile.capsules(), headStart, this::onPlayerDied, false, endlessV2);
        } else {
            if (currentMode == GameMode.ENDLESS) {
                runRulesVersion = GameMode.ENDLESS_RULES_VERSION;
            }
            nextSession = new GameSession(currentDifficulty, currentMode, profile.coins(), profile.capsules(), headStart, this::onPlayerDied);
        }
        initLiveSession(nextSession, runRulesVersion, headStart, profile.coins(), profile.capsules(), true);
    }

    private void initLiveSession(GameSession nextSession, String rulesVersion, boolean headStart,
                                 int startingCoins, int startingCapsules, boolean allowTutorial) {
        currentZoneIndex = 0;
        AudioManager.setThemeBgm(currentTheme.definition().bgmFile());
        renderSystem = new RenderSystem(canvas, profile.selectedSkin(), currentTheme);
        session = nextSession;
        recorder = new ReplayRecorder(session.seed(), currentMode.name(),
                currentDifficulty.name(), currentTheme.name(), profile.selectedSkin().id(),
                dailyChallenge == null ? null : dailyChallenge.date().toString(),
                rulesVersion,
                headStart, startingCoins, startingCapsules);
        session.setObstacleKit(currentTheme.definition().obstacleKit());
        currentSeed = session.seed();
        sessionId = SESSION_IDS.incrementAndGet();
        com.ycom.util.GameLog.info(
                "Run start: version=%s session=%d seed=%d mode=%s difficulty=%s theme=%s ai=%s",
                Config.GAME_VERSION, sessionId, currentSeed,
                currentMode.name(), currentDifficulty.name(), currentTheme.name(), aiControlled);
        awaitingRevival = false;
        settled = false;
        pendingResult = null;
        deathSequence.cancel();
        resumeCountdown.cancel();
        autoPauseRequested = false;
        tutorialActive = allowTutorial && !com.ycom.settings.SettingsService.get().tutorialCompleted;
        if (tutorialActive) {
            tutorial.start();
        }
    }

    @Override
    public void onEnter() {
        if (session == null) {
            resetGame();
        }
        AudioManager.setBgmRate(TimeManager.getAudioRate());
        AudioManager.playBGM();
    }

    @Override
    public void onExit() {
    }

    @Override
    public void update(double dt) {
        if (deathSequence.isActive()) {
            autoPauseRequested = false;
            deathSequence.update(dt);
            // The skippable check short-circuits so player input is not
            // consumed (polled away) during the initial grace period.
            boolean skip = deathSequence.isSkippable()
                    && (input.isMouseJustClicked() || input.pollFirstJustPressed() != null);
            if (deathSequence.isFinished() || skip) {
                deathSequence.cancel();
                gsm.setState(StateId.GAMEOVER, pendingResult);
            }
            return;
        }
        if (awaitingRevival) {
            autoPauseRequested = false;
            handleRevivalPrompt();
            return;
        }
        if (autoPauseRequested) {
            autoPauseRequested = false;
            AudioManager.pauseBGM();
            gsm.setState(StateId.PAUSED);
            return;
        }
        if (resumeCountdown.isActive()) {
            resumeCountdown.update(dt);
            if (input.isActionJustPressed(com.ycom.settings.GameAction.PAUSE)) {
                resumeCountdown.cancel();
                AudioManager.pauseBGM();
                gsm.setState(StateId.PAUSED);
            }
            return;
        }
        if (tutorialActive) {
            updateTutorial(dt);
            return;
        }
        if (input.isActionJustPressed(com.ycom.settings.GameAction.PAUSE)) {
            AudioManager.pauseBGM();
            gsm.setState(StateId.PAUSED);
            return;
        }

        if (aiControlled && aiInput != null) {
            aiInput.beforeTick(session);
        }
        ActionInput stepInput = aiControlled && aiInput != null ? aiInput : input;
        if (recorder != null) {
            recorder.sample(stepInput, session.ticks());
        }
        session.update(dt, stepInput);
        AudioManager.setBgmRate(TimeManager.getAudioRate());

        if (session.isWinReached() && !deathSequence.isActive() && !awaitingRevival) {
            finishRun(true);
        }
    }

    private void onPlayerDied() {
        if (aiControlled) {
            if (session.canCapsuleRevive() && session.reviveWithCapsule()) {
                if (recorder != null) {
                    recorder.markRevive(true, session.ticks());
                }
                return;
            }
            finishRun(false);
            return;
        }
        if (session.canOfferRevive()) {
            awaitingRevival = true;
            AudioManager.pauseBGM();
            return;
        }
        finishRun(false);
    }

    private void finishRun(boolean win) {
        PlayerProfile.RunSettlement settlement = settleOnce();
        pendingResult = new GameResult(session.score(), win, settlement.newHighScore(),
                session.missions(), session.missionRewardCoins(),
                currentMode, session.distanceMeters(), session.survivalSeconds(),
                settlement.newDistanceRecord(), settlement.newTimeRecord(), aiControlled);
        AudioManager.stopBGM();
        AudioManager.playSfx(win ? "win" : "ascension");
        deathSequence.begin(win);
    }

    /**
     * Commits the current run's balances and score to the account exactly
     * once. Called on pause-quit and application shutdown so a run abandoned
     * mid-way still keeps its coins.
     */
    /**
     * Arms the 3-2-1-GO countdown so the world stays frozen for a beat when
     * play resumes (pause menu, focus-loss auto-pause, revive).
     */
    public void beginResumeCountdown() {
        if (session == null || deathSequence.isActive() || awaitingRevival) {
            return;
        }
        resumeCountdown.start();
        AudioManager.playBGM();
    }

    /** Called from the FX thread when the window loses focus. */
    public void requestAutoPause() {
        autoPauseRequested = true;
    }

    private void updateTutorial(double dt) {
        if (input.isActionJustPressed(com.ycom.settings.GameAction.PAUSE)) {
            AudioManager.pauseBGM();
            gsm.setState(StateId.PAUSED);
            return;
        }
        tutorial.update(dt);
        if (tutorial.isAwaitingAction()) {
            for (com.ycom.settings.GameAction action : com.ycom.settings.GameAction.values()) {
                if (input.isActionJustPressed(action) && tutorial.onAction(action)) {
                    break;
                }
            }
        }
        if (tutorial.isFinished()) {
            tutorialActive = false;
            com.ycom.settings.SettingsService.update(s -> s.withTutorialCompleted(true));
            beginResumeCountdown();
        }
    }

    public void abandonRun() {
        if (session == null || settled) {
            return;
        }
        settleOnce();
    }

    private PlayerProfile.RunSettlement settleOnce() {
        if (settled) {
            return new PlayerProfile.RunSettlement(false);
        }
        settled = true;
        saveReplay();
        // AI Spectator runs are strictly isolated from human account scores, wallet, and leaderboards.
        if (aiControlled) {
            return new PlayerProfile.RunSettlement(false);
        }
        if (dailyChallenge != null) {
            return settleDailyRun();
        }
        if (currentMode == GameMode.ENDLESS) {
            return profile.settleEndlessRun(session.score(),
                    session.distanceMeters(),
                    session.survivalSeconds(),
                    session.coins() + session.missionRewardCoins(),
                    session.capsules());
        }
        // Mission rewards are paid on top of the wallet at settlement time.
        return profile.settleRun(session.score(),
                session.coins() + session.missionRewardCoins(),
                session.capsules());
    }

    /**
     * Daily runs never touch the normal high score: the score goes to the
     * independent daily board and the settlement's "new best" flag means
     * "new daily personal best" instead. Coins and capsules still settle.
     */
    private PlayerProfile.RunSettlement settleDailyRun() {
        boolean dailyBest = DailyChallengeStore.shared().record(
                new DailyChallengeStore.Entry(
                        dailyChallenge.date().toString(),
                        dailyChallenge.seed(),
                        session.score(),
                        session.distanceMeters(),
                        session.missionsCompletedCount(),
                        session.reviveUsed(),
                        profile.username(),
                        dailyChallenge.rulesVersion()));
        profile.settleRun(0,
                session.coins() + session.missionRewardCoins(),
                session.capsules());
        return new PlayerProfile.RunSettlement(dailyBest);
    }

    /**
     * Persists the finished run's replay exactly once and remembers it so the
     * game-over screen can offer "race this run" as a ghost.
     */
    private void saveReplay() {
        if (recorder == null || session == null) {
            return;
        }
        Replay replay = recorder.finish(
                session.ticks(), session.score(), session.distanceMeters());
        recorder = null;
        lastReplay = replay;
        if (!aiControlled) {
            ReplayStore.shared().save(replay);
        }
    }

    /** The replay of the most recently settled run, or {@code null}. */
    public Replay lastReplay() {
        return lastReplay;
    }

    /** Restarts on the recorded run's exact seed with its ghost overlaid. */
    public void resetGameAgainstGhost(Replay replay) {
        if (replay == null) {
            resetGame();
            return;
        }
        resetGame(parseDifficulty(replay.header().difficulty()), parseMode(replay.header().mode()), replay);
    }

    private static Config.Difficulty parseDifficulty(String raw) {
        try {
            return Config.Difficulty.valueOf(raw);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return Config.DEFAULT_DIFFICULTY;
        }
    }

    private static GameMode parseMode(String raw) {
        try {
            return GameMode.valueOf(raw);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return GameMode.TARGET_RUN;
        }
    }

    @Override
    public void render() {
        com.ycom.core.PhysicsSnapshot snap = snapshots.latest(sessionId);
        if (snap == null) return;
        if (renderSystem != null && session != null) {
            if (snap.mode() == GameMode.ENDLESS) {
                int zoneIdx = Math.max(0, (int) (snap.playerZ() / Config.ENDLESS_ZONE_DISTANCE_METERS));
                if (zoneIdx != currentZoneIndex) {
                    currentZoneIndex = zoneIdx;
                    com.ycom.theme.TrackTheme nextTheme = com.ycom.theme.TrackTheme.endlessZoneTheme(
                            initialTheme, currentSeed, zoneIdx);
                    if (nextTheme != currentTheme) {
                        currentTheme = nextTheme;
                        renderSystem.transitionToTheme(nextTheme, zoneIdx + 1);
                        session.setObstacleKit(nextTheme.definition().obstacleKit());
                        AudioManager.setThemeBgm(nextTheme.definition().bgmFile());
                    }
                }
            }
            renderSystem.render(snap, session.particles());
        }

        Scene scene = canvas.getScene();
        if (scene != null && scene.getCursor() != currentCursor) {
            scene.setCursor(currentCursor);
        }

        if (!deathSequence.isActive() && !awaitingRevival && (aiControlled || racingAiGhost)) {
            drawAiModeBanner();
        }
        if (deathSequence.isActive()) {
            drawDeathAnimation();
        }
        if (awaitingRevival) {
            drawRevivalPrompt();
        }
        if (!deathSequence.isActive() && !awaitingRevival && resumeCountdown.isActive()) {
            drawResumeCountdown();
        } else if (tutorialActive && !deathSequence.isActive() && !awaitingRevival) {
            drawTutorial();
        }
    }

    private void drawAiModeBanner() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        String text = aiControlled
                ? "AI 托管观战  ·  Endless V3.5  ·  按 ESC 暂停/退出"
                : "挑战 AI 影子  ·  AI 成绩 " + aiGhostDistanceMeters + " 米";
        Color fill = aiControlled ? UIUtils.CYAN : UIUtils.YELLOW;
        double w = 680;
        double h = 42;
        double x = (Config.LOGICAL_WIDTH - w) / 2.0;
        double y = 18;
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 4, y + 4, w, h);
        gc.setFill(fill);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(3.0);
        gc.strokeRect(x, y, w, h);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 18));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText(text, x + w / 2.0, y + 28);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawTutorial() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        double w = Config.LOGICAL_WIDTH;
        double h = Config.LOGICAL_HEIGHT;

        gc.setFill(Color.rgb(0, 0, 0, 0.55));
        gc.fillRect(0, 0, w, h);

        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 64));
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(10.0);
        gc.strokeText("教程", w / 2.0, h * 0.22);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText("教程", w / 2.0, h * 0.22);

        com.ycom.core.TutorialController.Step step = tutorial.currentStep();
        if (step != null) {
            if (tutorial.showingAck()) {
                gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 120));
                gc.setLineWidth(12.0);
                gc.strokeText("很好！", w / 2.0, h * 0.55);
                gc.setFill(UIUtils.GREEN);
                gc.fillText("很好！", w / 2.0, h * 0.55);
            } else {
                StringBuilder keys = new StringBuilder();
                for (javafx.scene.input.KeyCode k
                        : com.ycom.settings.SettingsService.get().keyBindings.keysFor(step.action)) {
                    if (keys.length() > 0) {
                        keys.append(" 或 ");
                    }
                    keys.append(keyName(k));
                }
                gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 84));
                gc.setLineWidth(10.0);
                gc.strokeText("按 " + keys, w / 2.0, h * 0.50);
                gc.setFill(UIUtils.WHITE);
                gc.fillText("按 " + keys, w / 2.0, h * 0.50);

                gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 48));
                gc.setLineWidth(7.0);
                gc.strokeText(step.label, w / 2.0, h * 0.60);
                gc.setFill(UIUtils.CYAN);
                gc.fillText(step.label, w / 2.0, h * 0.60);
            }
        }

        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 32));
        gc.setLineWidth(5.0);
        String progress = "第 " + tutorial.stepNumber() + " / " + tutorial.stepCount() + " 步";
        gc.strokeText(progress, w / 2.0, h * 0.88);
        gc.setFill(UIUtils.WHITE);
        gc.fillText(progress, w / 2.0, h * 0.88);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private String keyName(KeyCode key) {
        if (key == null) return "-";
        return switch (key) {
            case LEFT -> "左方向";
            case RIGHT -> "右方向";
            case UP -> "上方向";
            case DOWN -> "下方向";
            case SPACE -> "空格";
            case ESCAPE -> "Esc";
            case ENTER -> "回车";
            case BACK_SPACE -> "退格";
            case TAB -> "Tab";
            default -> key.getName();
        };
    }

    private void drawResumeCountdown() {
        String rawText = resumeCountdown.displayText();
        if (rawText == null) {
            return;
        }
        boolean goStep = "GO!".equals(rawText);
        String text = goStep ? "开始！" : rawText;
        GraphicsContext gc = canvas.getGraphicsContext2D();
        double w = Config.LOGICAL_WIDTH;
        double h = Config.LOGICAL_HEIGHT;

        gc.setFill(Color.rgb(0, 0, 0, 0.45));
        gc.fillRect(0, 0, w, h);

        // Number pops in large and settles as the step elapses.
        double pop = 1.0 + 0.30 * Math.max(0.0, 1.0 - resumeCountdown.stepProgress() * 4.0);
        double fontSize = (goStep ? 180.0 : 240.0) * pop;

        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, fontSize));
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(14.0);
        gc.strokeText(text, w / 2.0, h / 2.0 + fontSize * 0.30);
        gc.setFill(goStep ? UIUtils.GREEN : UIUtils.YELLOW);
        gc.fillText(text, w / 2.0, h / 2.0 + fontSize * 0.30);

        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 34));
        gc.setLineWidth(6.0);
        gc.strokeText("准备", w / 2.0, h * 0.28);
        gc.setFill(UIUtils.WHITE);
        gc.fillText("准备", w / 2.0, h * 0.28);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawDeathAnimation() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        double t = deathSequence.progress();
        double W = Config.LOGICAL_WIDTH;
        double H = Config.LOGICAL_HEIGHT;

        // 渐暗的红黑背景
        gc.setGlobalAlpha(Math.min(0.82, t * 1.6));
        gc.setFill(Color.rgb(20, 0, 6));
        gc.fillRect(0, 0, W, H);
        gc.setGlobalAlpha(1.0);

        // 升天的张雪峰老师：从下往上飘 + 旋转 + 后段淡出
        String img = "ascension";
        if (img != null) {
            double ease = 1.0 - Math.pow(1.0 - t, 2.0);
            double cx = W / 2.0;
            double cy = (0.72 - 0.52 * ease) * H;
            double imgScale = 1.0 - 0.25 * t;
            double drawH = H * 0.55 * imgScale;
            com.ycom.resource.TextureRegion reg = com.ycom.resource.AssetManager.getRegion(img);
            double drawW = drawH * (reg != null ? reg.sw() / reg.sh() : 1.0);
            double angle = t * 150.0;
            double alpha = t < 0.65 ? 1.0 : Math.max(0.0, 1.0 - (t - 0.65) / 0.35);

            // 升天光晕
            gc.setGlobalAlpha(alpha * 0.45);
            gc.setFill(Color.rgb(255, 244, 200));
            double halo = drawH * (0.62 + 0.12 * Math.sin(t * Math.PI * 4.0));
            gc.fillOval(cx - halo, cy - halo, halo * 2.0, halo * 2.0);

            // 旋转绘制角色
            gc.setGlobalAlpha(alpha);
            gc.save();
            gc.translate(cx, cy);
            gc.rotate(angle);
            com.ycom.resource.AssetManager.draw(gc, img, -drawW / 2.0, -drawH / 2.0, drawW, drawH);
            gc.restore();
            gc.setGlobalAlpha(1.0);
        }

        // 大字标语（横屏一行）
        double textAlpha = Math.max(0.0, Math.min(1.0, (t - 0.3) / 0.4));
        gc.setGlobalAlpha(textAlpha);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial", FontWeight.BOLD, 120));
        gc.setLineWidth(8.0);
        gc.setStroke(Color.rgb(110, 0, 0));
        gc.setFill(Color.rgb(255, 215, 0));
        String text = deathSequence.isWin() ? "胜利！" : "你跑不过我！";
        gc.strokeText(text, W / 2.0, H * 0.22);
        gc.fillText(text, W / 2.0, H * 0.22);
        gc.setGlobalAlpha(1.0);

        if (deathSequence.isSkippable()) {
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 28));
            gc.setLineWidth(5.0);
            gc.setStroke(Color.rgb(60, 0, 0));
            gc.setFill(Color.rgb(255, 255, 255, 0.9));
            String hint = "按任意键跳过";
            gc.strokeText(hint, W / 2.0, H * 0.92);
            gc.fillText(hint, W / 2.0, H * 0.92);
        }
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void handleRevivalPrompt() {
        boolean capsuleAvail = session.canCapsuleRevive();
        boolean coinAvail = session.canCoinRevive();

        double mx = input.getMouseX();
        double my = input.getMouseY();
        boolean overCapsule = capsuleAvail && REVIVE_LAYOUT.capsuleButton().contains(mx, my);
        boolean overCoin = coinAvail && REVIVE_LAYOUT.coinButton().contains(mx, my);
        boolean overQuit = REVIVE_LAYOUT.quitButton().contains(mx, my);
        currentCursor = (overCapsule || overCoin || overQuit) ? javafx.scene.Cursor.HAND : javafx.scene.Cursor.DEFAULT;

        RevivePanelLayout.Choice choice = RevivePanelLayout.decide(capsuleAvail,
                input.isKeyJustPressed(KeyCode.Y), input.isKeyJustPressed(KeyCode.C),
                input.isKeyJustPressed(KeyCode.N) || input.isKeyJustPressed(KeyCode.ESCAPE),
                input.isMouseJustClicked(), overCapsule, overCoin, overQuit);
        switch (choice) {
            case CAPSULE -> handleUseCapsuleRevive();
            case COIN -> handleCoinRevive();
            case QUIT -> handleQuitToMenu();
            case NONE -> { }
        }
    }

    private void handleUseCapsuleRevive() {
        if (session.reviveWithCapsule()) {
            if (recorder != null) {
                recorder.markRevive(true, session.ticks());
            }
            resetReviveCursor();
            awaitingRevival = false;
            beginResumeCountdown();
        }
    }

    private void handleCoinRevive() {
        if (session.reviveWithCoins()) {
            if (recorder != null) {
                recorder.markRevive(false, session.ticks());
            }
            resetReviveCursor();
            awaitingRevival = false;
            beginResumeCountdown();
        }
    }

    private void handleQuitToMenu() {
        resetReviveCursor();
        awaitingRevival = false;
        finishRun(false);
    }

    private void resetReviveCursor() {
        currentCursor = javafx.scene.Cursor.DEFAULT;
    }

    // Geometry and input priority live in RevivePanelLayout (testable without JavaFX).
    private static final RevivePanelLayout REVIVE_LAYOUT =
            new RevivePanelLayout(Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);

    private void drawRevivalPrompt() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        // solid overlay pattern instead of blurry shadow? Let's use a flat slightly transparent color,
        // but no gradients.
        gc.setFill(Color.rgb(0, 0, 0, 0.75));
        gc.fillRect(0, 0, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);

        drawRevivePanel(gc);
        drawReviveTitle(gc);
        drawHudCards(gc);

        boolean capsuleAvail = session.canCapsuleRevive();
        int cost = session.coinReviveCost();
        boolean coinAvail = session.canCoinRevive();
        int capsuleCount = session.capsules();

        drawCapsuleButton(gc, capsuleAvail, capsuleCount);
        drawCoinButton(gc, coinAvail, cost);
        drawQuitButton(gc);

        drawReviveFooter(gc);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    // ---------- panel ----------
    private void drawRevivePanel(GraphicsContext gc) {
        double x = REVIVE_LAYOUT.panelX();
        double y = REVIVE_LAYOUT.panelY();

        // Solid black shadow
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 10, y + 10, RevivePanelLayout.PANEL_W, RevivePanelLayout.PANEL_H);

        // Solid panel fill
        gc.setFill(UIUtils.CYAN);
        gc.fillRect(x, y, RevivePanelLayout.PANEL_W, RevivePanelLayout.PANEL_H);

        // Thick black border
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(6.0);
        gc.strokeRect(x, y, RevivePanelLayout.PANEL_W, RevivePanelLayout.PANEL_H);
    }

    // ---------- title ----------
    private void drawReviveTitle(GraphicsContext gc) {
        double cx = Config.LOGICAL_WIDTH / 2.0;
        double y = REVIVE_LAYOUT.panelY() + 80.0;

        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 48));
        gc.setTextAlign(TextAlignment.CENTER);

        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(8.0);
        gc.strokeText("继续奔跑？", cx, y);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText("继续奔跑？", cx, y);
    }

    // ---------- HUD cards ----------
    private void drawHudCards(GraphicsContext gc) {
        double y = REVIVE_LAYOUT.panelY() + 220;
        double cardW = 320, cardH = 90, gap = 24;
        double totalW = cardW * 2 + gap;
        double startX = (Config.LOGICAL_WIDTH - totalW) / 2.0;

        drawHudCard(gc, startX, y, cardW, cardH, "得分",
                String.valueOf(session.score()), Color.web("#5DB4FF"), null, true);
        drawHudCard(gc, startX + cardW + gap, y, cardW, cardH, "金币",
                String.valueOf(session.coins()), Color.web("#FFC73B"),
                "coin", false);
    }

    private void drawHudCard(GraphicsContext gc, double x, double y, double w, double h,
                             String label, String value, Color valueColor,
                             String icon, boolean trophyFallback) {
        gc.setFill(Color.rgb(20, 32, 60, 0.65));
        gc.fillRoundRect(x, y, w, h, 16, 16);
        gc.setStroke(Color.rgb(160, 200, 255, 0.45));
        gc.setLineWidth(1.6);
        gc.strokeRoundRect(x, y, w, h, 16, 16);

        double iconSize = 56;
        double iconX = x + 16;
        double iconY = y + (h - iconSize) / 2.0;
        if (icon != null) {
            com.ycom.resource.AssetManager.draw(gc, icon, iconX, iconY, iconSize, iconSize);
        } else if (trophyFallback) {
            drawTrophyIcon(gc, iconX, iconY, iconSize, valueColor);
        }

        gc.setFill(Color.rgb(210, 222, 245, 0.88));
        gc.setFont(Font.font("Arial", FontWeight.NORMAL, 20));
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText(label, x + 88, y + 36);

        gc.setFill(valueColor);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 36));
        gc.fillText(value, x + 88, y + 76);
    }

    private void drawTrophyIcon(GraphicsContext gc, double x, double y, double size, Color tint) {
        gc.setFill(tint);
        gc.fillRoundRect(x + size * 0.25, y + size * 0.10, size * 0.50, size * 0.45, 8, 8);
        gc.setStroke(tint);
        gc.setLineWidth(3.0);
        gc.strokeArc(x + size * 0.05, y + size * 0.18, size * 0.30, size * 0.30,
                60, 180, javafx.scene.shape.ArcType.OPEN);
        gc.strokeArc(x + size * 0.65, y + size * 0.18, size * 0.30, size * 0.30,
                -60, -180, javafx.scene.shape.ArcType.OPEN);
        gc.fillRect(x + size * 0.42, y + size * 0.55, size * 0.16, size * 0.20);
        gc.fillRoundRect(x + size * 0.20, y + size * 0.75, size * 0.60, size * 0.15, 4, 4);
        gc.setFill(Color.WHITE);
        gc.fillOval(x + size * 0.42, y + size * 0.22, size * 0.16, size * 0.16);
    }

    // ---------- buttons ----------
    private void drawCapsuleButton(GraphicsContext gc, boolean avail, int count) {
        RevivePanelLayout.ButtonRect r = REVIVE_LAYOUT.capsuleButton();
        String text = avail ? "使用胶囊（" + count + "）" : "没有胶囊";
        Color bg = avail ? UIUtils.PINK : Color.GRAY;
        UIUtils.drawNeoButton(gc, input, new UIUtils.NeoBtn(r.x(), r.y(), r.w(), r.h(), bg, text, 28));
    }

    private void drawCoinButton(GraphicsContext gc, boolean avail, int cost) {
        RevivePanelLayout.ButtonRect r = REVIVE_LAYOUT.coinButton();
        String text = "使用金币";
        if (cost != Integer.MAX_VALUE) {
            text += "（" + cost + "）";
            if (!avail) text += " 金币不足";
        } else {
            text = "金币复活已达上限";
        }
        Color bg = avail ? UIUtils.YELLOW : Color.GRAY;
        UIUtils.drawNeoButton(gc, input, new UIUtils.NeoBtn(r.x(), r.y(), r.w(), r.h(), bg, text, 28));
    }

    private void drawQuitButton(GraphicsContext gc) {
        RevivePanelLayout.ButtonRect r = REVIVE_LAYOUT.quitButton();
        UIUtils.drawNeoButton(gc, input, new UIUtils.NeoBtn(r.x(), r.y(), r.w(), r.h(), UIUtils.WHITE, "放弃", 28));
    }

    // ---------- footer ----------
    private void drawReviveFooter(GraphicsContext gc) {
        double y = REVIVE_LAYOUT.panelY() + RevivePanelLayout.PANEL_H - 32;
        double cx = Config.LOGICAL_WIDTH / 2.0;
        String text = "提示：收集金币，跑得更远！";
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 20));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeText(text, cx, y);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText(text, cx, y);
    }

    public boolean isPhysicsUpdating() {
        return !deathSequence.isActive() && !awaitingRevival && !resumeCountdown.isActive();
    }

    public com.ycom.core.PhysicsSnapshot createPhysicsSnapshot() {
        if (session == null) return null;
        // The first ghost sample is the pose after the first completed tick.
        GhostTrace.Sample ghost = ghostTrace == null ? null : ghostTrace.at(session.ticks() - 1);
        return session.snapshot(deathSequence.isActive(), awaitingRevival, deathSequence.timerSeconds(), ghost);
    }
}
