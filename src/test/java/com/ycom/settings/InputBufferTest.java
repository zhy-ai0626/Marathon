package com.ycom.settings;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InputBufferTest {

    @Test
    void pressIsConsumableWithinBufferWindow() {
        InputBuffer buffer = new InputBuffer();
        buffer.tick(true);
        for (int i = 0; i < InputBuffer.BUFFER_TICKS - 1; i++) {
            buffer.tick(false);
        }
        assertTrue(buffer.isBuffered());
        assertTrue(buffer.consume());
    }

    @Test
    void pressExpiresAfterBufferTicks() {
        InputBuffer buffer = new InputBuffer();
        buffer.tick(true);
        for (int i = 0; i < InputBuffer.BUFFER_TICKS; i++) {
            buffer.tick(false);
        }
        assertFalse(buffer.isBuffered());
        assertFalse(buffer.consume());
    }

    @Test
    void consumeReturnsTrueOnlyOncePerPress() {
        InputBuffer buffer = new InputBuffer();
        buffer.tick(true);
        assertTrue(buffer.consume());
        assertFalse(buffer.consume());
        assertFalse(buffer.isBuffered());
    }

    @Test
    void repressRearmsTheFullWindow() {
        InputBuffer buffer = new InputBuffer();
        buffer.tick(true);
        for (int i = 0; i < InputBuffer.BUFFER_TICKS - 1; i++) {
            buffer.tick(false);
        }
        buffer.tick(true);
        for (int i = 0; i < InputBuffer.BUFFER_TICKS - 1; i++) {
            buffer.tick(false);
        }
        assertTrue(buffer.consume());
    }

    @Test
    void clearEmptiesTheBuffer() {
        InputBuffer buffer = new InputBuffer();
        buffer.tick(true);
        buffer.clear();
        assertFalse(buffer.isBuffered());
        assertFalse(buffer.consume());
    }

    @Test
    void noPressMeansNothingBuffered() {
        InputBuffer buffer = new InputBuffer();
        buffer.tick(false);
        assertFalse(buffer.isBuffered());
        assertFalse(buffer.consume());
    }
}
