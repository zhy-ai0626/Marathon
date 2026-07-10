package com.ycom.event;

/** Published when the player dodges a jump/slide obstacle in their own lane. */
public record NearMissEvent(long obstacleId, String avoidMethod) implements GameEvent {
}
