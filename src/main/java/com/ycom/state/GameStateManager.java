package com.ycom.state;

import javafx.scene.canvas.Canvas;
import com.ycom.account.PlayerProfile;
import com.ycom.system.InputSystem;
import java.util.EnumMap;
import java.util.Map;

/**
 * Finite-state machine routing the app between screens.
 *
 * <p>Instantiates every {@link GameState} once at startup (sharing a
 * single {@link com.ycom.account.PlayerProfile} between shop, run and
 * game-over screens) and forwards {@code update}/{@code render} to the
 * current state. Transitions via {@link #setState} fire the outgoing
 * state's {@code onExit} and the incoming state's {@code onEnter},
 * optionally carrying a payload (e.g. the finished run's result).
 */
public class GameStateManager {
    private Map<StateId, GameState> states = new EnumMap<>(StateId.class);
    private volatile GameState currentState;

    public GameStateManager(Canvas canvas, InputSystem input, com.ycom.core.SnapshotChannel snapshots) {
        PlayerProfile profile = new PlayerProfile();
        states.put(StateId.LOGIN, new LoginState(this, canvas, input));
        states.put(StateId.MENU, new MainMenuState(this, canvas, input));
        states.put(StateId.INSTRUCTION, new InstructionState(this, canvas, input));
        states.put(StateId.SHOP, new ShopState(this, canvas, input, profile));
        states.put(StateId.LEADERBOARD, new LeaderboardState(this, canvas, input));
        states.put(StateId.PLAYING, new PlayingState(this, canvas, input, profile, snapshots));
        states.put(StateId.GAMEOVER, new GameOverState(this, canvas, input, profile));
        states.put(StateId.PAUSED, new PausedState(this, canvas, input));
        states.put(StateId.SETTINGS, new SettingsState(this, canvas, input));

        setState(StateId.LOGIN);
    }
    
    public void setState(StateId stateId, Object payload) {
        if (currentState != null) currentState.onExit();
        currentState = states.get(stateId);
        if (currentState != null) currentState.onEnter(payload);
    }
    public void setState(StateId stateId) {
        if (currentState != null) currentState.onExit();
        currentState = states.get(stateId);
        if (currentState != null) currentState.onEnter();
    }
    
    public GameState getState(StateId stateId) {
        return states.get(stateId);
    }
    
    public GameState getCurrentState() {
        return currentState;
    }
    
    public void update(double dt) {
        if (currentState != null) currentState.update(dt);
    }
    
    public void render() {
        if (currentState != null) currentState.render();
    }
}
