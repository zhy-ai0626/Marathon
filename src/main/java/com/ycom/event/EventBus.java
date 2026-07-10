package com.ycom.event;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Synchronous publish/subscribe hub decoupling gameplay systems.
 *
 * <p>Listeners register per concrete {@link GameEvent} class and are
 * invoked immediately on the publisher's thread when a matching event is
 * {@link #publish(GameEvent) published}. There is no queueing and no
 * inheritance matching: an event only reaches listeners subscribed to its
 * exact runtime class.
 */
public final class EventBus {

    private final Map<Class<? extends GameEvent>, List<EventListener<? extends GameEvent>>> listeners = new HashMap<>();

    public <T extends GameEvent> void subscribe(Class<T> eventType, EventListener<T> listener) {
        listeners.computeIfAbsent(eventType, ignored -> new ArrayList<>()).add(listener);
    }

    public void publish(GameEvent event) {
        dispatch(event);
    }

    @SuppressWarnings("unchecked")
    private <T extends GameEvent> void dispatch(T event) {
        List<EventListener<? extends GameEvent>> typedListeners = listeners.get(event.getClass());
        if (typedListeners == null) {
            return;
        }
        for (EventListener<? extends GameEvent> listener : typedListeners) {
            ((EventListener<T>) listener).onEvent(event);
        }
    }
}
